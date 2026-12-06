package com.travelagent.travelplanner.knowledge.api;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.knowledge.application.KnowledgeGraphService;

import io.swagger.v3.oas.annotations.Hidden;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 智能体上报命中：跑完一次规划，把它用到的节点与边写进 {@code kg_run_hit}。
 *
 * <p>为什么由 Python 主动推、而不是 Java 去解析行程：只有 agent 自己知道
 * 哪些点是"真的用了知识"（候选池里的、被约束砍掉的、被替补进来的），
 * Java 从成稿反推只能看到最后留下的几个点，回放出来会缺一大半。</p>
 *
 * <p>路径在 {@code /internal/**} 下，与其它内部接口同样不走登录鉴权。</p>
 */
@RestController
@RequestMapping("/internal/v1/knowledge")
@Hidden
public class KnowledgeInternalController {

    private final KnowledgeGraphService service;

    /**
     * 构造控制器。
     *
     * @param service 图谱服务
     */
    public KnowledgeInternalController(KnowledgeGraphService service) {
        this.service = service;
    }

    /**
     * 上报一次 run 的命中。
     *
     * @param report 命中内容
     * @return {runId, nodes, edges, missing}
     */
    @PostMapping("/hits")
    public ApiResponse<java.util.Map<String, Object>> record(@Valid @RequestBody KgHitReport report) {
        if (report.runId() == null || report.runId().isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "缺少 runId");
        }
        return ApiResponse.ok(service.recordHits(report));
    }
}
