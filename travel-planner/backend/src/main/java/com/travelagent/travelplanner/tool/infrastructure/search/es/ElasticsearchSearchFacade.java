package com.travelagent.travelplanner.tool.infrastructure.search.es;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.tool.application.CorrectionResult;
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
    /** 纠错第二步的最低相似度门槛：低于此分数的都是拼音 token 碎片误配（实测噪音约 13.3，真命中 15.3）。 */
    /**
     * 纠错二次过滤的分数下限。
     *
     * <p>实测：真拼错（xihuuu → 西湖风景名胜区）拿 12.15 分；
     * 无意义串（zzzzzzzz）在只剩「整词拼音 + 完整名称」两路召回后最高只有 3 分左右，
     * 因此 10 分同时能拦住噪音、留住真实拼写错误。</p>
     */
    private static final double CORRECT_MIN_SCORE = 10.0;

    private final ElasticsearchSearchProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public ElasticsearchSearchFacade(
            ElasticsearchSearchProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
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
            // suggest 字段是 completion 类型，但 canal-adapter 无法写入 {input,weight} 结构，
            // 因此实际联想走 name.prefix（edge_ngram 1..20）+ 拼音字段 name 的组合检索。
            result.addAll(prefixSuggest(fragment, safeLimit));
        } catch (RuntimeException ex) {
            log.warn("ES 联想失败，降级为空: fragment={}, cause={}", fragment, ex.getMessage());
        }
        return result;
    }

    private List<Suggestion> prefixSuggest(String fragment, int limit) {
        // 四路召回：
        //   ① name.prefix 前缀匹配（edge_ngram 1..20，中文/全拼/首字母任意前缀都能命中）
        //   ② name.pinyin 前缀匹配（整词拼音 xihushidi，支撑 xixi -> 西溪湿地）
        //   ②' name.initials 首字母匹配（xxsd，支撑 xh / xxsd -> 西溪湿地）
        //   ③ name.keyword 完全相等（权重最高，命中即置顶）
        //   ④ name 主字段完全命中
        Map<String, Object> body = Map.of(
                "size", limit,
                "_source", List.of("name", "city"),
                "query", Map.of(
                        "bool", Map.of(
                                "should", List.of(
                                        Map.of("match_phrase_prefix",
                                                Map.of("name.prefix", Map.of("query", fragment, "boost", 2.0))),
                                        Map.of("match_phrase_prefix",
                                                Map.of("name.pinyin", Map.of("query", fragment, "boost", 2.0))),
                                        Map.of("match",
                                                Map.of("name.initials", Map.of("query", fragment, "boost", 1.5))),
                                        Map.of("term",
                                                Map.of("name.keyword", Map.of("value", fragment, "boost", 5.0))),
                                        Map.of("term",
                                                Map.of("name", Map.of("value", fragment, "boost", 3.0)))),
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
        return search(properties.attractionsIndex(), query, List.of("name", "address", "tags"));
    }

    private SearchResult search(String index, SearchQuery query, List<String> highlightFields) {
        try {
            Map<String, Object> body = buildSearchBody(query, highlightFields);
            JsonNode node = execute("POST",
                    "/" + index + "/_search?from=" + query.offset() + "&size=" + query.size(), body);
            if (node == null) {
                return SearchResult.empty(query.page(), query.size());
            }
            long total = node.path("hits").path("total").path("value").asLong(0);
            List<SearchHit> hits = new ArrayList<>();
            for (JsonNode hit : node.path("hits").path("hits")) {
                hits.add(toHit(hit));
            }
            return new SearchResult(total, query.page(), query.size(), hits);
        } catch (RuntimeException ex) {
            log.warn("ES 检索失败，降级为空: index={}, keyword={}, cause={}",
                    index, query.keyword(), ex.getMessage());
            return SearchResult.empty(query.page(), query.size());
        }
    }

    private Map<String, Object> buildSearchBody(SearchQuery query, List<String> highlightFields) {
        List<Object> must = new ArrayList<>();
        List<Object> filter = new ArrayList<>();

        if (query.keyword() != null && !query.keyword().isBlank()) {
            // 多字段加权：名称 > 整词拼音 > 名称前缀 > 标签 > 地址；fuzziness=AUTO 支撑错别字容错
            must.add(Map.of("multi_match", Map.of(
                    "query", query.keyword(),
                    "fields", List.of("name^3", "name.pinyin^3", "name.prefix^2", "tags^2", "address", "city"),
                    "type", "best_fields",
                    "fuzziness", "AUTO",
                    "operator", "or")));
        } else {
            must.add(Map.of("match_all", Map.of()));
        }

        if (query.city() != null && !query.city().isBlank()) {
            filter.add(Map.of("term", Map.of("city.keyword", query.city())));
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
            // 景点用 ticket，酒店用 pricePerNight；用两个可选字段做 OR
            filter.add(Map.of("bool", Map.of("should", List.of(
                    Map.of("range", Map.of("ticket", range)),
                    Map.of("range", Map.of("pricePerNight", range))),
                    "minimum_should_match", 1)));
        }

        Map<String, Object> highlight = new LinkedHashMap<>();
        highlight.put("pre_tags", List.of(PRE_TAG));
        highlight.put("post_tags", List.of(POST_TAG));
        highlight.put("fields", highlightFields.stream()
                .collect(LinkedHashMap::new, (m, f) -> m.put(f, Map.of("fragment_size", 80)), Map::putAll));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", Map.of("bool", Map.of("must", must, "filter", filter)));
        body.put("highlight", highlight);
        body.put("_source", List.of("name", "city", "address", "location", "sourceName"));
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
        String summary = source.hasNonNull("address")
                ? source.path("address").asText("")
                : source.path("location").asText("");
        return new SearchHit(
                hit.path("_id").asLong(0),
                source.path("name").asText(""),
                source.path("city").asText(""),
                summary,
                hit.path("_score").asDouble(0),
                highlightMap,
                source.path("sourceName").asText(""),
                false);
    }

    @Override
    public CorrectionResult correct(String term) {
        if (term == null || term.isBlank()) {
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
                exactClauses.add(Map.of("term", Map.of("name", normalized)));
                exactClauses.add(Map.of("term", Map.of("name.keyword", normalized)));
            }
            Map<String, Object> exactQuery = Map.of(
                    "bool", Map.of(
                            "should", exactClauses,
                            "minimum_should_match", 1));
            long exact = countHits(properties.attractionsIndex(), exactQuery);
            if (exact > 0) {
                return CorrectionResult.unchanged(term);
            }
            // 第二步：编辑距离容错。只对「整词拼音 + 完整名称」做 fuzzy，
            // 不碰 name.prefix（否则任意串的前缀都能命中，等于永远纠错成功）。
            // best_fields + operator:and 会把长串切出的短 token 与文档短 token 配对，
            // 造成 zzzzzzzz 命中「同步验证景点B」这类误判；most_fields 只按整体相似度排序，
            // 再配合下面的分数阈值二次过滤。
            Map<String, Object> fuzzyMatch = Map.of(
                    "query", term,
                    "fields", List.of("name.pinyin^5", "name.keyword^3"),
                    "fuzziness", "AUTO:4,8",
                    "prefix_length", 1,
                    "type", "most_fields");
            Map<String, Object> body = Map.of(
                    "size", 1,
                    "_source", List.of("name"),
                    "min_score", CORRECT_MIN_SCORE,
                    "query", Map.of("multi_match", fuzzyMatch));
            JsonNode node = execute("POST", "/" + properties.attractionsIndex() + "/_search", body);
            if (node != null) {
                JsonNode hits = node.path("hits").path("hits");
                if (hits.isArray() && hits.size() > 0) {
                    String suggestion = hits.get(0).path("_source").path("name").asText("");
                    if (!suggestion.isBlank() && !suggestion.equals(term)) {
                        return CorrectionResult.fix(term, suggestion, "fuzzy");
                    }
                }
            }
            return CorrectionResult.unchanged(term);
        } catch (RuntimeException ex) {
            log.warn("ES 纠错失败，返回原词: term={}, cause={}", term, ex.getMessage());
            return CorrectionResult.unchanged(term);
        }
    }

    private long countHits(String index, Map<String, Object> query) {
        Map<String, Object> body = Map.of("size", 0, "track_total_hits", true, "query", query);
        JsonNode node = execute("POST", "/" + index + "/_search", body);
        return node == null ? 0 : node.path("hits").path("total").path("value").asLong(0);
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
