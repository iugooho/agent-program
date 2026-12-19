package com.travelagent.travelplanner.tool.infrastructure.search.jdbc;

import com.travelagent.travelplanner.tool.application.CorrectionResult;
import com.travelagent.travelplanner.tool.application.SearchFacade;
import com.travelagent.travelplanner.tool.application.SearchHit;
import com.travelagent.travelplanner.tool.application.SearchQuery;
import com.travelagent.travelplanner.tool.application.SearchResult;
import com.travelagent.travelplanner.tool.application.SemanticIntentExpander;
import com.travelagent.travelplanner.tool.application.Suggestion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 基于独立库 {@code sc_national_5a} 的检索实现。
 *
 * <p>统一检索：全部走 MySQL 8 的 ngram 全文索引 + 拼音首字母字段，
 * 数据源固定为「全国 5A 级旅游景区库」。所有方法在数据库异常时返回空集合，
 * 不向调用方抛异常（与 D 组「工具永不抛异常」的约束一致）。</p>
 *
 * <p>检索策略：</p>
 * <ol>
 *   <li>关键词含中文 → {@code MATCH(name, full_name, city, province) AGAINST (... IN BOOLEAN MODE)}；</li>
 *   <li>关键词是纯字母 → 优先匹配 {@code alias}（各字拼音首字母）与前缀；</li>
 *   <li>联想：名称前缀 → 首字母前缀 → 名称包含；</li>
 *   <li>纠错：无精确命中时按名称前缀探测候选，由调用方决定是否采用。</li>
 * </ol>
 */
public class JdbcTravelSearchFacade implements SearchFacade {

    private static final Logger log = LoggerFactory.getLogger(JdbcTravelSearchFacade.class);

    /** 单次查询最多扫描的行数，防止 LIKE 全表扫过大。 */
    private static final int MAX_SCAN = 200;


    private final DataSource dataSource;
    private final String table;

    /**
     * 构造。
     *
     * @param properties 配置（表名等）
     * @param dataSource 业务主数据源；用独立库时由 URL 指定 schema
     */
    public JdbcTravelSearchFacade(TourismSearchProperties properties, DataSource dataSource) {
        this.dataSource = dataSource;
        this.table = qualified(properties.schema(), properties.table());
    }

    @Override
    public boolean available() {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement ps = connection.prepareStatement("SELECT 1 FROM " + table + " LIMIT 1")) {
            ps.execute();
            return true;
        } catch (SQLException ex) {
            log.warn("5A 景区库不可用: {}", ex.getMessage());
            return false;
        }
    }

    @Override
    public List<Suggestion> suggest(String fragment, int limit) {
        if (fragment == null || fragment.isBlank()) {
            return List.of();
        }
        String kw = fragment.trim();
        int cap = Math.min(Math.max(limit, 1), 20);
        Map<String, Suggestion> merged = new LinkedHashMap<>();
        String likeKw = kw.toLowerCase(Locale.ROOT);
        String sql = "SELECT name, city, alias, full_pinyin FROM " + table
                + " WHERE name LIKE ? OR alias LIKE ? OR full_pinyin LIKE ? OR full_name LIKE ?"
                + " ORDER BY CASE WHEN name LIKE ? THEN 0"
                + " WHEN alias LIKE ? OR full_pinyin LIKE ? THEN 1 ELSE 2 END, rated_year ASC"
                + " LIMIT ?";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, kw + "%");
            ps.setString(2, likeKw + "%");
            ps.setString(3, likeKw + "%");
            ps.setString(4, "%" + kw + "%");
            ps.setString(5, kw + "%");
            ps.setString(6, likeKw + "%");
            ps.setString(7, likeKw + "%");
            ps.setInt(8, MAX_SCAN);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next() && merged.size() < cap) {
                    String name = rs.getString("name");
                    String city = rs.getString("city");
                    String alias = rs.getString("alias");
                    String type = "name";
                    int weight = 100;
                    if (!name.startsWith(kw) && alias != null && alias.startsWith(likeKw)) {
                        type = "pinyin";
                        weight = 80;
                    }
                    merged.putIfAbsent(name, new Suggestion(name, type, weight - merged.size(), city));
                }
            }
        } catch (SQLException ex) {
            log.warn("联想查询失败: {}", ex.getMessage());
            return List.of();
        }
        return new ArrayList<>(merged.values());
    }

    @Override
    public SearchResult searchAttractions(SearchQuery query) {
        if (query == null) {
            return SearchResult.empty(1, 10);
        }
        SearchQuery normalized = normalize(query);
        List<Object> args = new ArrayList<>();
        // 占位符严格按 SQL 文本从左到右绑定：WHERE 段 → ORDER BY 段 → 分页。
        // ORDER BY 里的 MATCH/LIKE 出现在 WHERE 之后，若先绑它整条参数链都会错位一位，
        // 表现为「总数对但列表为空」。
        String where = buildWhere(normalized);
        String sql = "SELECT id, name, city, district, province, alias, summary, rated_year FROM " + table
                + where + " ORDER BY " + orderBy(normalized) + " LIMIT ? OFFSET ?";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            int idx = 1;
            idx = bindFilters(ps, normalized, idx);
            idx = bindOrderBy(ps, normalized, idx);
            ps.setInt(idx++, Math.max(normalized.size(), 1));
            ps.setInt(idx, normalized.offset());
            List<SearchHit> hits = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    hits.add(toHit(rs, normalized.keyword()));
                }
            }
            long total = count(normalized);
            if (hits.isEmpty() && total > 0) {
                log.warn("检索命中 {} 条但结果集为空: keyword={}, city={}",
                        total, normalized.keyword(), normalized.city());
            }
            return new SearchResult(total, normalized.page(), normalized.size(), hits);
        } catch (SQLException ex) {
            log.warn("5A 景区检索失败: {}", ex.getMessage());
            return SearchResult.empty(query.page(), query.size());
        }
    }

    @Override
    public boolean semanticAvailable() {
        return true;
    }

    /**
     * 语义检索：关键词零命中时把口语意图扩展成景区名特征词再召回。
     *
     * <p>本实现没有向量模型，语义能力由 {@link SemanticIntentExpander} 的领域词典提供：
     * 关键词本身有命中时原样返回，避免扩展词把精确结果冲淡；零命中时才用扩展词
     * （山/峰/岭…）做召回，并在结果里把 {@code semantic} 标为 true。</p>
     *
     * @param query 检索条件
     * @return 命中列表
     */
    @Override
    public SearchResult semanticSearch(SearchQuery query) {
        if (query == null) {
            return SearchResult.empty(1, 10);
        }
        SearchResult lexical = searchAttractions(query);
        if (lexical.total() > 0) {
            return lexical.withSemantic(true);
        }
        List<String> terms = SemanticIntentExpander.expand(query.keyword());
        if (terms.isEmpty()) {
            return lexical.withSemantic(true);
        }
        return searchByTerms(normalize(query), terms);
    }

    /**
     * 按扩展词召回。
     *
     * @param query 归一后的条件
     * @param terms 扩展词
     * @return 命中列表（{@code semantic=true}）
     */
    private SearchResult searchByTerms(SearchQuery query, List<String> terms) {
        String cityClause = cityClause(query);
        String sql = "SELECT id, name, city, district, province, alias, summary, rated_year FROM " + table
                + semanticWhere(terms) + cityClause + semanticOrderBy(terms) + " LIMIT ? OFFSET ?";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            int idx = 1;
            idx = bindTerms(ps, terms, idx);
            idx = bindCity(ps, query, idx);
            // ORDER BY 的 LIKE 出现在 WHERE 之后，参数顺序必须先 WHERE 再 ORDER BY。
            idx = bindTerms(ps, terms, idx);
            ps.setInt(idx++, Math.max(query.size(), 1));
            ps.setInt(idx, query.offset());
            List<SearchHit> hits = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    hits.add(toHit(rs, semanticHighlight(rs.getString("name"), terms, query.keyword())));
                }
            }
            long total = countByTerms(query, terms);
            return new SearchResult(total, query.page(), query.size(), hits, false, "", "", true);
        } catch (SQLException ex) {
            log.warn("5A 景区语义检索失败: {}", ex.getMessage());
            return SearchResult.empty(query.page(), query.size());
        }
    }

    private long countByTerms(SearchQuery query, List<String> terms) {
        String sql = "SELECT COUNT(*) FROM " + table + semanticWhere(terms) + cityClause(query);
        try (Connection connection = dataSource.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            int idx = bindTerms(ps, terms, 1);
            bindCity(ps, query, idx);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        } catch (SQLException ex) {
            log.warn("5A 景区语义检索计数失败: {}", ex.getMessage());
            return 0L;
        }
    }

    private String semanticWhere(List<String> terms) {
        StringBuilder sb = new StringBuilder(" WHERE level = '5A' AND (");
        for (int i = 0; i < terms.size(); i++) {
            if (i > 0) {
                sb.append(" OR ");
            }
            sb.append("name LIKE ? OR full_name LIKE ?");
        }
        return sb.append(')').toString();
    }

    private String semanticOrderBy(List<String> terms) {
        StringBuilder sb = new StringBuilder(" ORDER BY (");
        for (int i = 0; i < terms.size(); i++) {
            if (i > 0) {
                sb.append(" + ");
            }
            sb.append("(CASE WHEN name LIKE ? THEN 3 ELSE 0 END)")
                    .append(" + (CASE WHEN full_name LIKE ? THEN 1 ELSE 0 END)");
        }
        return sb.append(") DESC, rated_year ASC, id ASC").toString();
    }

    private static String cityClause(SearchQuery query) {
        if (query.city() != null && !query.city().isBlank()) {
            return " AND (city = ? OR province = ?)";
        }
        return "";
    }

    private static int bindTerms(PreparedStatement ps, List<String> terms, int idx) throws SQLException {
        int next = idx;
        for (String term : terms) {
            String like = "%" + term + "%";
            ps.setString(next++, like);
            ps.setString(next++, like);
        }
        return next;
    }

    private static int bindCity(PreparedStatement ps, SearchQuery query, int idx) throws SQLException {
        if (query.city() != null && !query.city().isBlank()) {
            ps.setString(idx++, query.city());
            ps.setString(idx++, query.city());
        }
        return idx;
    }

    private static String semanticHighlight(String name, List<String> terms, String fallback) {
        if (name != null) {
            for (String term : terms) {
                if (name.contains(term)) {
                    return term;
                }
            }
        }
        return fallback;
    }

    @Override
    public CorrectionResult correct(String term) {
        if (term == null || term.isBlank()) {
            return CorrectionResult.unchanged(term == null ? "" : term);
        }
        String kw = term.trim();
        if (!searchAttractions(SearchQuery.of(kw)).hits().isEmpty()) {
            return CorrectionResult.unchanged(kw);
        }
        // 无命中：先用「首字」做包含匹配，再用「前两字」兜底。
        // 中文单字在本表里几乎必有命中（如「西」→ 西湖/西溪/西夏陵），
        // 因此错别字「西胡」能被纠正为「西湖风景区」。
        String[] probes = kw.length() >= 2
                ? new String[]{kw.substring(0, 1), kw.substring(0, 2)}
                : new String[]{kw};
        String sql = "SELECT name FROM " + table
                + " WHERE name LIKE ? ORDER BY rated_year ASC, id ASC LIMIT 1";
        for (String probe : probes) {
            try (Connection connection = dataSource.getConnection();
                 PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, "%" + probe + "%");
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        String name = rs.getString("name");
                        if (!name.equals(kw)) {
                            return CorrectionResult.fix(kw, name, "fuzzy");
                        }
                    }
                }
            } catch (SQLException ex) {
                log.warn("纠错查询失败: {}", ex.getMessage());
            }
        }
        return new CorrectionResult(kw, false, kw, "no_hit");
    }

    @Override
    public List<CityFacet> listCities(int limit) {
        int cap = Math.min(Math.max(limit, 1), 200);
        String sql = "SELECT city, COUNT(*) AS cnt FROM " + table
                + " WHERE level = '5A' AND city IS NOT NULL AND city <> ''"
                + " GROUP BY city ORDER BY cnt DESC, city ASC LIMIT ?";
        List<CityFacet> cities = new ArrayList<>();
        try (Connection connection = dataSource.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setInt(1, cap);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    cities.add(new CityFacet(rs.getString("city"), rs.getLong("cnt")));
                }
            }
        } catch (SQLException ex) {
            log.warn("城市分面查询失败: {}", ex.getMessage());
            return List.of();
        }
        return cities;
    }

    private String buildWhere(SearchQuery query) {
        StringBuilder sb = new StringBuilder(" WHERE level = '5A'");
        if (query.keyword() != null && !query.keyword().isBlank()) {
            sb.append(" AND (").append(keywordClause(query.keyword())).append(')');
        }
        if (query.city() != null && !query.city().isBlank()) {
            sb.append(" AND (city = ? OR province = ?)");
        }
        return sb.toString();
    }


    /**
     * 把空白的城市过滤条件归一成 {@code null}。
     *
     * <p>前端下拉的「全部城市」会传空串，其他调用方也可能传纯空格。若只按 {@code isBlank()} 跳过
     * 过滤条件，WHERE 里不会出现城市占位符，但绑定参数时若仍按字符串值处理就会错位，
     * 表现为「带城市时结果为空」或抛出参数越界。统一在入口归一，后续 SQL 与绑定只看 {@code null}。</p>
     *
     * @param query 原始条件
     * @return 归一后的条件
     */
    private static SearchQuery normalize(SearchQuery query) {
        String city = query.city() == null || query.city().isBlank() ? null : query.city().trim();
        return new SearchQuery(query.keyword(), city, query.tags(), query.minPrice(),
                query.maxPrice(), query.page(), query.size());
    }

    /**
     * 关键词里是否含汉字。
     *
     * @param kw 关键词
     * @return 含汉字返回 true
     */
    private static boolean isChinese(String kw) {
        return kw.chars().anyMatch(c -> c >= 0x4E00 && c <= 0x9FA5);
    }

    private String keywordClause(String keyword) {
        String kw = keyword.trim().toLowerCase(Locale.ROOT);
        if (isChinese(kw)) {
            return "MATCH(name, full_name, city, province) AGAINST (? IN BOOLEAN MODE)"
                    + " OR name LIKE ? OR full_name LIKE ?";
        }
        return "alias LIKE ? OR full_pinyin LIKE ? OR name LIKE ? OR full_name LIKE ?";
    }

    private String orderBy(SearchQuery query) {
        String kw = query.keyword() == null ? "" : query.keyword().trim();
        if (kw.isEmpty()) {
            return "rated_year ASC, id ASC";
        }
        if (isChinese(kw)) {
            // 分档排序：让「名字里真有这几个字」的排最前，「只是拼音碰巧相近」的排最后。
            // 0 档 名称开头就是关键词（西湖 → 西湖风景区）
            // 1 档 名称包含关键词（瘦西湖风景区）
            // 2 档 全文索引命中（简介、城市等字段）
            String head = "CASE WHEN name LIKE ? THEN 0"
                    + " WHEN name LIKE ? OR full_name LIKE ? THEN 1"
                    + " WHEN MATCH(name, full_name, city, province) AGAINST (? IN BOOLEAN MODE) THEN 2"
                    + " ELSE 3 END";
            return head + ", rated_year ASC, id ASC";
        }
        return "CASE WHEN alias LIKE ? THEN 0 WHEN full_pinyin LIKE ? THEN 1 ELSE 2 END,"
                + " rated_year ASC, id ASC";
    }

    private int bindOrderBy(PreparedStatement ps, SearchQuery query, int idx) throws SQLException {
        String kw = query.keyword() == null ? "" : query.keyword().trim();
        if (kw.isEmpty()) {
            return idx;
        }
        if (isChinese(kw)) {
            ps.setString(idx++, kw + "%");
            ps.setString(idx++, "%" + kw + "%");
            ps.setString(idx++, "%" + kw + "%");
            ps.setString(idx++, "+" + kw + "*");
        } else {
            ps.setString(idx++, kw.toLowerCase(Locale.ROOT) + "%");
            ps.setString(idx++, kw.toLowerCase(Locale.ROOT) + "%");
        }
        return idx;
    }

    private int bindFilters(PreparedStatement ps, SearchQuery query, int idx) throws SQLException {
        String kw = query.keyword() == null ? "" : query.keyword().trim();
        if (!kw.isEmpty()) {
            if (isChinese(kw)) {
                ps.setString(idx++, "+" + kw + "*");
                ps.setString(idx++, "%" + kw + "%");
                ps.setString(idx++, "%" + kw + "%");
            } else {
                ps.setString(idx++, kw.toLowerCase(Locale.ROOT) + "%");
                ps.setString(idx++, kw.toLowerCase(Locale.ROOT) + "%");
                ps.setString(idx++, "%" + kw + "%");
                ps.setString(idx++, "%" + kw + "%");
            }
        }
        if (query.city() != null && !query.city().isBlank()) {
            ps.setString(idx++, query.city().trim());
            ps.setString(idx++, query.city().trim());
        }
        return idx;
    }

    /**
     * 把 schema 与表名拼成可跨库引用的全名。
     *
     * @param schema 库名，可为空
     * @param table  表名
     * @return {@code schema.table} 或 {@code table}
     */
    private static String qualified(String schema, String table) {
        return (schema == null || schema.isBlank()) ? table : schema + "." + table;
    }

    private long count(SearchQuery query) {
        String sql = "SELECT COUNT(*) FROM " + table + buildWhere(query);
        try (Connection connection = dataSource.getConnection();
             PreparedStatement ps = connection.prepareStatement(sql)) {
            bindFilters(ps, query, 1);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        } catch (SQLException ex) {
            log.warn("5A 景区计数失败: {}", ex.getMessage());
            return 0L;
        }
    }

    private SearchHit toHit(ResultSet rs, String keyword) throws SQLException {
        String name = rs.getString("name");
        String city = rs.getString("city");
        String district = rs.getString("district");
        String province = rs.getString("province");
        String summary = rs.getString("summary");
        String label = (summary == null || summary.isBlank())
                ? (province + " " + city + " " + district).trim() : summary;
        Map<String, List<String>> highlights = buildHighlights(name, label, keyword);
        return new SearchHit(rs.getLong("id"), name, city, label, 0d, highlights, "全国5A级景区库", false);
    }

    /**
     * 生成高亮片段。
     *
     * <p>name 与 summary 各自独立判断：任意一侧命中就标，两侧都命中就都标。
     * 不能做成「name 命中就不再标 summary」，否则「成都」搜出
     * 「青城山-都江堰旅游景区」时，name 里恰好含一个「都」字被单字加亮，
     * summary 的「成都」反而丢了。</p>
     */
    private Map<String, List<String>> buildHighlights(String name, String label, String keyword) {
        Map<String, List<String>> highlights = new LinkedHashMap<>();
        if (keyword == null || keyword.isBlank()) {
            return highlights;
        }
        if (name != null && !name.isBlank()) {
            String marked = markAll(name, keyword);
            if (!marked.equals(name)) {
                highlights.put("name", List.of(marked));
            }
        }
        if (label != null && !label.isBlank()) {
            String marked = markAll(label, keyword);
            if (!marked.equals(label)) {
                highlights.put("summary", List.of(marked));
            }
        }
        return highlights;
    }

    /**
     * 把文本里所有命中的片段都包一层 {@code <em>}。
     *
     * <p>命中判定按「整词优先、退化为单字」两级走：
     * 关键词整体出现就整段加亮；整体不出现时（例如 ngram 把「青海」拆开后
     * 只分别命中「青」和「海」），再逐字加亮，保证每条命中结果都能看出
     * 到底是哪几个字匹配上了，而不是只有第一条有标记。</p>
     *
     * <p>原实现用 {@code indexOf} 只标第一处命中，且整体不匹配就直接返回原文，
     * 于是「阿咪东索景区」这种被 ngram 拆词命中的结果完全没有标记。</p>
     */
    private String markAll(String text, String keyword) {
        if (text == null || text.isEmpty() || keyword == null || keyword.isBlank()) {
            return text;
        }
        int at = text.indexOf(keyword);
        if (at >= 0) {
            StringBuilder whole = new StringBuilder(text.length() + 16);
            int cursor = 0;
            while (at >= 0) {
                whole.append(text, cursor, at).append("<em>").append(keyword).append("</em>");
                cursor = at + keyword.length();
                at = text.indexOf(keyword, cursor);
            }
            whole.append(text, cursor, text.length());
            return whole.toString();
        }
        // 整词不命中：退化成逐字加亮（每个字单独标记一次，避免重复包裹）
        StringBuilder piece = new StringBuilder(text.length() + 32);
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (keyword.indexOf(ch) >= 0 && !Character.isWhitespace(ch)) {
                piece.append("<em>").append(ch).append("</em>");
            } else {
                piece.append(ch);
            }
        }
        return piece.toString();
    }
}
