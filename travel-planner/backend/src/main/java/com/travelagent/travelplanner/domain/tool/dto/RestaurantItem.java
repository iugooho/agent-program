package com.travelagent.travelplanner.domain.tool.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * 餐饮条目，对应《需求文档》FR-3.8 的返回字段。
 *
 * @param restaurantId 餐厅主键
 * @param name 餐厅或小吃街名称
 * @param city 所在城市
 * @param category 类型，RESTAURANT / SNACK_STREET
 * @param signatureDishes 招牌菜
 * @param address 详细地址
 * @param latitude 纬度，WGS84
 * @param longitude 经度，WGS84
 * @param pricePerPerson 人均消费，元
 * @param score 评分
 * @param dietaryTags 忌口相关标签，例如"清真""素食""可选不辣"
 */
public record RestaurantItem(
        Long restaurantId,
        String name,
        String city,
        String category,
        List<String> signatureDishes,
        String address,
        BigDecimal latitude,
        BigDecimal longitude,
        BigDecimal pricePerPerson,
        BigDecimal score,
        List<String> dietaryTags) {

    /**
     * 规范化构造。
     */
    public RestaurantItem {
        signatureDishes = signatureDishes == null ? List.of() : List.copyOf(signatureDishes);
        dietaryTags = dietaryTags == null ? List.of() : List.copyOf(dietaryTags);
    }
}
