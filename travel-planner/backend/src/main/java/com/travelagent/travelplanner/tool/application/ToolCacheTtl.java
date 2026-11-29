package com.travelagent.travelplanner.tool.application;

import java.time.Duration;

/**
 * 各类工具结果的缓存时长。
 *
 * <p>取值依据数据变化速度：景点与酒店的基础信息（名称、坐标、标签）变化很慢，天气与价格变化快。
 * 需求文档要求"提示信息有效期"，所以每个工具都必须有明确 TTL，不允许无限期缓存。</p>
 */
public final class ToolCacheTtl {

    /** 景点列表与详情，1 小时。 */
    public static final Duration ATTRACTION = Duration.ofHours(1);

    /** 酒店列表，30 分钟。 */
    public static final Duration HOTEL = Duration.ofMinutes(30);

    /** 餐饮列表，2 小时。 */
    public static final Duration RESTAURANT = Duration.ofHours(2);

    /** 天气，15 分钟。 */
    public static final Duration WEATHER = Duration.ofMinutes(15);

    /** 交通班次，10 分钟。 */
    public static final Duration TRANSPORT = Duration.ofMinutes(10);

    /** 点位矩阵，12 小时。 */
    public static final Duration ROUTE_MATRIX = Duration.ofHours(12);

    /** 预约校验，6 小时。 */
    public static final Duration RESERVATION = Duration.ofHours(6);

    private ToolCacheTtl() {
    }
}
