package com.travelagent.travelplanner.tool.infrastructure.search.jdbc;

import com.travelagent.travelplanner.tool.application.SearchHit;
import com.travelagent.travelplanner.tool.application.SearchQuery;
import com.travelagent.travelplanner.tool.application.SearchResult;
import com.travelagent.travelplanner.tool.application.SemanticIntentExpander;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 检索 SQL 与参数绑定的回归测试。
 *
 * <p>用代理 DataSource 记录真正执行的 SQL 与参数，并按需返回伪造结果集，不连真实数据库。
 * 目的是锁住两类只有运行时才会暴露的问题：占位符顺序错位、带城市过滤后结果为空。</p>
 */
class JdbcTravelSearchFacadeSqlTest {

    private static final String TABLE = "sc_national_5a.scenic_spot";
    private static final List<String> COLUMNS = List.of(
            "id", "name", "city", "district", "province", "alias", "summary", "rated_year");

    @Test
    @DisplayName("带城市过滤时占位符数量与参数数量一致，城市条件排在分页之前")
    void bindsCityFilterBeforePaging() {
        Recorder recorder = new Recorder();
        recorder.rows = List.of(
                row(103L, "西湖风景区", "杭州", "西湖区", "浙江省", "xhfjq", "西湖风景区"));
        facade(recorder).searchAttractions(new SearchQuery("西湖", "杭州", List.of(), null, null, 1, 10));

        Capture search = recorder.searchCapture();
        assertThat(search.sql).contains("AND (city = ? OR province = ?)");
        assertThat(search.sql).endsWith("LIMIT ? OFFSET ?");
        assertThat(search.params).hasSize(countPlaceholders(search.sql));
        // SQL 文本顺序: WHERE(关键词 3 + 城市 2) -> ORDER BY(4) -> LIMIT/OFFSET(2)，共 11 个
        int size = search.params.size();
        assertThat(size).isEqualTo(11);
        assertThat(search.params.subList(3, 5)).containsExactly("杭州", "杭州");
        assertThat(search.params.get(size - 1)).isEqualTo(0);
        assertThat(search.params.get(size - 2)).isEqualTo(10);
        // 前 5 个都是「原文匹配」参数（BOOLEAN MODE 用 +词*），不含拼音近似码 *词*
        assertThat(search.params.subList(0, 5))
                .allMatch(p -> p instanceof String value && !value.contains("*ee*"));
    }

    @Test
    @DisplayName("原文零命中时不做同音兜底，只返回空结果")
    void unknownKeywordReturnsEmpty() {
        Recorder recorder = new Recorder();
        recorder.rows = List.of();
        SearchResult result = facade(recorder)
                .searchAttractions(new SearchQuery("嗯没事", "杭州", List.of(), null, null, 1, 10));

        assertThat(result.hits()).isEmpty();
        assertThat(result.total()).isZero();
        assertThat(recorder.captures).noneMatch(c -> c.sql.contains("pinyin_key"));
    }

    @Test
    @DisplayName("空白城市被归一掉：不再拼城市条件，参数里也没有空串")
    void blankCityIsNormalized() {
        Recorder recorder = new Recorder();
        facade(recorder).searchAttractions(new SearchQuery("西湖", "   ", List.of(), null, null, 1, 10));

        Capture search = recorder.searchCapture();
        assertThat(search.sql).doesNotContain("city = ?");
        assertThat(search.params).doesNotContain("");
        assertThat(search.params).hasSize(countPlaceholders(search.sql));
    }

    @Test
    @DisplayName("拼音关键词走 alias/full_pinyin 分支，ORDER BY 参数同样计入绑定")
    void bindsPinyinOrderBy() {
        Recorder recorder = new Recorder();
        SearchResult result = facade(recorder)
                .searchAttractions(new SearchQuery("xh", null, List.of(), null, null, 1, 10));

        assertThat(result).isNotNull();
        Capture search = recorder.searchCapture();
        assertThat(search.sql).contains("CASE WHEN alias LIKE ?");
        assertThat(search.params).hasSize(countPlaceholders(search.sql));
    }

    @Test
    @DisplayName("结果集里有行时必须产出命中，不能被空列表吞掉")
    void mapsRowsIntoHits() {
        Recorder recorder = new Recorder();
        recorder.rows = List.of(
                row(103L, "西湖风景区", "杭州", "西湖区", "浙江省", "xhfjq", "西湖风景区"),
                row(111L, "西溪湿地旅游区", "杭州", "西湖区", "浙江省", "xxsdlvyouqu", "西溪湿地旅游区"));

        SearchResult result = facade(recorder)
                .searchAttractions(new SearchQuery("西湖", "杭州", List.of(), null, null, 1, 10));

        assertThat(result.hits()).hasSize(2);
        assertThat(result.hits()).extracting(SearchHit::title)
                .containsExactly("西湖风景区", "西溪湿地旅游区");
        assertThat(result.hits().get(0).city()).isEqualTo("杭州");
        assertThat(result.hits().get(0).sourceName()).isEqualTo("全国5A级景区库");
        assertThat(result.hits().get(0).highlights()).containsKey("name");
    }

    @Test
    @DisplayName("name 与 summary 各自独立高亮：name 命中后 summary 命中不能被吞掉")
    void highlightsNameAndSummaryIndependently() {
        Recorder recorder = new Recorder();
        recorder.rows = List.of(
                row(206L, "青城山-都江堰旅游景区", "成都市", "都江堰市", "四川省", "qcsdjylyjq", "四川省 成都市 都江堰市"));

        SearchResult result = facade(recorder)
                .searchAttractions(new SearchQuery("成都", null, List.of(), null, null, 1, 10));

        assertThat(result.hits()).hasSize(1);
        Map<String, List<String>> highlights = result.hits().get(0).highlights();
        // name 里只有一个「都」字能对上，靠逐字退化加亮
        assertThat(highlights).containsKey("name");
        assertThat(highlights.get("name").get(0)).contains("<em>都</em>");
        // summary 的「成都」必须同时被标出来
        assertThat(highlights).containsKey("summary");
        assertThat(highlights.get("summary").get(0)).contains("<em>成都</em>");
    }

    @Test
    @DisplayName("name 未命中时只标 summary")
    void highlightsSummaryWhenNameMisses() {
        Recorder recorder = new Recorder();
        recorder.rows = List.of(
                row(350L, "阿咪东索景区", "海北州", null, "青海省", "amdsjq", "青海省 海北州"));

        SearchResult result = facade(recorder)
                .searchAttractions(new SearchQuery("青海", null, List.of(), null, null, 1, 10));

        assertThat(result.hits()).hasSize(1);
        Map<String, List<String>> highlights = result.hits().get(0).highlights();
        assertThat(highlights).doesNotContainKey("name");
        assertThat(highlights.get("summary").get(0)).contains("<em>青海</em>");
    }

    @Test
    @DisplayName("语义检索：关键词零命中时按意图词扩展召回并标记 semantic")
    void semanticSearchExpandsIntentWhenKeywordMisses() {
        Recorder recorder = new Recorder();
        recorder.semanticRows = List.of(
                row(201L, "黄山风景区", "黄山市", "黄山区", "安徽省", "hsfjq", "安徽省 黄山市"));

        SearchResult result = facade(recorder).semanticSearch(
                new SearchQuery("爬山", "黄山市", List.of(), null, null, 1, 10, SearchQuery.MODE_SEMANTIC));

        assertThat(result.semantic()).isTrue();
        assertThat(result.total()).isEqualTo(1);
        assertThat(result.hits()).extracting(SearchHit::title).containsExactly("黄山风景区");
        // 高亮用命中的扩展词（山）标，而不是原始口语词
        assertThat(result.hits().get(0).highlights().get("name").get(0)).contains("<em>山</em>");

        Capture semantic = recorder.captures.stream()
                .filter(c -> c.sql.contains("SELECT id, name, city") && c.sql.contains("AND (name LIKE ?"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("没有捕获到语义扩展 SQL"));
        assertThat(semantic.sql).contains("ORDER BY ((CASE WHEN name LIKE ? THEN 3 ELSE 0 END)");
        assertThat(semantic.params).hasSize(countPlaceholders(semantic.sql));
        int terms = SemanticIntentExpander.expand("爬山").size();
        // WHERE：扩展词 2×N + 城市 2；ORDER BY：扩展词 2×N；分页 2
        assertThat(semantic.params).hasSize(terms * 2 + 2 + terms * 2 + 2);
        assertThat(semantic.params.subList(terms * 2, terms * 2 + 2)).containsExactly("黄山市", "黄山市");
        assertThat(semantic.params.get(semantic.params.size() - 2)).isEqualTo(10);
        assertThat(semantic.params.get(semantic.params.size() - 1)).isEqualTo(0);
    }

    @Test
    @DisplayName("语义检索：关键词本身有命中时不做扩展，只标记 semantic")
    void semanticSearchKeepsLexicalHits() {
        Recorder recorder = new Recorder();
        recorder.rows = List.of(
                row(103L, "西湖风景区", "杭州", "西湖区", "浙江省", "xhfjq", "西湖风景区"));

        SearchResult result = facade(recorder).semanticSearch(
                new SearchQuery("西湖", null, List.of(), null, null, 1, 10, SearchQuery.MODE_SEMANTIC));

        assertThat(result.semantic()).isTrue();
        assertThat(result.hits()).hasSize(1);
        assertThat(recorder.captures).noneMatch(c -> c.sql.contains("AND (name LIKE ?"));
    }

    @Test
    @DisplayName("语义检索：不是意图词且零命中时不拼扩展条件，返回空结果")
    void semanticSearchWithoutIntentStaysEmpty() {
        Recorder recorder = new Recorder();

        SearchResult result = facade(recorder).semanticSearch(
                new SearchQuery("嗯没事", null, List.of(), null, null, 1, 10, SearchQuery.MODE_SEMANTIC));

        assertThat(result.semantic()).isTrue();
        assertThat(result.hits()).isEmpty();
        assertThat(recorder.captures).noneMatch(c -> c.sql.contains("AND (name LIKE ?"));
    }

    @Test
    @DisplayName("语义检索在当前 MySQL 实现上标记为可用")
    void semanticAvailableIsTrue() {
        assertThat(facade(new Recorder()).semanticAvailable()).isTrue();
    }

    private JdbcTravelSearchFacade facade(Recorder recorder) {
        return new JdbcTravelSearchFacade(new TourismSearchProperties(TABLE, null), recorder.dataSource());
    }

    private static Map<String, Object> row(long id, String name, String city, String district,
                                           String province, String alias, String summary) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("name", name);
        row.put("city", city);
        row.put("district", district);
        row.put("province", province);
        row.put("alias", alias);
        row.put("summary", summary);
        row.put("rated_year", 2007);
        return row;
    }

    private static int countPlaceholders(String sql) {
        int count = 0;
        for (int i = 0; i < sql.length(); i++) {
            if (sql.charAt(i) == '?') {
                count++;
            }
        }
        return count;
    }

    /** 一次 executeQuery 捕获到的 SQL 与参数。 */
    private static final class Capture {
        private final String sql;
        private final List<Object> params = new ArrayList<>();

        private Capture(String sql) {
            this.sql = sql;
        }
    }

    /** 记录 PreparedStatement 的执行，并按配置返回结果集。 */
    private static final class Recorder {
        private final List<Capture> captures = new ArrayList<>();
        private List<Map<String, Object>> rows = List.of();
        /** 语义扩展 SQL（{@code AND (name LIKE ?}）单独返回的行，默认空。 */
        private List<Map<String, Object>> semanticRows = List.of();

        private List<Map<String, Object>> rowsFor(String sql) {
            return sql.contains("AND (name LIKE ?") ? semanticRows : rows;
        }

        private Capture searchCapture() {
            return captures.stream()
                    .filter(c -> c.sql.contains("SELECT id, name, city"))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("没有捕获到检索 SQL，实际：" + captures));
        }

        private DataSource dataSource() {
            DataSource delegate = new DriverManagerDataSource();
            return new DelegatingDataSource(delegate) {
                @Override
                public Connection getConnection() {
                    return connection();
                }

                @Override
                public Connection getConnection(String username, String password) {
                    return connection();
                }

                private Connection connection() {
                    return (Connection) Proxy.newProxyInstance(
                            getClass().getClassLoader(),
                            new Class<?>[]{Connection.class},
                            (proxy, method, args) -> {
                                if ("prepareStatement".equals(method.getName())) {
                                    return statement((String) args[0]);
                                }
                                return defaultValue(method.getReturnType());
                            });
                }

                private Object statement(String sql) {
                    Capture capture = new Capture(sql);
                    captures.add(capture);
                    boolean counting = sql.contains("COUNT(*)");
                    return Proxy.newProxyInstance(
                            getClass().getClassLoader(),
                            new Class<?>[]{java.sql.PreparedStatement.class},
                            (proxy, method, args) -> {
                                String name = method.getName();
                                if ("setString".equals(name) || "setObject".equals(name)
                                        || "setInt".equals(name) || "setLong".equals(name)) {
                                    store((int) args[0], args[1], capture.params);
                                    return null;
                                }
                                if ("executeQuery".equals(name)) {
                                    return counting ? countResultSet(sql) : rowResultSet(sql);
                                }
                                return defaultValue(method.getReturnType());
                            });
                }

                private ResultSet countResultSet(String sql) {
                    return resultSet(List.of(Map.of("c", (Object) (long) rowsFor(sql).size())), List.of("c"));
                }

                private ResultSet rowResultSet(String sql) {
                    return resultSet(rowsFor(sql), COLUMNS);
                }

                private ResultSet resultSet(List<Map<String, Object>> data, List<String> columns) {
                    int[] cursor = {-1};
                    ResultSetMetaData meta = metaData(columns);
                    return (ResultSet) Proxy.newProxyInstance(
                            getClass().getClassLoader(),
                            new Class<?>[]{ResultSet.class},
                            (proxy, method, args) -> {
                                String name = method.getName();
                                if ("next".equals(name)) {
                                    cursor[0]++;
                                    return cursor[0] < data.size();
                                }
                                if ("getMetaData".equals(name)) {
                                    return meta;
                                }
                                if (name.startsWith("get")) {
                                    Map<String, Object> current = data.get(cursor[0]);
                                    Object key = args != null && args.length > 0 ? args[0] : null;
                                    Object value = key instanceof Integer index
                                            ? current.get(columns.get(index - 1))
                                            : current.get(String.valueOf(key));
                                    return convert(method.getReturnType(), value);
                                }
                                return defaultValue(method.getReturnType());
                            });
                }

                private ResultSetMetaData metaData(List<String> columns) {
                    return (ResultSetMetaData) Proxy.newProxyInstance(
                            getClass().getClassLoader(),
                            new Class<?>[]{ResultSetMetaData.class},
                            (proxy, method, args) -> {
                                String name = method.getName();
                                if ("getColumnCount".equals(name)) {
                                    return columns.size();
                                }
                                if ("getColumnLabel".equals(name) || "getColumnName".equals(name)) {
                                    return columns.get((int) args[0] - 1);
                                }
                                return defaultValue(method.getReturnType());
                            });
                }
            };
        }

        private static Object convert(Class<?> type, Object value) {
            if (value == null) {
                return defaultValue(type);
            }
            if (type == long.class) {
                return ((Number) value).longValue();
            }
            if (type == int.class) {
                return ((Number) value).intValue();
            }
            if (type == String.class) {
                return String.valueOf(value);
            }
            return value;
        }

        private static void store(int index, Object value, List<Object> params) {
            while (params.size() < index) {
                params.add(null);
            }
            params.set(index - 1, value);
        }

        private static Object defaultValue(Class<?> type) {
            if (type == boolean.class) {
                return false;
            }
            if (type == int.class) {
                return 0;
            }
            if (type == long.class) {
                return 0L;
            }
            if (type == double.class) {
                return 0d;
            }
            if (type == float.class) {
                return 0f;
            }
            return null;
        }
    }
}
