package com.travelagent.travelplanner.knowledge.api;

import java.util.List;
import java.util.Map;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.knowledge.application.KnowledgeGraphService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import jakarta.validation.Valid;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台知识图谱：看图、增删改查、回放某次 run 点亮了哪些节点。
 *
 * <p>权限由 {@code SecurityConfig} 的 {@code /api/v1/admin/**} 统一要求
 * {@code admin.console.access}，这里不再逐接口加注解。</p>
 */
@RestController
@RequestMapping("/api/v1/admin/knowledge")
@Tag(name = "后台知识图谱", description = "图谱可视化、节点与边的增删改查、run 命中回放")
@PreAuthorize("hasAuthority('knowledge.node.read')")
public class KnowledgeGraphController {

    private final KnowledgeGraphService service;

    /**
     * 构造控制器。
     *
     * @param service 图谱服务
     */
    public KnowledgeGraphController(KnowledgeGraphService service) {
        this.service = service;
    }

    /**
     * 取整张图（或按名称搜出来的子图）。
     *
     * @param q 名称模糊搜索，空则全量
     * @param limit 节点上限，默认 600
     * @return 图数据
     */
    @GetMapping("/graph")
    @Operation(summary = "取图谱（节点 + 两端都在图内的边）")
    public ApiResponse<KgGraphPayload> graph(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Integer limit) {
        return ApiResponse.ok(service.graph(q, limit));
    }

    /**
     * 以给定节点为核心取子图：核心 + 一跳邻居，保证点亮的节点一定在画面里。
     *
     * @param keys 逗号分隔的节点键
     * @param limit 节点上限
     * @return 图数据
     */
    @GetMapping("/focus")
    @Operation(summary = "按节点键取子图（包含一跳邻居）")
    public ApiResponse<KgGraphPayload> focus(
            @RequestParam String keys,
            @RequestParam(required = false) Integer limit) {
        List<String> list = java.util.Arrays.stream(keys.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
        return ApiResponse.ok(service.focus(list, limit));
    }

    /**
     * 节点分页。     *
     * @param q 名称模糊
     * @param type 类型
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 分页结果
     */
    @GetMapping("/nodes")
    @Operation(summary = "节点分页")
    public ApiResponse<Map<String, Object>> nodes(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String type,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(service.pageNodes(q, type, page, size));
    }

    /**
     * 新建节点。
     *
     * @param req 节点内容
     * @return 新节点
     */
    @PreAuthorize("hasAuthority('knowledge.node.write')")
    @PostMapping("/nodes")
    @Operation(summary = "新建节点")
    public ApiResponse<KgNodeView> createNode(@Valid @RequestBody KgNodeUpsertRequest req) {
        return ApiResponse.ok(service.createNode(req));
    }

    /**
     * 修改节点。
     *
     * @param nodeKey 节点键
     * @param req 新内容
     * @return 修改后的节点
     */
    @PreAuthorize("hasAuthority('knowledge.node.write')")
    @PutMapping("/nodes/{nodeKey}")
    @Operation(summary = "修改节点")
    public ApiResponse<KgNodeView> updateNode(
            @PathVariable String nodeKey, @Valid @RequestBody KgNodeUpsertRequest req) {
        return ApiResponse.ok(service.updateNode(nodeKey, req));
    }

    /**
     * 删除节点（连带它的边）。
     *
     * @param nodeKey 节点键
     * @return 空
     */
    @PreAuthorize("hasAuthority('knowledge.node.write')")
    @DeleteMapping("/nodes/{nodeKey}")
    @Operation(summary = "删除节点，连带删除挂在它身上的边")
    public ApiResponse<Void> deleteNode(@PathVariable String nodeKey) {
        service.deleteNode(nodeKey);
        return ApiResponse.ok(null);
    }

    /**
     * 边分页。
     *
     * @param nodeKey 只看这个节点的边
     * @param page 页码
     * @param size 每页条数
     * @return 分页结果
     */
    @GetMapping("/edges")
    @Operation(summary = "边分页")
    public ApiResponse<Map<String, Object>> edges(
            @RequestParam(required = false) String nodeKey,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(service.pageEdges(nodeKey, page, size));
    }

    /**
     * 新建边。
     *
     * @param req 边内容
     * @return 新边
     */
    @PreAuthorize("hasAuthority('knowledge.node.write')")
    @PostMapping("/edges")
    @Operation(summary = "新建边")
    public ApiResponse<KgEdgeView> createEdge(@Valid @RequestBody KgEdgeUpsertRequest req) {
        return ApiResponse.ok(service.createEdge(req));
    }

    /**
     * 修改边。
     *
     * @param edgeKey 边键
     * @param req 新内容
     * @return 修改后的边
     */
    @PreAuthorize("hasAuthority('knowledge.node.write')")
    @PutMapping("/edges/{edgeKey}")
    @Operation(summary = "修改边")
    public ApiResponse<KgEdgeView> updateEdge(
            @PathVariable String edgeKey, @Valid @RequestBody KgEdgeUpsertRequest req) {
        return ApiResponse.ok(service.updateEdge(edgeKey, req));
    }

    /**
     * 删除边。
     *
     * @param edgeKey 边键
     * @return 空
     */
    @PreAuthorize("hasAuthority('knowledge.node.write')")
    @DeleteMapping("/edges/{edgeKey}")
    @Operation(summary = "删除边")
    public ApiResponse<Void> deleteEdge(@PathVariable String edgeKey) {
        service.deleteEdge(edgeKey);
        return ApiResponse.ok(null);
    }

    /**
     * 最近有命中记录的 run，供回放选择。
     *
     * @param limit 条数
     * @return run 列表
     */
    @GetMapping("/runs")
    @Operation(summary = "最近有命中记录的 run")
    public ApiResponse<List<Map<String, Object>>> runs(@RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.ok(service.recentRuns(limit));
    }

    /**
     * 某次 run 点亮的节点与边。
     *
     * @param runId run id
     * @return 命中内容
     */
    @GetMapping("/runs/{runId}/hits")
    @Operation(summary = "某次 run 的命中节点与边")
    public ApiResponse<Map<String, Object>> runHits(@PathVariable String runId) {
        return ApiResponse.ok(service.runHits(runId));
    }
}
