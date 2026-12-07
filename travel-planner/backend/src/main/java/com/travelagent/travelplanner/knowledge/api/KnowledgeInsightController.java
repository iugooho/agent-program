package com.travelagent.travelplanner.knowledge.api;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.knowledge.application.KnowledgeGraphService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 规划台用的知识库只读接口：看命中节点的子图、点开一个节点看详情。
 *
 * <p>和 {@code /api/v1/admin/knowledge} 的区别只有一个：这里是给普通规划用户看的，
 * 落在 {@code anyRequest().authenticated()} 之下，只要登录就能读，不需要
 * {@code admin.console.access}。写操作一律仍在 admin 那套里，不在这里开。</p>
 */
@RestController
@RequestMapping("/api/v1/knowledge")
@Tag(name = "规划台知识库", description = "命中节点子图与节点详情（登录即可读）")
public class KnowledgeInsightController {

    private final KnowledgeGraphService service;

    /**
     * 构造控制器。
     *
     * @param service 图谱服务
     */
    public KnowledgeInsightController(KnowledgeGraphService service) {
        this.service = service;
    }

    /**
     * 按节点键取子图：核心节点 + 一跳邻居，命中节点一定画得出来。
     *
     * @param keys 逗号分隔的节点键
     * @param limit 节点上限，默认 120
     * @return 图数据
     */
    @GetMapping("/focus")
    @Operation(summary = "按节点键取子图（含一跳邻居）")
    public ApiResponse<KgGraphPayload> focus(
            @RequestParam String keys,
            @RequestParam(required = false, defaultValue = "120") Integer limit) {
        List<String> list = Arrays.stream(keys.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
        return ApiResponse.ok(service.focus(list, limit));
    }

    /**
     * 单节点详情 + 一跳邻居，右栏点开时用。
     *
     * @param key 节点业务键
     * @param limit 邻居上限，默认 20
     * @return node + neighbours
     */
    @GetMapping("/node")
    @Operation(summary = "节点详情（含邻居与关系）")
    public ApiResponse<Map<String, Object>> node(
            @RequestParam String key,
            @RequestParam(required = false, defaultValue = "20") Integer limit) {
        return ApiResponse.ok(service.nodeDetail(key, limit));
    }
}
