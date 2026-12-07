package com.travelagent.travelplanner.tool.api.dto;

import java.time.Instant;

/**
 * 工具调用记录响应：一次工具调用的参数、状态与耗时。
 *
 * <p>对应需求文档 FR-3.9"记录参数、返回结果、调用状态"。
 * 参数与结果可能是任意结构，用 Map 承载；这里只把元信息固定成字段，
 * 免得前端对着 {@code Map<String, Object>} 猜键名。</p>
 *
 * @param id           调用主键
 * @param toolName     工具名，与 {@code TravelTool#name()} 一致
 * @param userId       调用者主键
 * @param conversationId 所属会话主键，可为空
 * @param messageId    所属消息主键，可为空
 * @param requestParam 调用入参
 * @param status       调用状态：SUCCESS / FAILED / TIMEOUT
 * @param costMs       耗时毫秒
 * @param degraded     是否降级返回
 * @param degradeReason 降级原因，未降级为空
 * @param errorMessage 告警或错误摘要，可为空
 * @param requestId    本次调用所属请求的 requestId，与日志行里的同名字段对应，可为空
 * @param createTime   调用时间（UTC）
 */
public record ToolCallItemResponse(
        long id,
        String toolName,
        long userId,
        Long conversationId,
        Long messageId,
        Object requestParam,
        String status,
        int costMs,
        boolean degraded,
        String degradeReason,
        String errorMessage,
        String requestId,
        Instant createTime) {
}
