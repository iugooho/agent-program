package com.travelagent.travelplanner.map.api;

import com.travelagent.travelplanner.itinerary.infrastructure.tool.AmapClient;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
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

    /** 浏览器用的 Web 端(JS API) key；与 Web 服务 key 平台不同，混用会被高德拒绝、底图空白。 */
    private final String jsKey;

    /** JS API 安全密钥：2021-12 之后申请的 key 必须配对，缺了脚本能加载但底图不出瓦片。 */
    private final String securityCode;

    /** 构造。 */
    public MapConfigController(
            AmapClient amapClient,
            @Value("${app.travel.amap.js-key:}") String jsKey,
            @Value("${app.travel.amap.security-code:}") String securityCode) {
        this.amapClient = amapClient;
        this.jsKey = jsKey;
        this.securityCode = securityCode;
    }

    /**
     * 前端加载高德 JS API 需要的信息。
     *
     * @return {@code {key, version, securityJsCode}}，key 为空时前端会自动退到本地底图
     */
    @GetMapping("/config")
    public ResponseEntity<Map<String, String>> config() {
        // 优先给 JS key；没配 JS key 时退回 Web 服务 key（老环境可能同一把，能跑就不动）
        String key = jsKey == null || jsKey.isBlank() ? amapClient.apiKey() : jsKey;
        Map<String, String> body = new LinkedHashMap<>();
        body.put("key", key == null ? "" : key);
        body.put("version", "2.0");
        // 空串表示没配，前端不会往 window 上挂这个东西
        body.put("securityJsCode", securityCode == null ? "" : securityCode);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noCache())
                .body(body);
    }
}
