package com.travelagent.travelplanner.map.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.travelagent.travelplanner.itinerary.infrastructure.tool.AmapClient;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 地图点的详情：把高德 POI 的实景图、评分、营业时间、电话捞出来给右栏卡片用。
 *
 * <p>成稿里每个段都带 {@code poi_id}，前端点图上的圆点时拿它来问这里；
 * 这样"点一个点看图看介绍"不需要重新搜一遍关键词，也不会把 key 暴露到浏览器。</p>
 *
 * <p>结果在内存里缓存：同一份行程反复点同一个点很常见，没必要每次都打高德的配额。</p>
 */
@RestController
@RequestMapping("/api/v1/map")
public class MapPoiController {

    private static final Logger log = LoggerFactory.getLogger(MapPoiController.class);

    /** 写真张数上限：右栏就那么点地方，三张足够浏览。 */
    private static final int MAX_PHOTOS = 3;

    private static final int MAX_CACHE = 500;

    private final AmapClient amapClient;

    private final Map<String, Map<String, Object>> cache = new ConcurrentHashMap<>();

    /** 构造。 */
    public MapPoiController(AmapClient amapClient) {
        this.amapClient = amapClient;
    }

    /**
     * 查一个 POI 的详情。
     *
     * @param poiId 高德 POI id（成稿 segment 里自带）
     * @return 名称、类型、评分、人均、营业时间、电话、实景图地址；查不到时 photos 为空
     */
    @GetMapping("/poi")
    public ResponseEntity<Map<String, Object>> poi(@RequestParam("poiId") String poiId) {
        String id = poiId == null ? "" : poiId.trim();
        if (id.isEmpty() || id.length() > 40) {
            return ResponseEntity.badRequest().build();
        }
        Map<String, Object> cached = cache.get(id);
        if (cached != null) {
            return ResponseEntity.ok().cacheControl(CacheControl.noCache()).body(cached);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("poiId", id);
        body.put("photos", List.of());
        try {
            JsonNode response = amapClient.proxy("/v3/place/detail", Map.of("id", id, "extensions", "all"));
            JsonNode poi = response == null ? null : response.path("pois").path(0);
            if (poi != null && !poi.isMissingNode()) {
                body.put("name", poi.path("name").asText(""));
                body.put("type", shortType(poi.path("type").asText("")));
                body.put("address", poi.path("address").asText(""));
                body.put("tel", poi.path("tel").asText(""));
                JsonNode biz = poi.path("biz_ext");
                body.put("rating", biz.path("rating").asText(""));
                body.put("cost", biz.path("cost").asText(""));
                body.put("openTime", tidyOpenTime(biz.path("open_time").asText("")));
                List<String> photos = new ArrayList<>();
                for (JsonNode photo : poi.path("photos")) {
                    String url = photo.path("url").asText("");
                    if (!url.isBlank()) {
                        photos.add(url);
                    }
                    if (photos.size() >= MAX_PHOTOS) {
                        break;
                    }
                }
                body.put("photos", List.copyOf(photos));
            }
        } catch (RuntimeException ex) {
            // 高德抽风不该让卡片整体报错：前台还有成稿里的地址、备注可用
            log.warn("POI 详情获取失败 {}: {}", id, ex.getMessage());
        }
        if (cache.size() < MAX_CACHE) {
            cache.put(id, body);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noCache()).body(body);
    }

    /** 高德的类型是 "风景名胜;风景名胜;国家级景点" 这种，只留最后一级。 */
    private String shortType(String type) {
        String[] parts = type.split(";");
        return parts.length == 0 || parts[parts.length - 1].isBlank() ? "地点" : parts[parts.length - 1];
    }

    /**
     * 高德的 open_time 常把同一段时间重复几遍（"06:30-22:30 06:30-22:30 09:00-18:00"），
     * 去重后再用顿号连起来，卡片上才不会一屏重复。
     */
    private String tidyOpenTime(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        Set<String> seen = new LinkedHashSet<>();
        for (String piece : raw.trim().split("\\s+")) {
            if (!piece.isBlank()) {
                seen.add(piece);
            }
        }
        return String.join("、", seen);
    }
}
