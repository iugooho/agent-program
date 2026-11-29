package com.travelagent.travelplanner.tool.api.dto;

import java.time.Instant;

/**
 * 数据溯源证据响应：一条记录对应"这条信息是从哪儿、什么时候取的"。
 *
 * <p>需求文档要求"所有实时事实数据标注来源和更新时间，不把模型生成内容当作实时事实"，
 * 前端就靠这个对象渲染来源徽标和有效期提示。字段来自 {@code source_evidences} 表。</p>
 *
 * @param id          证据主键
 * @param refType     关联对象类型：tool_call / attraction / hotel / travel_plan 等
 * @param refId       关联对象主键
 * @param toolCallId  产生这条证据的工具调用主键，可为空（非工具产生的证据）
 * @param sourceName  数据来源名称，例如"某地图开放平台"
 * @param sourceUrl   数据来源地址，可为空
 * @param queryTime   取数时间（UTC）
 * @param expiresAt   过期时间（UTC），过期后前端应提示需要刷新
 * @param degraded    是否降级数据
 * @param disclaimer  免责声明，例如"价格以实际预订页面为准"
 */
public record EvidenceItemResponse(
        long id,
        String refType,
        long refId,
        Long toolCallId,
        String sourceName,
        String sourceUrl,
        Instant queryTime,
        Instant expiresAt,
        boolean degraded,
        String disclaimer) {
}
