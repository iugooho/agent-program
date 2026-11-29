package com.travelagent.travelplanner.tool.infrastructure.persistence;

import java.math.BigDecimal;

/**
 * 景点表行对象。
 *
 * <p>与 {@code attractions} 表一一对应。坐标同时保留经纬度数值与 MySQL 的 POINT 列，
 * 前者给业务计算用，后者给空间索引与 {@code ST_Distance_Sphere} 用。</p>
 *
 * @param id 主键
 * @param name 名称
 * @param city 城市
 * @param address 地址
 * @param category 分类
 * @param tags 标签 JSON 原文
 * @param openInfo 开放时间描述
 * @param playDuration 建议游玩时长描述
 * @param ticket 门票价格
 * @param latitude 纬度
 * @param longitude 经度
 * @param reservationRequired 是否需要预约
 * @param reservationNote 预约说明
 * @param closedNotice 临时闭园提示
 * @param sourceId 数据源侧标识
 * @param sourceName 数据源名称
 */
public record AttractionRow(
        Long id,
        String name,
        String city,
        String address,
        String category,
        String tags,
        String openInfo,
        String playDuration,
        BigDecimal ticket,
        BigDecimal latitude,
        BigDecimal longitude,
        Boolean reservationRequired,
        String reservationNote,
        String closedNotice,
        String sourceId,
        String sourceName) {
}
