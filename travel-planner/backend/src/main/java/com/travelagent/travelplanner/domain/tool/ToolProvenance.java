package com.travelagent.travelplanner.domain.tool;

import java.time.Instant;

/**
 * 数据来源与有效期标注。
 *
 * <p>《需求文档》要求"所有实时事实数据标注来源和更新时间，不把模型生成内容当作实时事实"，
 * 并且"外部数据源不可用时降级处理并标注来源与有效期"。所有工具返回值都必须带上本对象，
 * 前端据此渲染来源角标、有效期提示与降级提示。</p>
 *
 * @param sourceName 数据源名称，例如"高德地图""DeepSeek""本地演示数据"
 * @param sourceUrl 数据源可点击的原始链接，可能为空
 * @param queryTime 本次查询时刻
 * @param expiresAt 该数据视为有效的截止时刻，可能为空
 * @param degraded 是否为降级数据
 * @param degradeReason 降级原因，未降级时为 {@link ToolDegradeReason#NONE}
 * @param disclaimer 必须原样展示给用户的免责提示，价格类数据必带
 */
public record ToolProvenance(
        String sourceName,
        String sourceUrl,
        Instant queryTime,
        Instant expiresAt,
        boolean degraded,
        ToolDegradeReason degradeReason,
        String disclaimer) {

    /** 价格类数据的固定免责文案。 */
    public static final String PRICE_DISCLAIMER = "价格与库存实时变动，请以实际预订页面为准";

    /**
     * 构造一条正常来源标注。
     *
     * @param sourceName 数据源名称
     * @param queryTime 查询时刻
     * @param expiresAt 有效截止时刻
     * @return 未降级的来源标注
     */
    public static ToolProvenance fresh(String sourceName, Instant queryTime, Instant expiresAt) {
        return new ToolProvenance(
                sourceName, null, queryTime, expiresAt, false, ToolDegradeReason.NONE, null);
    }

    /**
     * 构造一条带价格免责文案的正常来源标注。
     *
     * @param sourceName 数据源名称
     * @param queryTime 查询时刻
     * @param expiresAt 有效截止时刻
     * @param sourceUrl 原始链接
     * @return 未降级的来源标注
     */
    public static ToolProvenance priced(
            String sourceName, String sourceUrl, Instant queryTime, Instant expiresAt) {
        return new ToolProvenance(
                sourceName, sourceUrl, queryTime, expiresAt,
                false, ToolDegradeReason.NONE, PRICE_DISCLAIMER);
    }

    /**
     * 构造一条降级来源标注。
     *
     * @param sourceName 数据源名称
     * @param reason 降级原因
     * @param queryTime 查询时刻
     * @return 已降级的来源标注
     */
    public static ToolProvenance degraded(
            String sourceName, ToolDegradeReason reason, Instant queryTime) {
        return new ToolProvenance(
                sourceName, null, queryTime, null, true, reason, reason.description());
    }
}
