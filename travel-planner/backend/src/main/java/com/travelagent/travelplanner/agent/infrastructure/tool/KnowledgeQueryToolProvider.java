package com.travelagent.travelplanner.agent.infrastructure.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.travelagent.travelplanner.agent.application.tool.ToolInvocation;
import com.travelagent.travelplanner.agent.application.tool.ToolProvider;
import com.travelagent.travelplanner.knowledge.application.KnowledgeGraphService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 知识图谱查询工具：智能体侧 {@code query_knowledge} / {@code explore_knowledge} 的幕后实现。
 *
 * <p>为什么由 Java 出这一层：图谱库连接串、SQL 与字段口径只维护一份。
 * Python 那边（{@code app/tools/kg.py}）只描述"要查什么"，
 * 增删节点、改字段都不会让智能体拿到另一套口径的数据。</p>
 *
 * <p>动作约定：{@code search}（默认）按名称/类型/省/市查节点；
 * {@code neighbors} 取某个地点的一跳关联；{@code stats} 报库规模。</p>
 */
@Component
public class KnowledgeQueryToolProvider implements ToolProvider {

    private static final int DEFAULT_LIMIT = 8;
    private static final int DEFAULT_NEIGHBOR_LIMIT = 20;

    private final KnowledgeGraphService service;

    /**
     * 构造工具。
     *
     * @param service 图谱服务
     */
    public KnowledgeQueryToolProvider(KnowledgeGraphService service) {
        this.service = service;
    }

    @Override
    public String toolName() {
        return "kg-query";
    }

    @Override
    public Map<String, Object> invoke(ToolInvocation invocation) {
        JsonNode args = invocation.args();
        String action = args == null ? "search" : args.path("action").asText("search");
        if ("stats".equals(action)) {
            return service.agentStats();
        }
        if ("neighbors".equals(action)) {
            List<String> keys = new ArrayList<>();
            JsonNode raw = args == null ? null : args.path("keys");
            if (raw != null && raw.isArray()) {
                raw.forEach(item -> keys.add(item.asText("")));
            }
            String q = args == null ? "" : args.path("q").asText("");
            int limit = args == null ? DEFAULT_NEIGHBOR_LIMIT : args.path("limit").asInt(DEFAULT_NEIGHBOR_LIMIT);
            return service.agentNeighbors(keys, q, limit);
        }
        String q = args == null ? "" : args.path("q").asText("");
        String type = args == null ? "" : args.path("type").asText("");
        String province = args == null ? "" : args.path("province").asText("");
        String city = args == null ? "" : args.path("city").asText("");
        int limit = args == null ? DEFAULT_LIMIT : args.path("limit").asInt(DEFAULT_LIMIT);
        return service.agentSearch(q, type, province, city, limit);
    }
}
