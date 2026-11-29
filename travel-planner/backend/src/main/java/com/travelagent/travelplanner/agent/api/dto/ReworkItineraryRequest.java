package com.travelagent.travelplanner.agent.api.dto;

import java.util.List;
import java.util.Map;

import jakarta.validation.constraints.NotEmpty;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 手动改稿的重排请求。
 *
 * <p>只提交"改成了什么样"，不提交时间与金额：改一项之后，后面每项的到达时刻、
 * 点间通行、合计都要连锁变化，这份规则由 agent 侧统一重算，前端不重复实现。</p>
 *
 * @param days 每日安排：{day, date, theme, items:[{name, kind, cost, duration_min, lat, lng, address, open_time}]}
 * @param hotel 换酒店时传 {name, price}，不换传空
 */
@Schema(description = "手动改稿后重排行程")
public record ReworkItineraryRequest(
        @Schema(description = "改完之后的每日安排", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotEmpty(message = "days 不能为空")
        List<Map<String, Object>> days,
        @Schema(description = "换酒店时的目标酒店，未更换为空")
        Map<String, Object> hotel) {
}
