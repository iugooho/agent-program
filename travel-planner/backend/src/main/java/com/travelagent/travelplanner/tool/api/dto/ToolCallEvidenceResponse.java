package com.travelagent.travelplanner.tool.api.dto;

import java.util.List;

/**
 * 单次工具调用的证据响应。
 *
 * @param toolCallId 工具调用主键
 * @param items      证据列表
 * @param total      证据条数
 */
public record ToolCallEvidenceResponse(long toolCallId, List<EvidenceItemResponse> items, int total) {
}
