package com.travelagent.travelplanner.agent.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.travelagent.travelplanner.agent.infrastructure.AgentGatewayClient;

import org.springframework.stereotype.Service;

/**
 * 运行统计的读服务。
 *
 * <p>统计口径全在 agent 侧算（那张 runs 表在 Python 那边），Java 只做转发，
 * 避免两套聚合逻辑算出两个数字，运营看到对不上又开始猜哪个准。</p>
 */
@Service
public class AdminStatsService {

    private final AgentGatewayClient gatewayClient;

    /**
     * 构造服务。
     *
     * @param gatewayClient 智能体服务客户端
     */
    public AdminStatsService(AgentGatewayClient gatewayClient) {
        this.gatewayClient = gatewayClient;
    }

    /**
     * 取统计快照。
     *
     * @return 统计 JSON（结构由 agent-service 定义）
     */
    public JsonNode stats() {
        return gatewayClient.getStats();
    }
}
