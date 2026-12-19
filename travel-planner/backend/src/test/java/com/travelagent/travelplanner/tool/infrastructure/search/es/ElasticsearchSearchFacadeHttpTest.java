package com.travelagent.travelplanner.tool.infrastructure.search.es;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.tool.application.SearchQuery;
import com.travelagent.travelplanner.tool.application.SearchResult;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ES 检索门面的 HTTP 层单测。
 *
 * <p>用 JDK 自带的 {@link HttpServer} 假扮 Elasticsearch，断言真正发出去的 DSL：
 * 语义检索必须是 knn 查询、关键词检索必须带 four-way should、纠错只对「单条命中或零命中」
 * 的存疑输入触发，且正确输入不会被改词。</p>
 */
class ElasticsearchSearchFacadeHttpTest {

    private HttpServer server;
    private final List<String> requestBodies = new ArrayList<>();
    /** 每次请求的原始 URI（含查询参数），用来断言 from/search_after 的取舍。 */
    private final List<String> requestUris = new ArrayList<>();
    private final AtomicInteger searchCount = new AtomicInteger();
    /** 每次搜索返回的响应体，按调用顺序消费。 */
    private final List<String> responses = new ArrayList<>();
    /**
     * 非空时按请求体决定响应，替代上面的顺序队列。
     *
     * <p>只要用例关心的是「某类请求得到什么结果」，就不该依赖请求的先后顺序：
     * 检索流程多加一步探测，顺序队列就会整体错位，用例看起来像坏了但功能其实是好的。</p>
     */
    private java.util.function.Function<String, String> responder;

    private ElasticsearchSearchFacade facade;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        ElasticsearchSearchProperties props = new ElasticsearchSearchProperties(
                true, List.of(base), "", "", "travel_", Duration.ofSeconds(5),
                "travel_attractions_n5a", true, 8, "", "", "text-embedding-3-small", 0.2d);
        facade = new ElasticsearchSearchFacade(props, new ObjectMapper(),
                new EmbeddingEncoder(props, new ObjectMapper()));
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requestBodies.add(body);
        requestUris.add(exchange.getRequestURI().toString());
        String response;
        if ("/_cluster/health".equals(path)) {
            response = "{\"status\":\"green\"}";
        } else if (path.endsWith("/_search")) {
            int index = searchCount.getAndIncrement();
            String queued = index < responses.size() ? responses.get(index) : emptyHits();
            response = responder != null ? responder.apply(body) : queued;
        } else {
            response = "{}";
        }
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String emptyHits() {
        return "{\"hits\":{\"total\":{\"value\":0},\"hits\":[]}}";
    }

    private static String hitJson(String name, String city) {
        return "{\"_id\":\"111\",\"_score\":9.5,"
                + "\"_source\":{\"name\":\"" + name + "\",\"city\":\"" + city + "\","
                + "\"address\":\"" + city + "\",\"sourceName\":\"全国5A级景区库\"},"
                + "\"highlight\":{\"name\":[\"<em>" + name + "</em>\"]}}";
    }

    private static String oneHit(String name, String city) {
        return "{\"hits\":{\"total\":{\"value\":1},\"hits\":[" + hitJson(name, city) + "]}}";
    }

    /** 纠错候选命中：纠错链路要读 fullPinyin 与 popularity 才判得出该不该采纳。 */
    private static String candidateHit(String name, String fullPinyin, int popularity) {
        return "{\"hits\":{\"total\":{\"value\":1},\"hits\":[{\"_id\":\"111\",\"_score\":9.5,"
                + "\"_source\":{\"name\":\"" + name + "\",\"fullPinyin\":\"" + fullPinyin + "\","
                + "\"popularity\":" + popularity + "}}]}}";
    }

    /** 精确计数 + 热度两步探测的响应：命中的东西够热门，说明用户输对了。 */
    private static String exactProbe(String popularity) {
        return "{\"hits\":{\"total\":{\"value\":1},\"hits\":[{\"_source\":{\"popularity\":"
                + popularity + "}}]}}";
    }

    @Test
    void semanticSearchSendsKnnQuery() {
        responses.add(oneHit("西湖风景区", "杭州市"));
        var result = facade.semanticSearch(
                com.travelagent.travelplanner.tool.application.SearchQuery.semantic("带孩子爬山"));

        assertThat(result.semantic()).isTrue();
        assertThat(result.hits()).hasSize(1);
        String body = requestBodies.stream().filter(b -> b.contains("knn")).findFirst().orElse("");
        assertThat(body).contains("\"knn\"")
                .contains("\"field\":\"embedding\"")
                .contains("\"num_candidates\":200")
                .contains("\"similarity\":0.2");
    }

    @Test
    void keywordSearchUsesFourWayShould() {
        // 调用顺序：①hasPinyinPrefix 探测（prefix fullPinyin，返回 1 条表示有前缀命中）
        //          ②正式检索
        responses.add(oneHit("西湖风景区", "杭州市"));
        responses.add(oneHit("西湖风景区", "杭州市"));
        try {
            facade.searchAttractions(
                    com.travelagent.travelplanner.tool.application.SearchQuery.of("xihu"));
        } catch (RuntimeException ignored) {
            // 假 ES 响应不完整时门面按约定吞异常返回空结果；本用例只断言请求体形态。
        }

        String body = requestBodies.stream()
                .filter(b -> b.contains("multi_match"))
                .findFirst()
                .orElse("");
        // 拼音串走满四路：multi_match + pinyin（match_phrase）+ initials + keyword
        assertThat(body).contains("multi_match")
                .contains("\"match_phrase\":{\"name.pinyin\"")
                .contains("name.initials")
                .contains("name.keyword");
    }

    @Test
    void chineseKeywordUsesThreeShouldWithoutPinyinPrefix() {
        responses.add(oneHit("西湖风景区", "杭州市"));
        try {
            facade.searchAttractions(
                    com.travelagent.travelplanner.tool.application.SearchQuery.of("西湖"));
        } catch (RuntimeException ignored) {
            // 同上
        }

        String body = requestBodies.stream()
                .filter(b -> b.contains("multi_match"))
                .findFirst()
                .orElse("");
        // 中文输入不加 pinyin 那一路（整词拼音 token 会让中文误命中），只有三路
        assertThat(body).contains("multi_match")
                .contains("name.initials")
                .contains("name.keyword")
                .doesNotContain("\"match_phrase\":{\"name.pinyin\"");
    }

    @Test
    void zeroHitTriggersCorrectionAndRetries() {
        // 原词零命中 → 先确认不是正确输入（精确计数 0）→ 纠错候选 → 用纠错词重检。
        // 按请求内容应答：纠错链路里「同音纠错」和「编辑距离」哪一步先命中，
        // 取决于本地拼音词表是否可用，用例不该绑定这个先后顺序。
        responder = body -> {
            if (body.contains("\"track_total_hits\":true")) {
                return emptyHits(); // 原词不算正确输入
            }
            if (body.contains("西湖风景区")) {
                return oneHit("西湖风景区", "杭州市"); // 纠错后重检
            }
            if (body.contains("namePinyin") || body.contains("function_score")) {
                return candidateHit("西湖风景区", "xihufengjingqu", 95); // 同音 / 编辑距离候选
            }
            if (body.contains("fullPinyin")) {
                return emptyHits(); // 拼音前缀探测
            }
            return emptyHits(); // 原词检索零命中
        };

        var result = facade.searchAttractions(
                com.travelagent.travelplanner.tool.application.SearchQuery.of("西胡"));

        assertThat(result.corrected()).isTrue();
        assertThat(result.correctedFrom()).isEqualTo("西胡");
        assertThat(result.correctedTo()).isEqualTo("西湖风景区");
        assertThat(result.hits()).isNotEmpty();
        assertThat(searchCount.get()).isGreaterThanOrEqualTo(4);
        assertThat(requestBodies.stream().anyMatch(b -> b.contains("西湖风景区"))).isTrue();
    }

    @Test
    void hitDoesNotTriggerCorrection() {
        // 单条命中也会走纠错判定（库里确实存在「西胡林天主堂」这种冷门同名），
        // 但只要精确命中且热度达标，就判定为用户输对了：不改词、不重检。
        responder = body -> {
            if (body.contains("\"track_total_hits\":true")) {
                return "{\"hits\":{\"total\":{\"value\":1},\"hits\":[]}}";
            }
            if (body.contains("\"_source\":[\"popularity\"]")) {
                return exactProbe("90");
            }
            if (body.contains("function_score")) {
                return emptyHits();
            }
            return oneHit("西湖风景区", "杭州市");
        };

        var result = facade.searchAttractions(
                com.travelagent.travelplanner.tool.application.SearchQuery.of("西湖"));

        assertThat(result.corrected()).isFalse();
        assertThat(result.correctedFrom()).isEmpty();
        assertThat(result.total()).isEqualTo(1);
        // 只有「检索 + 精确计数 + 热度」三次请求，没有拿纠错词重检
        assertThat(searchCount.get()).isEqualTo(3);
        assertThat(requestBodies.stream().noneMatch(b -> b.contains("function_score"))).isTrue();
    }

    /** 一页带 sort 值的命中：ES 做 search_after 时每条 hit 都会回带 sort 数组。 */
    private static String pageWithSort(int total, int count) {
        StringBuilder hits = new StringBuilder();
        for (int i = 1; i <= count; i++) {
            if (i > 1) {
                hits.append(',');
            }
            hits.append("{\"_id\":\"").append(i).append("\",\"_score\":1.0,"
                    + "\"_source\":{\"name\":\"景区").append(i).append("\",\"city\":\"杭州市\"},"
                    + "\"sort\":[100,\"景区").append(i).append("\",").append(i).append("]}");
        }
        return "{\"hits\":{\"total\":{\"value\":" + total + "},\"hits\":[" + hits + "]}}";
    }

    @Test
    void browsePageCarriesSearchAfterCursorForDeepPaging() {
        responses.add(pageWithSort(5, 2));
        SearchResult first = facade.searchAttractions(SearchQuery.browse("attraction", 1, 2));

        assertThat(first.hits()).hasSize(2);
        assertThat(first.nextCursor()).isNotBlank();
        String firstBody = requestBodies.get(requestBodies.size() - 1);
        assertThat(firstBody).contains("\"popularity\":{")
                .contains("\"missing\":\"_last\"")
                .contains("\"id\":{\"order\":\"asc\"}")
                .doesNotContain("search_after");

        responses.add(pageWithSort(5, 2));
        SearchResult second = facade.searchAttractions(
                SearchQuery.browse("attraction", 2, 2).withCursor(first.nextCursor()));
        assertThat(second.hits()).hasSize(2);
        assertThat(second.nextCursor()).isNotBlank();
        String secondBody = requestBodies.get(requestBodies.size() - 1);
        assertThat(secondBody).contains("\"search_after\":[100,\"景区2\",2]");
        String secondUri = requestUris.get(requestUris.size() - 1);
        assertThat(secondUri).contains("size=2").doesNotContain("from=");
    }

    @Test
    void keywordSearchSortsByScoreThenIdForCursorStability() {
        responses.add(pageWithSort(5, 2));
        facade.searchAttractions(SearchQuery.of("西湖"));
        String body = requestBodies.get(requestBodies.size() - 1);
        assertThat(body).contains("\"_score\":{\"order\":\"desc\"}")
                .contains("\"id\":{\"order\":\"asc\"}");
    }

    @Test
    void lastPartialPageHasNoNextCursor() {
        responses.add(pageWithSort(5, 1));
        SearchResult last = facade.searchAttractions(SearchQuery.browse("attraction", 3, 2));
        assertThat(last.nextCursor()).isEmpty();
    }

    @Test
    void malformedCursorFallsBackToOffsetPaging() {
        responses.add(pageWithSort(5, 2));
        SearchResult result = facade.searchAttractions(
                SearchQuery.browse("attraction", 1, 2).withCursor("not-a-cursor!!"));
        assertThat(result.hits()).hasSize(2);
        String uri = requestUris.get(requestUris.size() - 1);
        assertThat(uri).contains("from=0");
    }

    @Test
    void emptyIndexReportsUnavailableGracefully() {
        responses.add(emptyHits());
        var result = facade.searchAttractions(
                com.travelagent.travelplanner.tool.application.SearchQuery.of("zzzzzz"));
        assertThat(result.total()).isZero();
        assertThat(result.hits()).isEmpty();
        assertThat(result.corrected()).isFalse();
    }

    @Test
    void availableReflectsClusterHealth() {
        assertThat(facade.available()).isTrue();
    }
}
