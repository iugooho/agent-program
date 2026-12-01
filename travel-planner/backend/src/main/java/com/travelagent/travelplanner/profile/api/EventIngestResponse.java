package com.travelagent.travelplanner.profile.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;

/**
 * 事件上报结果。
 *
 * @param accepted 接收条数
 * @param receivedAt 接收时间
 */
@Schema(description = "事件上报结果")
public record EventIngestResponse(int accepted, LocalDateTime receivedAt) {
}
