package com.travelagent.travelplanner.itinerary.infrastructure.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.travelagent.travelplanner.common.security.OutboundUrlPolicy;
import com.travelagent.travelplanner.itinerary.application.TravelDataGateway.AttractionFact;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** 高德 Web 服务适配器：景点 POI 搜索。 */
@Component
public class AmapClient {

    private static final Pattern PROXY_PATH = Pattern.compile("^/v[3-5]/[A-Za-z0-9._/-]+$");

    private final RestClient restClient;
    private final String apiKey;

    /** 创建高德客户端。 */
    public AmapClient(
            @Value("${app.travel.amap.base-url:https://restapi.amap.com}") String baseUrl,
            @Value("${app.travel.amap.api-key:}") String apiKey,
            @Value("${app.security.outbound.allow-loopback:false}") boolean allowLoopback) {
        OutboundUrlPolicy.requireSafeHttpUrl(baseUrl, allowLoopback);
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(8));
        requestFactory.setReadTimeout(Duration.ofSeconds(20));
        this.restClient = RestClient.builder()
                .baseUrl(baseUrl.replaceAll("/+$", ""))
                .requestFactory(requestFactory)
                .build();
        this.apiKey = apiKey;
    }

    /** 搜索城市内的主要景点。 */
    public List<AttractionFact> findAttractions(String city) {
        if (apiKey == null || apiKey.isBlank()) {
            return List.of();
        }
        JsonNode response = restClient.get()
                .uri(uriBuilder -> uriBuilder.path("/v3/place/text")
                        .queryParam("key", apiKey)
                        .queryParam("keywords", "景点")
                        .queryParam("city", city)
                        .queryParam("types", "110000")
                        .queryParam("offset", 10)
                        .queryParam("page", 1)
                        .queryParam("extensions", "all")
                        .build())
                .retrieve()
                .body(JsonNode.class);
        if (response == null || !"1".equals(response.path("status").asText())) {
            return List.of();
        }
        List<AttractionFact> result = new ArrayList<>();
        int index = 0;
        for (JsonNode poi : response.path("pois")) {
            String name = poi.path("name").asText("").trim();
            if (name.isBlank()) {
                continue;
            }
            String address = poi.path("address").asText(city);
            String type = poi.path("type").asText("景点");
            BigDecimal estimatedCost = BigDecimal.valueOf(50L + (index % 3) * 30L);
            result.add(new AttractionFact(city, name, shortCategory(type), address, estimatedCost));
            index++;
        }
        return List.copyOf(result);
    }

    /**
     * 代理一次高德 Web 服务请求。
     *
     * @param path 已校验的高德接口路径
     * @param params 查询参数，不包含 key
     * @return 高德原始 JSON
     */
    public JsonNode proxy(String path, Map<String, String> params) {
        if (path == null || !PROXY_PATH.matcher(path).matches() || path.contains("..")) {
            throw new IllegalArgumentException("不支持的高德接口路径: " + path);
        }
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("AMAP_API_KEY 未配置");
        }
        return restClient.get()
                .uri(uriBuilder -> {
                    uriBuilder.path(path);
                    params.forEach((name, value) -> {
                        if (!"key".equals(name) && value != null && !value.isBlank()) {
                            uriBuilder.queryParam(name, value);
                        }
                    });
                    return uriBuilder.queryParam("key", apiKey).build();
                })
                .retrieve()
                .body(JsonNode.class);
    }

    private String shortCategory(String type) {
        String[] parts = type.split(";");
        return parts.length == 0 || parts[parts.length - 1].isBlank() ? "景点" : parts[parts.length - 1];
    }

    /**
     * 高德 key 的只读出口：前端加载 JS API 时要用，key 本身仍只配在服务端环境变量里。
     *
     * @return key，未配置时为空串
     */
    public String apiKey() {
        return apiKey == null ? "" : apiKey;
    }
}
