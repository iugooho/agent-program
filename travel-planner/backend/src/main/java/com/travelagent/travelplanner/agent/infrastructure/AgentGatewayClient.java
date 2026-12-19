package com.travelagent.travelplanner.agent.infrastructure;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.travelagent.travelplanner.agent.api.dto.AgentItineraryResponse;
import com.travelagent.travelplanner.agent.application.AgentErrorCodes;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * 调 agent-service（8100）的唯一出口：起 run、续跑、取消、查状态。
 *
 * <p>把 Python 的 HTTP 语义翻译成 Java 的业务码，别让它漏到上层：</p>
 * <ul>
 *   <li>连接失败 / 超时 / 401 → 2206 服务不可达（401 通常是两边 token 不一致，同样是配置问题）</li>
 *   <li>409 → 2205 同一行程已有 run 在跑</li>
 *   <li>404 → 1002 资源不存在（run_id 或 trip 不存在）</li>
 *   <li>其他 4xx → 2201 输出非法，5xx → 2206</li>
 * </ul>
 */
@Component
public class AgentGatewayClient {

    private static final Logger log = LoggerFactory.getLogger(AgentGatewayClient.class);

    private final RestClient restClient;

    /**
     * 构造客户端。
     *
     * @param agentServiceRestClient 指向 agent-service 的 RestClient
     */
    public AgentGatewayClient(RestClient agentServiceRestClient) {
        this.restClient = agentServiceRestClient;
    }

    /**
     * 启动一次规划 run。
     *
     * @param tripId 行程 ID
     * @param threadId 会话 ID，作为 LangGraph 的 thread_id
     * @param query 用户自然语言需求
     * @param userId 用户 ID，内部链路只用于日志与轨迹归属，可为空
     * @return run 快照（runId + 状态）
     */
    public AgentRunSnapshot startRun(String tripId, String threadId, String query, String userId) {
        Map<String, Object> body = Map.of(
                "trip_id", tripId,
                "thread_id", threadId,
                "query", query,
                "user_id", userId == null ? "" : userId);
        AgentRunSnapshot snapshot = postForRun("/internal/runs", body);
        log.info("启动 run trip={} run={} status={}", tripId, snapshot.runId(), snapshot.status());
        return snapshot;
    }

    /**
     * 启动一次规划 run，并带上客户端 IP。
     *
     * <p>Python 侧在用户没说出发地时，会用这个 IP 调高德 IP 定位，粗判所在城市。
     * IP 为空表示不知道，由 Python 用服务出口 IP 自行判断——那种情况直接走四参版本，
     * 请求体里不带这个字段，省得给下游一个空值去猜。</p>
     *
     * @param tripId 行程 ID
     * @param threadId 会话 ID，作为 LangGraph 的 thread_id
     * @param query 用户自然语言需求
     * @param userId 用户 ID，内部链路只用于日志与轨迹归属，可为空
     * @param clientIp 客户端公网 IP，未知时为空串
     * @return run 快照（runId + 状态）
     */
    public AgentRunSnapshot startRun(String tripId, String threadId, String query, String userId, String clientIp) {
        if (clientIp == null || clientIp.isBlank()) {
            return startRun(tripId, threadId, query, userId);
        }
        Map<String, Object> body = Map.of(
                "trip_id", tripId,
                "thread_id", threadId,
                "query", query,
                "user_id", userId == null ? "" : userId,
                "client_ip", clientIp);
        AgentRunSnapshot snapshot = postForRun("/internal/runs", body);
        log.info("启动 run trip={} run={} status={}", tripId, snapshot.runId(), snapshot.status());
        return snapshot;
    }

    /**
     * 把用户补充的答案回灌给一个停在追问上的 run。
     *
     * @param runId run 标识
     * @param answers 字段名与值的列表
     * @return run 快照
     */
    public AgentRunSnapshot resumeRun(String runId, List<Map<String, String>> answers) {
        AgentRunSnapshot snapshot = postForRun(
                "/internal/runs/" + runId + "/resume",
                Map.of("answers", answers));
        log.info("续跑 run run={} status={}", runId, snapshot.status());
        return snapshot;
    }

    /**
     * 取消一个 run。
     *
     * @param runId run 标识
     * @return run 快照
     */
    public AgentRunSnapshot cancelRun(String runId) {
        AgentRunSnapshot snapshot = postForRun("/internal/runs/" + runId + "/cancel", Map.of());
        log.info("取消 run run={} status={}", runId, snapshot.status());
        return snapshot;
    }

    /**
     * 查询 run 状态。
     *
     * @param runId run 标识
     * @return run 快照
     */
    public AgentRunSnapshot getRun(String runId) {
        try {
            RunPayload payload = restClient.get()
                    .uri("/internal/runs/{runId}", runId)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(RunPayload.class);
            if (payload == null) {
                throw new BusinessException(ErrorCode.AGENT_SERVICE_UNREACHABLE, "智能体服务返回空响应");
            }
            return payload.toSnapshot(runId);
        } catch (RestClientResponseException | ResourceAccessException exception) {
            throw translate(exception);
        }
    }

    /**
     * 拉取 run 的完整成稿。
     *
     * <p>状态接口只有 runId/status，前端要展示每天的安排必须另取这一份。
     * run 还没跑完时 itinerary 为 null，上层按 status 决定展示"生成中"还是"没有稿"。</p>
     *
     * @param runId run 标识
     * @return 成稿载荷
     */
    public ItineraryPayload getItinerary(String runId) {
        try {
            ItineraryPayload payload = restClient.get()
                    .uri("/internal/runs/{runId}/itinerary", runId)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(ItineraryPayload.class);
            if (payload == null) {
                throw new BusinessException(ErrorCode.AGENT_SERVICE_UNREACHABLE, "智能体服务返回空响应");
            }
            return payload;
        } catch (RestClientResponseException response) {
            // run 还在澄清/编排中时 agent 用 404 + code=no_itinerary 表示"这份 run 还没有成稿"，
            // 这不是接口错误：上层拿到 itinerary=null 就只展示聊天记录，不该报"run 不存在"。
            if (response.getStatusCode().value() == HttpStatus.NOT_FOUND.value()
                    && response.getResponseBodyAsString().contains("no_itinerary")) {
                return new ItineraryPayload(runId, "no_itinerary", null, "", null);
            }
            throw translate(response);
        } catch (ResourceAccessException exception) {
            throw translate(exception);
        }
    }

    /**
     * 拉取这次 run 用到的知识库节点。
     *
     * <p>命中只在事件流里活一次，重开历史会话就取不到了；agent 把 tool_calls 连同
     * 命中一起落在 run 台账里，这里按 runId 原样取回，前端右栏据此恢复。
     * run 不存在或老 run 没有记录时返回空结构，历史会话照样能看聊天与成稿。</p>
     *
     * @param runId run 标识
     * @return {runId, calls, available, hits}
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> getKnowledge(String runId) {
        try {
            Map<String, Object> payload = restClient.get()
                    .uri("/internal/runs/{runId}/knowledge", runId)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(Map.class);
            return payload == null ? Map.of("runId", runId, "calls", 0, "hits", java.util.List.of()) : payload;
        } catch (RestClientResponseException response) {
            if (response.getStatusCode().value() == HttpStatus.NOT_FOUND.value()) {
                return Map.of("runId", runId, "calls", 0, "hits", java.util.List.of());
            }
            throw translate(response);
        } catch (ResourceAccessException exception) {
            throw translate(exception);
        }
    }

    /**
     * 用户手动改稿后重排：增删景点、调整顺序、换酒店都走这里。
     *
     * <p>时间与费用必须由 agent 重算——只改一项，后面每项的到达时间、点间通行、
     * 合计金额都会跟着变，这份规则只该有 Python 一份实现，前端不要自己算。</p>
     *
     * @param runId run 标识
     * @param days 改完之后的每日安排（原样提交，agent 负责重排）
     * @param hotel 换酒店时传 {name, price}，不换为空
     * @return 重排后的成稿载荷
     */
    public ItineraryPayload reworkItinerary(String runId, List<Map<String, Object>> days,
                                            Map<String, Object> hotel) {
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("days", days == null ? List.of() : days);
        body.put("hotel", hotel == null ? Map.of() : hotel);
        try {
            ItineraryPayload payload = restClient.put()
                    .uri("/internal/runs/{runId}/itinerary", runId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(ItineraryPayload.class);
            if (payload == null) {
                throw new BusinessException(ErrorCode.AGENT_SERVICE_UNREACHABLE, "智能体服务返回空响应");
            }
            log.info("重排行程 run={} days={}", runId, body.get("days") instanceof List<?> list ? list.size() : 0);
            return payload;
        } catch (RestClientResponseException | ResourceAccessException exception) {
            throw translate(exception);
        }
    }

    /**
     * 取运行统计（总量、完成率、最近几天曲线、热门需求）。
     *
     * <p>结构由 agent-service 定义，这里不建 DTO：加一个指标不该让 Java 跟着发一次版。</p>
     *
     * @return 统计 JSON
     */
    public JsonNode getStats() {
        try {
            JsonNode node = restClient.get()
                    .uri("/internal/stats")
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(JsonNode.class);
            if (node == null) {
                throw new BusinessException(ErrorCode.AGENT_SERVICE_UNREACHABLE, "智能体服务返回空响应");
            }
            return node;
        } catch (RestClientResponseException | ResourceAccessException exception) {
            throw translate(exception);
        }
    }

    /**
     * 统一按 POST 起 run / 续跑 / 取消，这三者响应形状一致。
     *
     * @param uri 目标路径
     * @param body 请求体
     * @return run 快照
     */
    private AgentRunSnapshot postForRun(String uri, Object body) {
        try {
            RunPayload payload = restClient.post()
                    .uri(uri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(RunPayload.class);
            if (payload == null || payload.runId() == null) {
                throw new BusinessException(ErrorCode.AGENT_SERVICE_UNREACHABLE, "智能体服务返回空响应");
            }
            return payload.toSnapshot(payload.runId());
        } catch (RestClientResponseException | ResourceAccessException exception) {
            throw translate(exception);
        }
    }

    /**
     * 把 HTTP 层的失败翻译成业务码，原始报文只进日志。
     *
     * @param exception HTTP 异常
     * @return 可抛出的业务异常
     */
    private BusinessException translate(Exception exception) {
        if (exception instanceof ResourceAccessException access) {
            log.warn("智能体服务不可达: {}", access.getMessage());
            return new BusinessException(ErrorCode.AGENT_SERVICE_UNREACHABLE);
        }
        RestClientResponseException response = (RestClientResponseException) exception;
        int status = response.getStatusCode().value();
        log.warn("智能体服务返回 status={} body={}", status, response.getResponseBodyAsString());
        if (status == HttpStatus.CONFLICT.value()) {
            return new BusinessException(ErrorCode.AGENT_TRIP_CONFLICT);
        }
        if (status == HttpStatus.NOT_FOUND.value()) {
            return new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "run 不存在或已结束");
        }
        if (status == HttpStatus.UNAUTHORIZED.value()) {
            return new BusinessException(ErrorCode.AGENT_SERVICE_UNREACHABLE, "内部令牌不匹配");
        }
        if (response.getStatusCode().is5xxServerError()) {
            return new BusinessException(ErrorCode.AGENT_SERVICE_UNREACHABLE);
        }
        return new BusinessException(ErrorCode.AGENT_OUTPUT_INVALID, "智能体服务拒绝了请求");
    }

    /**
     * 成稿载荷：字段名与 agent-service 的 snake_case 保持一致。
     *
     * @param runId run 标识
     * @param status run 状态
     * @param itinerary 完整行程；未完成时为 null
     * @param error 失败原因
     * @param errorCode 失败业务码
     */
    public record ItineraryPayload(
            @JsonProperty("run_id") String runId,
            String status,
            JsonNode itinerary,
            String error,
            @JsonProperty("error_code") JsonNode errorCode) {

        /**
         * 转成对外响应。
         *
         * @param fallbackRunId 服务端未回 runId 时用于兜底的标识
         * @return 对外响应
         */
        public AgentItineraryResponse toResponse(String fallbackRunId) {
            return new AgentItineraryResponse(
                    runId == null ? fallbackRunId : runId,
                    status == null ? "unknown" : status,
                    itinerary,
                    error == null ? "" : error,
                    AgentErrorCodes.toBusinessCode(errorCode));
        }
    }

    /**
     * agent-service 的响应体，字段名为 snake_case，与服务端一致。
     *
     * @param runId run 标识
     * @param tripId 行程 ID
     * @param status run 状态
     * @param error 失败原因
     * @param errorCode 失败业务码
     */
    record RunPayload(
            @JsonProperty("run_id") String runId,
            @JsonProperty("trip_id") String tripId,
            String status,
            String error,
            @JsonProperty("error_code") JsonNode errorCode) {

        /**
         * 转成对外快照。
         *
         * @param fallbackRunId 服务端未回 runId 时用于兜底的标识
         * @return run 快照
         */
        AgentRunSnapshot toSnapshot(String fallbackRunId) {
            String effectiveRunId = runId == null ? fallbackRunId : runId;
            String effectiveTripId = tripId == null ? "" : tripId;
            return new AgentRunSnapshot(
                    effectiveRunId,
                    effectiveTripId,
                    status == null ? "unknown" : status,
                    AgentErrorCodes.toBusinessCode(errorCode),
                    error == null ? "" : error);
        }
    }
}
