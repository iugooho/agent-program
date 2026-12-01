package com.travelagent.travelplanner.scheduler.api;

import com.travelagent.travelplanner.scheduler.domain.ManualRunResult;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 手动执行定时任务的结果。
 *
 * @param key 任务标识
 * @param success 是否执行成功
 * @param tookMillis 执行耗时（毫秒）
 * @param message 给人看的说明
 */
@Schema(description = "手动执行定时任务的结果")
public record ManualRunResponse(
        @Schema(description = "任务标识") String key,
        @Schema(description = "是否执行成功") boolean success,
        @Schema(description = "执行耗时（毫秒）", example = "128") long tookMillis,
        @Schema(description = "说明") String message) {

    /**
     * 由领域对象转换。
     *
     * @param result 执行结果
     * @return 接口响应体
     */
    public static ManualRunResponse from(ManualRunResult result) {
        return new ManualRunResponse(
                result.key(),
                result.success(),
                result.tookMillis(),
                "已执行一次，耗时 " + result.tookMillis() + " ms");
    }
}
