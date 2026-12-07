package com.travelagent.travelplanner.map.api;

import com.travelagent.travelplanner.itinerary.infrastructure.tool.AmapClient;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 地图配置：把高德 JS API 的 key 交给前端，key 只配在服务端。
 *
 * <p>为什么不在前端写死 key：key 要跟着环境走（本地、测试、线上各一把），
 * 写死在源码里就得改代码发版；从后端读配置，换 key 只改环境变量。</p>
 *
 * <p>前端拿到 key 后自己加载 {@code https://webapi.amap.com/maps?v=2.0&key=...}，
 * 右栏那张是真正可拖动、可缩放的动态地图，不是静态图。</p>
 */
@RestController
@RequestMapping("/api/v1/map")
public class MapConfigController {

    private final AmapClient amapClient;

    /** 构造。 */
    public MapConfigController(AmapClient amapClient) {
        this.amapClient = amapClient;
    }

    /**
     * 前端加载高德 JS API 需要的信息。
     *
     * @return {@code {key, version}}，key 为空时前端会自动退到本地底图
     */
    @GetMapping("/config")
    public ResponseEntity<Map<String, String>> config() {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("key", amapClient.apiKey());
        body.put("version", "2.0");
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noCache())
                .body(body);
    }
}
