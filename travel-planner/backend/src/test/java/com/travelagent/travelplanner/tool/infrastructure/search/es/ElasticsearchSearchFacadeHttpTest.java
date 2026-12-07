package com.travelagent.travelplanner.tool.infrastructure.search.es;

import com.fasterxml.jackson.databind.ObjectMapper;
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
 * 语义检索必须是 knn 查询、关键词检索必须带 four-way should、纠错只在零命中时触发。
 * 这样不用起真 ES 也能守住查询结构不被改坏。</p>
 */
class ElasticsearchSearchFacadeHttpTest {

    private HttpServer server;
    private final List<String> requestBodies = new ArrayList<>();
    private final AtomicInteger searchCount = new AtomicInteger();
    /** 每次搜索返回的响应体，按调用顺序消费。 */
    private final List<String> responses = new ArrayList<>();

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
        String response;
        if ("/_cluster/health".equals(path)) {
            response = "{\"status\":\"green\"}";
        } else if (path.endsWith("/_search")) {
            int index = searchCount.getAndIncrement();
            response = index < responses.size() ? responses.get(index) : emptyHits();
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
        // 调用顺序：①纠错前的精确判定 count ②原词搜索（零命中）③纠错 fuzzy ④纠错后重检
        responses.add("{\"hits\":{\"total\":{\"value\":0},\"hits\":[]}}");
        responses.add("{\"hits\":{\"total\":{\"value\":0},\"hits\":[]}}");
        responses.add("{\"hits\":{\"total\":{\"value\":1},\"hits\":[" + hitJson("西湖风景区", "杭州市") + "]}}");
        responses.add(oneHit("西湖风景区", "杭州市"));

        var result = facade.searchAttractions(
                com.travelagent.travelplanner.tool.application.SearchQuery.of("西胡"));

        assertThat(result.corrected()).isTrue();
        assertThat(result.correctedFrom()).isEqualTo("西胡");
        assertThat(result.correctedTo()).isEqualTo("西湖风景区");
        assertThat(searchCount.get()).isGreaterThanOrEqualTo(4);
        assertThat(requestBodies.stream().anyMatch(b -> b.contains("西湖风景区"))).isTrue();
    }

    @Test
    void hitDoesNotTriggerCorrection() {
        responses.add(oneHit("西湖风景区", "杭州市"));
        var result = facade.searchAttractions(
                com.travelagent.travelplanner.tool.application.SearchQuery.of("西湖"));

        assertThat(result.corrected()).isFalse();
        assertThat(result.correctedFrom()).isEmpty();
        assertThat(searchCount.get()).isEqualTo(1);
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
