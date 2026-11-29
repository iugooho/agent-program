package com.travelagent.travelplanner.agent.infrastructure;

/**
 * agent-service 返回的 run 快照，只保留上层需要的字段。
 *
 * <p>不直接把 Python 的完整响应透传给前端：两边字段一旦漂移，前端就被迫跟着改；
 * 这里做一层收敛，契约只暴露 {@code runId / tripId / status / errorCode / message}。</p>
 *
 * @param runId run 标识
 * @param tripId 行程 ID
 * @param status run 状态
 * @param errorCode 失败时的业务码，0 表示无错误
 * @param message 失败原因
 */
public record AgentRunSnapshot(String runId, String tripId, String status, int errorCode, String message) {
}
