package com.travelagent.travelplanner.domain.tool.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * 住宿条目，对应《需求文档》FR-3.6 的返回字段。
 *
 * <p>{@code recommendReason} 只透传数据源给出的原字段，工具层不自造推荐文案。</p>
 *
 * @param hotelId 酒店主键
 * @param name 酒店名称
 * @param city 所在城市
 * @param location 位置描述文字
 * @param pricePerNight 每晚价格，元
 * @param score 评分，保留两位小数
 * @param facilities 设施标签
 * @param latitude 纬度，WGS84
 * @param longitude 经度，WGS84
 * @param recommendReason 数据源给出的推荐说明，可能为空
 * @param bookingUrl 预订链接，可能为空
 */
public record HotelItem(
        Long hotelId,
        String name,
        String city,
        String location,
        BigDecimal pricePerNight,
        BigDecimal score,
        List<String> facilities,
        BigDecimal latitude,
        BigDecimal longitude,
        String recommendReason,
        String bookingUrl) {

    /**
     * 规范化构造。
     */
    public HotelItem {
        facilities = facilities == null ? List.of() : List.copyOf(facilities);
    }
}
