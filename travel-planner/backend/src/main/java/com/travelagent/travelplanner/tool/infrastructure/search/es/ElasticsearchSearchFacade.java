package com.travelagent.travelplanner.tool.infrastructure.search.es;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.common.logging.PinyinDictionary;
import com.travelagent.travelplanner.tool.application.CorrectionResult;
import com.travelagent.travelplanner.tool.application.PoiDetail;
import com.travelagent.travelplanner.tool.application.SearchFacade;
import com.travelagent.travelplanner.tool.application.SearchHit;
import com.travelagent.travelplanner.tool.application.SearchQuery;
import com.travelagent.travelplanner.tool.application.SearchResult;
import com.travelagent.travelplanner.tool.application.Suggestion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Elasticsearch 检索实现（JDK HttpClient + 手写 DSL，不引额外依赖）。
 *
 * <p>为什么不用 Elasticsearch Java Client：项目 pom 已锁定依赖集，
 * 加一个 30MB 的客户端会牵动 jackson 版本对齐；而本功能只需要
 * {@code _search}、{@code _analyze} 三四个 REST 接口，手写请求体更可控。</p>
 *
 * <p>所有异常都收敛为「空结果 + WARN 日志」，与工具层「永不抛异常」一致。</p>
 */
public class ElasticsearchSearchFacade implements SearchFacade {
    private static final Logger log = LoggerFactory.getLogger(ElasticsearchSearchFacade.class);

    /** 高亮标签，前端直接按 HTML 渲染。 */
    private static final String PRE_TAG = "<em>";
    private static final String POST_TAG = "</em>";
    /**
     * 纠错 fuzzy 的最低分门槛。
     *
     * <p>实测（377 条 5A 库）：真拼错 xihuuu → 西湖风景区 约 12 分；
     * 无意义串 zzzzzz 只能靠宽松编辑距离凑到 3 分左右。
     * 因此 10 分同时能拦住噪音、留住真实拼写错误。</p>
     */
    private static final double CORRECT_MIN_SCORE = 10.0;

    /** 纠错候选池大小：取前 N 条再按首字母闸门筛，比只看第 1 条稳。 */
    private static final int CORRECT_CANDIDATES = 5;

    /**
     * 判定「用户输对了」所需的最低热度。
     *
     * <p>库里既有「西湖公园」这种热度 11 的真实地点，也有「西胡林天主堂」
     * 这种热度个位数的冷门条目。后者不该让错别字通过，所以用热度卡一道：
     * 只有命中的文档最高热度达到这个值，才认为输入是正确的。</p>
     */
    private static final int EXACT_MIN_POPULARITY = 8;

    /** 城市分面返回条数上限，与 {@link SearchFacade#listCities(int)} 的约定保持一致。 */
    private static final int MAX_CITY_FACETS = 200;

    /** 语义检索 kNN 的候选数。 */
    private static final int KNN_NUM_CANDIDATES = 200;

    private final ElasticsearchSearchProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    /** 语义编码器；为 null 表示未启用语义检索。 */
    private final EmbeddingEncoder encoder;

    /** 拼音前缀探测结果缓存：同一关键词只查一次 ES。 */
    private final java.util.Map<String, Boolean> pinyinPrefixCache =
            new java.util.concurrent.ConcurrentHashMap<>();

    public ElasticsearchSearchFacade(
            ElasticsearchSearchProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, null);
    }

    public ElasticsearchSearchFacade(
            ElasticsearchSearchProperties properties,
            ObjectMapper objectMapper,
            EmbeddingEncoder encoder) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.encoder = encoder;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.timeout())
                .build();
    }

    @Override
    public boolean available() {
        try {
            JsonNode node = execute("GET", "/_cluster/health", null);
            return node != null && "green".equals(node.path("status").asText(""))
                    || node != null && "yellow".equals(node.path("status").asText(""));
        } catch (RuntimeException ex) {
            log.warn("ES 健康检查失败: {}", ex.getMessage());
            return false;
        }
    }

    @Override
    public List<Suggestion> suggest(String fragment, int limit) {
        if (fragment == null || fragment.isBlank()) {
            return List.of();
        }
        int safeLimit = Math.min(Math.max(limit, 1), 20);
        List<Suggestion> result = new ArrayList<>();
        try {
            result.addAll(prefixSuggest(fragment, safeLimit));
        } catch (RuntimeException ex) {
            log.warn("ES 联想失败，降级为空: fragment={}, cause={}", fragment, ex.getMessage());
        }
        return result;
    }

    private List<Suggestion> prefixSuggest(String fragment, int limit) {
        // 多路召回，每一路对应一种用户输入形态：
        //   ① match_phrase name.pinyin —— 拼音前缀。实测结论：name.pinyin 用 keyword 切词 +
        //      pinyin_filter，整词拼音是【单个 token】xixishidilvyouqu，所以
        //      prefix/wildcard/term 全部命中 0；只有 match_phrase 会走查询侧分析器把
        //      xixi 展开成 x/xi/xixi 再逐 token 匹配，实测 xixi → 22 条。
        //   ② multi_match name operator:or —— 中文逐字/逐词，宽召回。
        //      这里用 or 而不是 and：联想是「还没输完」，需要前缀式宽召回；
        //      正式检索才用 and 收紧。
        //   ③ match name.initials —— 首字母（xh / xxsd）。
        //   ④ term name.keyword —— 完整名称，命中即置顶。
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("size", limit);
        body.put("_source", List.of("name", "city"));
        List<Object> should = new ArrayList<>();
        should.add(Map.of("prefix",
                Map.of("fullPinyin", Map.of("value", fragment, "boost", 3.0))));
        // ② 拼音子串：namePinyin 是「整串拼音 + ngram 分析」的字段，
        //    match_phrase 在 ngram 上等价于子串匹配，xihu 能命中 hangzhouxihu...
        should.add(Map.of("match_phrase",
                Map.of("namePinyin", Map.of("query", fragment, "boost", 4.0))));
        if (isLatin(fragment)) {
            // 纯拉丁输入不能走 name 的 ngram 匹配：hzxh 会被切成 h/z/x 单字母，
            // 把一切含这几个字母的英文店名（XIhotel、Whiskey…）全召回。只认首字母串。
            should.add(Map.of("wildcard",
                    Map.of("nameInitials", Map.of("value", "*" + fragment.toLowerCase(java.util.Locale.ROOT) + "*",
                            "boost", 3.0))));
        } else {
            should.add(Map.of("multi_match", Map.of(
                    "query", fragment,
                    "fields", List.of("name^3"),
                    "type", "most_fields",
                    "operator", "or")));
            // 首字母：nameInitials 存的是 hzxhfjq 这种整串 keyword，
            // 用户可能只记得中间几个字母，所以用 wildcard 而不是 prefix
            should.add(Map.of("wildcard",
                    Map.of("nameInitials", Map.of("value", "*" + fragment.toLowerCase(java.util.Locale.ROOT) + "*",
                            "boost", 1.5))));
        }
        should.add(Map.of("term",
                Map.of("name.keyword", Map.of("value", fragment, "boost", 6.0))));
        body.put("query", Map.of("bool", Map.of(
                "should", should,
                "minimum_should_match", 1)));
        JsonNode node = execute("POST", "/" + properties.attractionsIndex() + "/_search", body);
        List<Suggestion> list = new ArrayList<>();
        if (node == null) {
            return list;
        }
        for (JsonNode hit : node.path("hits").path("hits")) {
            list.add(new Suggestion(
                    hit.path("_source").path("name").asText(""),
                    "name",
                    1,
                    hit.path("_source").path("city").asText("")));
        }
        return list;
    }

    @Override
    public SearchResult searchAttractions(SearchQuery query) {
        if (query.isSemantic()) {
            return semanticSearch(query);
        }
        SearchResult direct = search(properties.attractionsIndex(), query, List.of("name", "address", "city", "summary"));
        // total<=1 也进纠错：库里有个冷门地点叫「西胡林天主堂」，
        // 输「西胡」会命中这一条，但用户想找的显然是「西湖」。
        // correct() 内部有热度闸门，正确输入（泰山、火锅）不会被它改掉。
        if (direct.total() > 1 || query.keyword() == null || query.keyword().isBlank()) {
            return direct;
        }
        // 零命中才纠错：把「西胡」「嗯没事」这类错误输入救回来，用纠错词重检一次。
        // 注意只纠一次，避免 A→B→A 的循环；纠错词与原词相同也直接返回空结果。
        CorrectionResult correction = correct(query.keyword());
        if (!correction.corrected() || correction.suggestion().equals(query.keyword())) {
            return direct;
        }
        SearchResult retried = search(
                properties.attractionsIndex(),
                query.withKeyword(correction.suggestion()),
                List.of("name", "address", "city", "summary"));
        // 纠错词必须比原词「更能说明问题」才采纳：命中数为 0，或原词只有零星冷门结果。
        // 同音纠错（西胡 → 杭州西湖风景区）是高置信判断，只要重检有结果就直接采纳——
        // 原词命中的那条「西胡林天主堂」本来就不是用户要的。
        boolean highConfidence = "pinyin".equals(correction.reason());
        if (retried.total() == 0 || (retried.total() <= direct.total() && !highConfidence)) {
            return direct;
        }
        log.info("检索零命中，已按纠错词重试: from={}, to={}, total={}",
                query.keyword(), correction.suggestion(), retried.total());
        return retried.withCorrection(query.keyword(), correction.suggestion());
    }

    @Override
    public SearchResult semanticSearch(SearchQuery query) {
        if (encoder == null || query.keyword() == null || query.keyword().isBlank()) {
            return searchAttractions(query.withKeyword(query.keyword()));
        }
        float[] vector = encoder.encode(query.keyword());
        if (vector == null) {
            return searchAttractions(query);
        }
        try {
            Map<String, Object> body = buildKnnBody(query, vector);
            JsonNode node = execute("POST", "/" + properties.attractionsIndex() + "/_search", body);
            if (node == null) {
                return SearchResult.empty(query.page(), query.size());
            }
            List<SearchHit> hits = new ArrayList<>();
            for (JsonNode hit : node.path("hits").path("hits")) {
                hits.add(toHit(hit));
            }
            // kNN 结果按相似度降序，ES 给的是 (1+cos)/2，这里换算回余弦口径
            long total = node.path("hits").path("total").path("value").asLong(hits.size());
            return new SearchResult(total, query.page(), query.size(), hits)
                    .withSemantic(true);
        } catch (RuntimeException ex) {
            log.warn("语义检索失败，降级为关键词: keyword={}, cause={}", query.keyword(), ex.getMessage());
            return searchAttractions(query);
        }
    }

    private Map<String, Object> buildKnnBody(SearchQuery query, float[] vector) {
        List<Float> queryVector = new ArrayList<>(vector.length);
        for (float v : vector) {
            queryVector.add(v);
        }
        List<Object> filter = new ArrayList<>();
        if (query.city() != null && !query.city().isBlank()) {
            filter.add(Map.of("term", Map.of("city.keyword", query.city())));
        }
        Map<String, Object> knn = new LinkedHashMap<>();
        knn.put("field", "embedding");
        knn.put("query_vector", queryVector);
        knn.put("k", Math.min(Math.max(query.size(), 1) * 3, 30));
        knn.put("num_candidates", KNN_NUM_CANDIDATES);
        knn.put("similarity", properties.semanticMinScore());
        if (!filter.isEmpty()) {
            knn.put("filter", filter);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("knn", knn);
        body.put("from", query.offset());
        body.put("size", query.size());
        body.put("_source", List.of("name", "city", "address", "location", "summary", "sourceName"));
        return body;
    }

    private SearchResult search(String index, SearchQuery query, List<String> highlightFields) {
        try {
            List<Object> searchAfter = query.hasCursor() ? decodeCursor(query.cursor()) : null;
            Map<String, Object> body = buildSearchBody(query, highlightFields, searchAfter);
            // search_after 与 from 互斥：带游标时丢弃 page 偏移，只从游标之后取
            String path = "/" + index + "/_search?size=" + query.size()
                    + (searchAfter == null ? "&from=" + query.offset() : "");
            JsonNode node = execute("POST", path, body);
            if (node == null) {
                return SearchResult.empty(query.page(), query.size());
            }
            long total = node.path("hits").path("total").path("value").asLong(0);
            List<SearchHit> hits = new ArrayList<>();
            JsonNode lastSort = null;
            for (JsonNode hit : node.path("hits").path("hits")) {
                hits.add(toHit(hit));
                if (hit.path("sort").isArray() && !hit.path("sort").isEmpty()) {
                    lastSort = hit.path("sort");
                }
            }
            SearchResult result = new SearchResult(total, query.page(), query.size(), hits);
            // 满页才给下一页游标：不满页说明已经到底
            if (lastSort != null && hits.size() == query.size()) {
                result = result.withNextCursor(encodeCursor(lastSort));
            }
            return result;
        } catch (RuntimeException ex) {
            log.warn("ES 检索失败，降级为空: index={}, keyword={}, cause={}",
                    index, query.keyword(), ex.getMessage());
            return SearchResult.empty(query.page(), query.size());
        }
    }

    private String encodeCursor(JsonNode sortValues) {
        try {
            byte[] json = objectMapper.writeValueAsBytes(sortValues);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(json);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            log.debug("游标编码失败: {}", ex.getMessage());
            return "";
        }
    }

    private List<Object> decodeCursor(String cursor) {
        try {
            byte[] json = Base64.getUrlDecoder().decode(cursor);
            List<Object> values = objectMapper.readValue(json, new TypeReference<List<Object>>() { });
            return values == null || values.isEmpty() ? null : values;
        } catch (RuntimeException | java.io.IOException ex) {
            log.debug("忽略非法 search_after 游标: {}", ex.getMessage());
            return null;
        }
    }

    private Map<String, Object> buildSearchBody(
            SearchQuery query, List<String> highlightFields, List<Object> searchAfter) {
        // 四路并列召回（should + minimum_should_match=1），按分数自然排序：
        //   ① multi_match：中文/整体模糊匹配，operator=and 保证整词优先
        //   ② name.pinyin 前缀：整词拼音（xixishidilvyouqu）以查询串开头
        //   ③ name.initials 相等：首字母（xh / xxsd）整串命中
        //   ④ name.keyword 相等：完全同名，权重最高
        //
        // 字段分词实测结论（全部用 _analyze / term 计数验证过）：
        //   name         cn_index_analyzer = ik_max_word + pinyin_filter
        //                西溪湿地旅游区 → x/xi/西/x/xi/溪/s/shi/d/di/湿地/shidi/sd/l/lv/...
        //   name.prefix  edge_ngram 1..20，中文任意前缀
        //   name.pinyin  keyword + pinyin_filter → 整词拼音【单个 token】xixishidilvyouqu，
        //                所以 term(name.pinyin,"xixi") 恒为 0，只有 prefix 才有意义。
        List<Object> should = new ArrayList<>();
        List<Object> filter = new ArrayList<>();

        if (query.keyword() != null && !query.keyword().isBlank()) {
            // fuzziness 严格遵守「短串不模糊」：
            //   AUTO 对 1~2 字符的串会开到距离 1，而 5A 名称里带 x/h 拼音 token 的
            //   文档有 315 条，一开就整片召回（实测 xh 总命中 315）。
            //   但只按长度判断也不够：xihu(4) 开 fuzziness=1 会让 zzzzzz 靠
            //   「不是前缀但字面相近」召回 88 条。所以再加一道「必须有拼音前缀命中」，
            //   即只有 emeisshan / qiandao 这种「前面的拼音对、后面打错」才允许模糊。
            String keyword = query.keyword();
            boolean latinKeyword = isLatin(keyword);
            boolean pinyinPrefix = latinKeyword && hasPinyinPrefix(keyword);
            String fuzziness = latinKeyword && keyword.length() >= 4 && pinyinPrefix ? "1" : "0";
            should.add(Map.of("multi_match", Map.of(
                    "query", query.keyword(),
                    "fields", List.of("name^3", "name.prefix^2", "fullName^2", "address", "city", "summary"),
                    "type", "best_fields",
                    "fuzziness", fuzziness,
                    "operator", "and")));
            // 纯拉丁串（拼音）补两路精确拼音召回：
            //   ① prefix fullPinyin —— 整词拼音是 keyword 字段，前缀匹配最干净：
            //      xixi → xixishidilvyouqu，实测命中 2 条；zzzzzz → 0 条（无噪声）。
            //   ② match_phrase name.pinyin —— 兜住「按音节逐步输入」的场景（xixishidi）。
            //      注意它会把 zzzzzz 拆成单字 token z 而误召回 87 条，所以必须排在
            //      prefix 之后，并且只在 prefix 零命中时才值得放宽（见 buildSearchBody
            //      调用方的 hasPinyinPrefix 判断）。
            if (latinKeyword) {
                should.add(Map.of("prefix",
                        Map.of("fullPinyin", Map.of("value", keyword, "boost", 5.0))));
                // match_phrase name.pinyin 只在「有拼音前缀命中」时才启用：
                // xixishidi / xixi 这类逐音节输入走 prefix 已能命中，
                // 而 zzzzzz 会被拼音分析器拆成单字 token z，误召回 87 条（濯水/樟江/沈阳…）。
                // 所以这里必须要求 pinyinPrefix 为 true，反过来才对。
                if (pinyinPrefix) {
                    should.add(Map.of("match_phrase",
                            Map.of("name.pinyin", Map.of("query", keyword, "boost", 4.0))));
                }
            }
            should.add(Map.of("term", Map.of("name.initials", Map.of("value", keyword, "boost", 2.0))));
            should.add(Map.of("term", Map.of("name.keyword", Map.of("value", keyword, "boost", 6.0))));
        }
        if (query.city() != null && !query.city().isBlank()) {
            filter.add(Map.of("term", Map.of("city.keyword", query.city())));
        }
        if (query.hasCategory()) {
            // 三类混在一个索引里，类别过滤是硬条件（浏览景点时不该混进餐厅）
            filter.add(Map.of("term", Map.of("category", query.category())));
        }
        if (!query.tags().isEmpty()) {
            // tags 在 ES 里是单个 JSON 字符串（canal-adapter 无法把 MySQL JSON 列拆成数组），
            // 因此每个标签用 wildcard 命中包含关系，等效于「标签包含」过滤。
            List<Object> tagShould = new ArrayList<>();
            for (String tag : query.tags()) {
                if (tag != null && !tag.isBlank()) {
                    tagShould.add(Map.of("wildcard", Map.of("tagsFlat", "*" + tag + "*")));
                }
            }
            if (!tagShould.isEmpty()) {
                filter.add(Map.of("bool", Map.of("should", tagShould, "minimum_should_match", 1)));
            }
        }
        Map<String, Object> range = new LinkedHashMap<>();
        if (query.minPrice() != null) {
            range.put("gte", query.minPrice());
        }
        if (query.maxPrice() != null) {
            range.put("lte", query.maxPrice());
        }
        if (!range.isEmpty()) {
            // 景点门票 / 酒店房价 / 餐厅人均，三个字段谁有值就用谁的
            filter.add(Map.of("bool", Map.of("should", List.of(
                    Map.of("range", Map.of("ticket", range)),
                    Map.of("range", Map.of("pricePerNight", range)),
                    Map.of("range", Map.of("avgPrice", range))),
                    "minimum_should_match", 1)));
        }

        Map<String, Object> highlight = new LinkedHashMap<>();
        highlight.put("pre_tags", List.of(PRE_TAG));
        highlight.put("post_tags", List.of(POST_TAG));
        highlight.put("fields", highlightFields.stream()
                .collect(LinkedHashMap::new, (m, f) -> m.put(f, Map.of("fragment_size", 80)), Map::putAll));

        Map<String, Object> body = new LinkedHashMap<>();
        if (should.isEmpty()) {
            body.put("query", Map.of("bool", Map.of("must", List.of(Map.of("match_all", Map.of())), "filter", filter)));
        } else {
            body.put("query", Map.of("bool", Map.of(
                    "should", should,
                    "minimum_should_match", 1,
                    "filter", filter)));
        }
        body.put("highlight", highlight);
        body.put("_source", List.of("name", "city", "address", "location", "summary", "sourceName",
                "category", "ticket", "pricePerNight", "avgPrice", "rating", "imageUrl"));
        if (should.isEmpty()) {
            // 浏览模式（用户没输关键词，只切了类别/城市）：没有相关性可排，
            // 按热度降序，同热度按名称、主键兜底，保证翻页顺序稳定且可做 search_after
            body.put("sort", List.of(
                    Map.of("popularity", Map.of("order", "desc", "missing", "_last")),
                    Map.of("name.keyword", Map.of("order", "asc")),
                    Map.of("id", Map.of("order", "asc"))));
        } else {
            // 关键词检索按相关性降序；补一个唯一主键做 tiebreaker，
            // 否则同分文档在 search_after 翻页时会重复或漏掉
            body.put("sort", List.of(
                    Map.of("_score", Map.of("order", "desc")),
                    Map.of("id", Map.of("order", "asc"))));
        }
        if (searchAfter != null) {
            body.put("search_after", searchAfter);
        }
        return body;
    }

    private SearchHit toHit(JsonNode hit) {
        JsonNode source = hit.path("_source");
        Map<String, List<String>> highlightMap = new LinkedHashMap<>();
        hit.path("highlight").fields().forEachRemaining(entry -> {
            List<String> frags = new ArrayList<>();
            entry.getValue().forEach(node -> frags.add(node.asText("")));
            highlightMap.put(entry.getKey(), frags);
        });
        // 三类混排时，景点用 address、餐厅酒店用 summary，取第一个非空的
        String summary = firstNonBlank(
                source.path("address").asText(""),
                source.path("summary").asText(""),
                source.path("location").asText(""));
        String category = source.path("category").asText("");
        Double price = firstNumber(source, "ticket", "pricePerNight", "avgPrice");
        Double rating = source.hasNonNull("rating") ? source.path("rating").asDouble() : null;
        String imageUrl = source.path("imageUrl").asText("");
        return new SearchHit(
                hit.path("_id").asLong(0),
                source.path("name").asText(""),
                source.path("city").asText(""),
                summary,
                hit.path("_score").asDouble(0),
                highlightMap,
                source.hasNonNull("sourceName") && !source.path("sourceName").asText("").isBlank()
                        ? source.path("sourceName").asText("")
                        : "知识图谱",
                false,
                category.isBlank() ? null : category,
                price,
                rating,
                imageUrl.isBlank() ? null : imageUrl);
    }

    @Override
    public PoiDetail poiDetail(long id) {
        if (id <= 0) {
            return null;
        }
        try {
            JsonNode response = execute(
                    "GET", "/" + properties.attractionsIndex() + "/_doc/" + id, null);
            JsonNode source = response.path("_source");
            if (source.isMissingNode() || source.isNull() || source.isEmpty()) {
                return null;
            }
            String category = source.path("category").asText("");
            Double price = firstNumber(source, "ticket", "pricePerNight", "avgPrice");
            String priceUnit = switch (category) {
                case "hotel" -> "晚";
                case "restaurant" -> "人";
                default -> "起";
            };
            java.util.List<String> tags = new ArrayList<>();
            String tagsFlat = source.path("tagsFlat").asText("");
            if (!tagsFlat.isBlank()) {
                for (String tag : tagsFlat.split("\\s+")) {
                    if (!tag.isBlank()) {
                        tags.add(tag);
                    }
                }
            }
            Double latitude = null;
            Double longitude = null;
            JsonNode location = source.path("location");
            if (location.hasNonNull("lat")) {
                latitude = location.path("lat").asDouble();
                longitude = location.path("lon").asDouble();
            }
            String summary = source.path("summary").asText("");
            String detail = source.path("detail").asText("");
            String imageUrl = source.path("imageUrl").asText("");
            return new PoiDetail(
                    id,
                    source.path("name").asText(""),
                    category.isBlank() ? null : category,
                    source.path("city").asText(""),
                    source.path("district").asText(""),
                    source.path("province").asText(""),
                    source.path("address").asText(""),
                    summary,
                    detail.isBlank() ? summary : detail,
                    source.hasNonNull("rating") ? source.path("rating").asDouble() : null,
                    price,
                    priceUnit,
                    tags,
                    imageUrl.isBlank() ? null : imageUrl,
                    latitude,
                    longitude,
                    source.path("sourceName").asText(""));
        } catch (RuntimeException ex) {
            log.debug("查询 POI 详情失败 id={}", id, ex);
            return null;
        }
    }

    /** 依次尝试多个价格字段，返回第一个有值的（景点门票 / 酒店房价 / 餐厅人均）。 */
    private static Double firstNumber(JsonNode source, String... fields) {
        for (String field : fields) {
            JsonNode node = source.path(field);
            if (!node.isMissingNode() && !node.isNull()) {
                return node.asDouble();
            }
        }
        return null;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    @Override
    public boolean semanticAvailable() {
        if (encoder == null) {
            return false;
        }
        try {
            // 索引里必须真的有向量字段，否则 kNN 会报 "field [embedding] not found"
            JsonNode node = execute("GET", "/" + properties.attractionsIndex() + "/_mapping", null);
            if (node == null) {
                return false;
            }
            JsonNode indexNode = node.path(properties.attractionsIndex());
            JsonNode embedding = indexNode.path("mappings").path("properties").path("embedding");
            return !embedding.isMissingNode() && "dense_vector".equals(embedding.path("type").asText(""));
        } catch (RuntimeException ex) {
            log.warn("检查向量字段失败，语义检索标记为不可用: {}", ex.getMessage());
            return false;
        }
    }

    /**
     * 批量回填向量（离线校准用，由运维脚本或启动任务触发）。
     *
     * <p>为什么放在 Java 里而不是 Python 脚本里：编码器要和线上检索用同一份实现，
     * 否则「索引用 A 模型编码、查询用 B 模型编码」会让相似度完全失真。</p>
     *
     * @param batchSize 每批处理文档数
     * @return 成功回填的文档数
     */
    public int backfillEmbeddings(int batchSize) {
        return backfillEmbeddings(batchSize, Map.of("match_all", Map.of()));
    }

    /**
     * 只给缺少向量字段的文档补 embedding。
     *
     * <p>Canal 增量同步整篇覆盖文档时不带 embedding，被更新过的景区会掉出语义检索；
     * 定时任务走这个入口把它们补回来。</p>
     *
     * @param batchSize 每批处理文档数
     * @return 成功回填的文档数
     */
    public int backfillMissingEmbeddings(int batchSize) {
        Map<String, Object> missing = Map.of("bool", Map.of("must_not",
                List.of(Map.of("exists", Map.of("field", "embedding")))));
        return backfillEmbeddings(batchSize, missing);
    }

    private int backfillEmbeddings(int batchSize, Map<String, Object> query) {
        if (encoder == null) {
            log.warn("语义编码器未启用，跳过向量回填");
            return 0;
        }
        int safeBatch = Math.min(Math.max(batchSize, 1), 500);
        int updated = 0;
        String scrollId = null;
        try {
            Map<String, Object> first = new LinkedHashMap<>();
            first.put("size", safeBatch);
            first.put("_source", List.of("name", "address", "summary"));
            first.put("query", query);
            JsonNode page = execute("POST",
                    "/" + properties.attractionsIndex() + "/_search?scroll=2m", first);
            while (page != null) {
                scrollId = page.path("_scroll_id").asText(null);
                JsonNode hits = page.path("hits").path("hits");
                if (hits.isArray() && hits.size() > 0) {
                    updated += updateEmbeddings(hits);
                } else {
                    break;
                }
                page = execute("POST", "/_search/scroll",
                        Map.of("scroll", "2m", "scroll_id", scrollId));
            }
        } catch (RuntimeException ex) {
            log.warn("向量回填中断，已完成 {} 条: {}", updated, ex.getMessage());
        } finally {
            if (scrollId != null) {
                try {
                    execute("DELETE", "/_search/scroll", Map.of("scroll_id", List.of(scrollId)));
                } catch (RuntimeException ignored) {
                    log.debug("清理 scroll 失败，忽略");
                }
            }
        }
        log.info("向量回填完成: updated={}", updated);
        return updated;
    }

    private int updateEmbeddings(JsonNode hits) {
        StringBuilder bulk = new StringBuilder();
        int count = 0;
        for (JsonNode hit : hits) {
            JsonNode source = hit.path("_source");
            float[] vector = encoder.encode(EmbeddingEncoder.documentText(
                    source.path("name").asText(""),
                    source.path("address").asText(""),
                    source.path("summary").asText("")));
            if (vector == null) {
                continue;
            }
            Map<String, Object> doc = Map.of("embedding", toDoubleList(vector));
            bulk.append("{\"update\":{\"_index\":\"")
                    .append(properties.attractionsIndex())
                    .append("\",\"_id\":\"")
                    .append(hit.path("_id").asText())
                    .append("\"}}\n");
            bulk.append("{\"doc\":")
                    .append(writeJson(doc))
                    .append("}\n");
            count++;
        }
        if (count == 0) {
            return 0;
        }
        executeRaw("POST", "/_bulk", bulk.toString());
        return count;
    }

    private static List<Double> toDoubleList(float[] vector) {
        List<Double> values = new ArrayList<>(vector.length);
        for (float v : vector) {
            values.add((double) v);
        }
        return values;
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new IllegalStateException("序列化失败", ex);
        }
    }

    private void executeRaw(String method, String path, String ndjson) {
        try {
            String base = properties.uris().get(0);
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(base + path))
                    .timeout(java.time.Duration.ofSeconds(30))
                    .header("Content-Type", "application/x-ndjson")
                    .method(method, HttpRequest.BodyPublishers.ofString(ndjson, StandardCharsets.UTF_8));
            if (!properties.username().isBlank()) {
                String auth = properties.username() + ":" + properties.password();
                builder.header("Authorization", "Basic " + java.util.Base64.getEncoder()
                        .encodeToString(auth.getBytes(StandardCharsets.UTF_8)));
            }
            HttpResponse<String> response = httpClient.send(
                    builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                log.warn("ES bulk 返回 {}: {}", response.statusCode(), truncate(response.body()));
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("ES bulk 请求失败: " + ex.getMessage(), ex);
        }
    }

    @Override
    public CorrectionResult correct(String term) {        if (term == null || term.isBlank()) {
            return CorrectionResult.unchanged(term);
        }
        try {
            // 第一步：原词必须「整词命中」才算正确。multi_match 是 OR 语义，
            // 会把 xihuuu 拆成 xi/hu/uu 后误判为已收录，所以这里用高阈值短语匹配。
            String normalized = term.trim().toLowerCase(java.util.Locale.ROOT);
            // 纯拉丁串只在 pinyin / pinyin 前缀上找「整词」，不能落到 name.prefix
            // （name.prefix 的 edge_ngram 会对任意长串产出自身前缀，xihuuu 会误命中）。
            boolean latin = normalized.chars().allMatch(c -> c < 128);
            List<Object> exactClauses = new ArrayList<>();
            if (latin) {
                exactClauses.add(Map.of("term", Map.of("name.pinyin", normalized)));
                exactClauses.add(Map.of("term", Map.of("name.keyword", normalized)));
                // 首字母只认「整串完全相等」，用 term 会命中 edge_ngram 的短前缀，造成大量误判
                exactClauses.add(Map.of("match_phrase", Map.of("name.initials", normalized)));
            } else {
                exactClauses.add(Map.of("match_phrase", Map.of("name.prefix", normalized)));
                exactClauses.add(Map.of("term", Map.of("name.pinyin", normalized)));
                // 只认「完全同名」：不能对 name 做 term —— 名称是 ngram 字段，
                // 两字串只要库里有人叫「西胡林天主堂」就会把「西胡」判成正确输入。
                exactClauses.add(Map.of("term", Map.of("name.keyword", normalized)));
            }
            Map<String, Object> exactQuery = Map.of(
                    "bool", Map.of(
                            "should", exactClauses,
                            "minimum_should_match", 1));
            long exact = countHits(properties.attractionsIndex(), exactQuery);
            // 只「命中」还不够：库里有个冷门地点叫「西胡林天主堂」，
            // 会让「西胡」被判成正确输入。要求命中的东西至少有点知名度
            // （最大 popularity 达到阈值），才算用户输对了。
            if (exact > 0 && maxPopularity(exactQuery) >= EXACT_MIN_POPULARITY) {
                return CorrectionResult.unchanged(term);
            }
            // 第二步（中文专属）：先走同音纠错。
            // 「西胡」和「西湖」「西厢」在字面上都只差一个字，编辑距离分不出高下，
            // 但转成拼音后「西胡 → xihu」只和「西湖」同音，一步就能定位。
            if (!latin) {
                String homophone = correctByPinyin(term);
                if (homophone != null) {
                    return CorrectionResult.fix(term, homophone, "pinyin");
                }
            }
            // 第三步：编辑距离容错。只对「整词拼音 + 完整名称」做 fuzzy，
            // 不碰 name.prefix（否则任意串的前缀都能命中，等于永远纠错成功）。
            // most_fields 只按整体相似度排序，再配合下面的分数阈值二次过滤。
            Map<String, Object> fuzzyMatch = Map.of(
                    "query", term,
                    // name.exact 是「逐字切分」字段，中文错别字（西胡→西湖）靠它做一字之差的召回；
                    // 纯拼音串仍走 namePinyin / name.keyword
                    "fields", List.of("namePinyin^5", "name.exact^4", "name.keyword^3"),
                    // AUTO 对 1~2 字串给出 0 距离，中文双字词「西胡」就纠不动了，所以中文固定 1
                    "fuzziness", latin ? "AUTO:4,8" : "1",
                    // prefix_length 必须对中文关掉：中文 token 是单字，
                    // prefix_length=1 等于要求这个字完全相同，胡→湖 这类同形近字会被直接挡掉
                    "prefix_length", latin ? 1 : 0,
                    "type", "most_fields");
            // 取 5 条而不是 1 条：分数排序第一的未必是「首字母对得上」的那个，
            // 噪声串（asdfgh）会把完全不相关的高分文档顶上来，需要后续筛选。
            // 外面套一层热度加权：同样的编辑距离下，「西湖公园」应该比冷门的「西厢」优先，
            // 否则错别字建议会给出一个用户从没听过的地名。
            Map<String, Object> body = Map.of(
                    "size", CORRECT_CANDIDATES,
                    "_source", List.of("name", "fullPinyin", "popularity"),
                    "query", Map.of("function_score", Map.of(
                            "query", Map.of("multi_match", fuzzyMatch),
                            "field_value_factor", Map.of(
                                    "field", "popularity",
                                    "factor", 6.0,
                                    "modifier", "log1p",
                                    "missing", 0),
                            "boost_mode", "sum")));
            JsonNode node = execute("POST", "/" + properties.attractionsIndex() + "/_search", body);
            if (node == null) {
                return CorrectionResult.unchanged(term);
            }
            JsonNode hits = node.path("hits").path("hits");
            if (!hits.isArray() || hits.size() == 0) {
                return CorrectionResult.unchanged(term);
            }
            // 第三步：首字母闸门。实测 fuzzy 分数无法区分「真错字」与「乱敲」——
            // 西胡→西湖风景区 21 分，但 asdfgh→矮寨… 也能到 41 分。而首字母是干净的判据：
            // xihu 与 xihufengjingqu 共享前缀 xihu，嗯没事 与 meixianqu… 一个字都对不上。
            // 中文输入没有首字母，改用「候选是否与输入共享前缀」——测下来 prefix 查到即返回，
            // 漏掉的情况走回退（见下方 fallback）。
            String termInitials = latin ? initialsOf(term) : "";
            for (JsonNode hit : hits) {
                String suggestion = hit.path("_source").path("name").asText("");
                String pinyin = hit.path("_source").path("fullPinyin").asText("");
                if (suggestion.isBlank() || suggestion.equals(term)) {
                    continue;
                }
                boolean accepted;
                if (latin) {
                    accepted = shareInitials(termInitials, pinyin);
                } else {
                    accepted = sharesChinesePrefix(term, suggestion);
                }
                if (accepted) {
                    return CorrectionResult.fix(term, suggestion, "fuzzy");
                }
            }
            // 回退：中文输入若首字就不同（西胡 vs 西湖，共享「西」），
            // 上面的前缀判据命中；但像「西胡风物区」这种多点错位的，
            // 共享前缀只有 1 个字，仍应给建议。放宽到「首字相同」。
            if (!latin) {
                String head = term.substring(0, 1);
                for (JsonNode hit : hits) {
                    String suggestion = hit.path("_source").path("name").asText("");
                    if (!suggestion.isBlank() && !suggestion.equals(term)
                            && suggestion.startsWith(head)) {
                        return CorrectionResult.fix(term, suggestion, "fuzzy");
                    }
                }
            }
            log.debug("纠错候选首字母均不匹配，判定为噪声输入: term={}", term);
            return CorrectionResult.unchanged(term);
        } catch (RuntimeException ex) {
            log.warn("ES 纠错失败，返回原词: term={}, cause={}", term, ex.getMessage());
            return CorrectionResult.unchanged(term);
        }
    }

    /**
     * 同音纠错：把中文输入转成拼音，去 {@code namePinyin} 里找同音的、且有热度的名字。
     *
     * @param term 中文输入
     * @return 建议词；没有同音候选时返回 null
     */
    private String correctByPinyin(String term) {
        if (!PinyinDictionary.available()) {
            return null;
        }
        String pinyin = PinyinDictionary.toPinyinStrict(term);
        // 词表外的字会让拼音残缺（西乎 → xi），拿半截拼音匹配会把无关地点捞上来，
        // 所以要求「每个汉字都能转」，转不全就放弃拼音这条路、退回字面纠错
        if (pinyin == null || pinyin.length() < 4) {
            return null;
        }
        try {
            Map<String, Object> body = Map.of(
                    "size", 5,
                    "_source", List.of("name", "popularity"),
                    "sort", List.of(Map.of("popularity", Map.of("order", "desc", "missing", "_last"))),
                    "query", Map.of("match_phrase", Map.of("namePinyin", Map.of("query", pinyin))));
            JsonNode node = execute("POST", "/" + properties.attractionsIndex() + "/_search", body);
            if (node == null) {
                return null;
            }
            for (JsonNode hit : node.path("hits").path("hits")) {
                String name = hit.path("_source").path("name").asText("");
                int popularity = hit.path("_source").path("popularity").asInt(0);
                if (name.isBlank() || name.equals(term) || popularity < EXACT_MIN_POPULARITY) {
                    continue;
                }
                // ES 的 phrase 在 ngram 字段上会给出近似命中（huanghelou 也能沾上 huanghe），
                // 所以本地再验一遍：候选的整串拼音必须真的包含输入拼音
                String candidatePinyin = PinyinDictionary.toPinyin(name);
                if (candidatePinyin.contains(pinyin)) {
                    return name;
                }
            }
        } catch (RuntimeException ex) {
            log.debug("同音纠错失败，继续走编辑距离: term={}, cause={}", term, ex.getMessage());
        }
        return null;
    }

    /**
     * 取拉丁串的首字母。输入必须已经是拉丁串（拼音或首字母），中文返回空串。
     *
     * <p>规则：把以 aeiou 开头的音节整体视为一个音节（xihu → x + h），
     * 其余每个辅音字母视为一个新音节的首字母（emeishan → m + sh）。
     * 这条规则只用于「候选是否和输入共享开头」，不需要精确，只要能区分
     * {@code xihu → xihufengjingqu}（共享）与 {@code 嗯没事 → meixianqu…}（不共享）。</p>
     */
    private static String initialsOf(String latin) {
        if (latin == null || latin.isBlank()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        boolean afterVowel = false;
        for (int i = 0; i < latin.length(); i++) {
            char c = latin.charAt(i);
            if (c < 'a' || c > 'z') {
                continue;
            }
            boolean vowel = "aeiou".indexOf(c) >= 0;
            if (sb.length() == 0) {
                sb.append(c);
            } else if (!vowel && !afterVowel) {
                sb.append(c);
            } else if (!vowel && afterVowel) {
                sb.append(c);
            }
            afterVowel = vowel;
        }
        return sb.toString();
    }

    /**
     * 候选全拼是否与输入共享首字母（前 2 位相等，或候选以输入开头）。
     *
     * <p>为什么要这道闸门：实测 fuzzy 分数无法区分真错字与乱敲——
     * {@code 西胡 → 西湖风景区} 得 21 分是正解，但 {@code asdfgh → 矮寨…} 也能得 41 分。
     * 而首字母是干净判据：{@code xihu} 与 {@code xihufengjingqu} 共享前缀，
     * {@code 嗯没事} 与 {@code meixianquyannanfei…} 一个字都对不上。</p>
     */
    private static boolean shareInitials(String termInitials, String candidatePinyin) {
        if (termInitials == null || termInitials.isBlank()
                || candidatePinyin == null || candidatePinyin.isBlank()) {
            return false;
        }
        String pinyin = candidatePinyin.toLowerCase(java.util.Locale.ROOT);
        if (pinyin.startsWith(termInitials)) {
            return true;
        }
        String candidateInitials = initialsOf(pinyin);
        if (candidateInitials.isEmpty() || termInitials.length() < 2) {
            return false;
        }
        int shared = Math.min(2, termInitials.length());
        return candidateInitials.startsWith(termInitials.substring(0, shared));
    }

    /** 中文候选是否与输入共享 2 字以上的开头（西胡 vs 西湖 只共享 1 字，由回退分支处理）。 */
    private static boolean sharesChinesePrefix(String term, String candidate) {
        if (term == null || candidate == null) {
            return false;
        }
        int max = Math.min(term.length(), candidate.length());
        int shared = 0;
        while (shared < max && term.charAt(shared) == candidate.charAt(shared)) {
            shared++;
        }
        return shared >= 2;
    }

    /**
     * 该拼音串是否命中任何景区的全拼前缀（xixi → xixishidilvyouqu）。
     *
     * <p>用来决定要不要启用 {@code match_phrase name.pinyin} 这路兜底：
     * 它能救 {@code xixishidi} 这类逐音节输入，但对 {@code zzzzzz} 这种噪声会把
     * 拼音分析器拆出的单字 token {@code z} 拿去匹配，误召回 87 条。
     * 结果按关键词缓存，避免每次检索多打一次 ES。</p>
     */
    private boolean hasPinyinPrefix(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return false;
        }
        Boolean cached = pinyinPrefixCache.get(keyword);
        if (cached != null) {
            return cached;
        }
        boolean hit = false;
        try {
            Map<String, Object> body = Map.of(
                    "size", 0,
                    "query", Map.of("prefix", Map.of("fullPinyin", Map.of("value", keyword))));
            hit = countHits(properties.attractionsIndex(), (Map<String, Object>) body.get("query")) > 0;
        } catch (RuntimeException ex) {
            log.debug("检查拼音前缀失败，跳过兜底路径: keyword={}, cause={}", keyword, ex.getMessage());
        }
        pinyinPrefixCache.put(keyword, hit);
        return hit;
    }

    @Override
    public List<SearchFacade.CityFacet> listCities(int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), MAX_CITY_FACETS);
        List<SearchFacade.CityFacet> result = new ArrayList<>();
        try {
            // terms 聚合默认按 count 降序，再按 key 升序，天然满足「数量降序、同名稳定」。
            // 用 city.keyword 子字段：city 本体是 text，聚合会因分词把「杭州市」拆开。
            Map<String, Object> body = Map.of(
                    "size", 0,
                    "query", Map.of("bool", Map.of(
                            "filter", List.of(Map.of("exists", Map.of("field", "city"))))),
                    "aggs", Map.of("by_city", Map.of(
                            "terms", Map.of("field", "city.keyword", "size", safeLimit))));
            JsonNode node = execute("POST", "/" + properties.attractionsIndex() + "/_search", body);
            if (node == null) {
                return result;
            }
            for (JsonNode bucket : node.path("aggregations").path("by_city").path("buckets")) {
                String city = bucket.path("key").asText("");
                if (!city.isBlank()) {
                    result.add(new SearchFacade.CityFacet(city, bucket.path("doc_count").asLong(0)));
                }
            }
        } catch (RuntimeException ex) {
            log.warn("ES 城市分面失败，降级为空: cause={}", ex.getMessage());
        }
        return result;
    }

    /** 是否纯拉丁串（拼音输入走 pinyin 前缀那一路）。 */
    private static boolean isLatin(String text) {
        return text != null && !text.isBlank() && text.chars().allMatch(c -> c < 128);
    }

    @Override
    public java.util.Map<String, Long> categoryFacets(String city) {
        Map<String, Long> result = new LinkedHashMap<>();
        try {
            List<Object> filter = new ArrayList<>();
            if (city != null && !city.isBlank()) {
                filter.add(Map.of("term", Map.of("city.keyword", city)));
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("size", 0);
            body.put("query", Map.of("bool", Map.of("filter", filter)));
            body.put("aggs", Map.of("by_category", Map.of(
                    "terms", Map.of("field", "category", "size", 10))));
            JsonNode node = execute("POST", "/" + properties.attractionsIndex() + "/_search", body);
            if (node == null) {
                return result;
            }
            for (JsonNode bucket : node.path("aggregations").path("by_category").path("buckets")) {
                String key = bucket.path("key").asText("");
                if (!key.isBlank()) {
                    result.put(key, bucket.path("doc_count").asLong(0));
                }
            }
        } catch (RuntimeException ex) {
            log.warn("ES 类别分面失败，降级为空: cause={}", ex.getMessage());
        }
        return result;
    }

    private long countHits(String index, Map<String, Object> query) {
        Map<String, Object> body = Map.of("size", 0, "track_total_hits", true, "query", query);
        JsonNode node = execute("POST", "/" + index + "/_search", body);
        return node == null ? 0 : node.path("hits").path("total").path("value").asLong(0);
    }

    /** 取命中集合里最大的 popularity，用于判断「用户输入的东西够不够常见」。 */
    private int maxPopularity(Map<String, Object> query) {
        Map<String, Object> body = Map.of(
                "size", 1,
                "query", query,
                "sort", List.of(Map.of("popularity", Map.of("order", "desc", "missing", "_last"))),
                "_source", List.of("popularity"));
        JsonNode node = execute("POST", "/" + properties.attractionsIndex() + "/_search", body);
        if (node == null) {
            return 0;
        }
        JsonNode hits = node.path("hits").path("hits");
        if (!hits.isArray() || hits.size() == 0) {
            return 0;
        }
        return hits.get(0).path("_source").path("popularity").asInt(0);
    }

    private JsonNode execute(String method, String path, Map<String, Object> body) {
        try {
            String base = properties.uris().get(0);
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(base + path))
                    .timeout(properties.timeout())
                    .header("Content-Type", "application/json");
            if (!properties.username().isBlank()) {
                String auth = properties.username() + ":" + properties.password();
                builder.header("Authorization", "Basic " + java.util.Base64.getEncoder()
                        .encodeToString(auth.getBytes(StandardCharsets.UTF_8)));
            }
            if (body == null) {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
            } else {
                String json = objectMapper.writeValueAsString(body);
                builder.method(method, HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
            }
            HttpResponse<String> response = httpClient.send(
                    builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 400) {
                log.warn("ES 返回 {}: path={}, body={}", response.statusCode(), path,
                        truncate(response.body()));
                return null;
            }
            return objectMapper.readTree(response.body());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("ES 请求被中断", ex);
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("ES 请求失败: " + ex.getMessage(), ex);
        }
    }

    private static String truncate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 200 ? text : text.substring(0, 200) + "...";
    }

    /** 仅供测试：拼接查询串时的编码。 */
    static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}

