package com.travelagent.travelplanner.domain.tool.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * 景点摘要，对应《需求文档》FR-3.1 的返回字段。
 *
 * <p>只包含数据源给出的事实字段，不含任何推荐结论或排序理由。坐标同时保留经纬度数值，
 * 供 {@code get_route_matrix} 与空间索引直接使用。</p>
 *
 * @param attractionId 景点主键
 * @param name 景点名称
 * @param city 所在城市
 * @param address 详细地址
 * @param category 分类，例如"自然风光""人文历史"
 * @param tags 标签，例如"适合亲子""夜景"
 * @param latitude 纬度，WGS84
 * @param longitude 经度，WGS84
 * @param ticketPrice 门票价格，元；免费景点为 0，未知为空
 * @param suggestedHours 建议游玩时长，小时
 * @param openInfo 开放时间描述
 */
public record AttractionSummary(
        Long attractionId,
        String name,
        String city,
        String address,
        String category,
        List<String> tags,
        BigDecimal latitude,
        BigDecimal longitude,
        BigDecimal ticketPrice,
        BigDecimal suggestedHours,
        String openInfo) {

    /**
     * 规范化构造。
     */
    public AttractionSummary {
        tags = tags == null ? List.of() : List.copyOf(tags);
    }
}
