package com.travelagent.travelplanner.tool.application;

/**
 * 单个 POI 的详情，供搜索页点开卡片后展示。
 *
 * <p>与 {@link SearchHit} 的区别：{@code SearchHit} 是列表用的轻量视图（只带标题、城市、
 * 摘要、高亮），本记录带完整描述、地址、标签、经纬度和价格单位，只在用户真的点进某一条时
 * 才查一次。</p>
 *
 * @param id         文档主键
 * @param name       名称
 * @param category   类别：attraction / restaurant / hotel
 * @param city       城市
 * @param district   区县
 * @param province   省份
 * @param address    地址
 * @param summary    摘要（一两句话）
 * @param detail     完整介绍，可能较长；为空时前端退回 summary
 * @param rating     评分（0~5），未知为 null
 * @param price      参考价格，未知为 null
 * @param priceUnit  价格单位：起 / 晚 / 人
 * @param tags       标签
 * @param imageUrl   缩略图地址，未知为 null
 * @param latitude   纬度，未知为 null
 * @param longitude  经度，未知为 null
 * @param sourceName 数据来源
 */
public record PoiDetail(
        long id,
        String name,
        String category,
        String city,
        String district,
        String province,
        String address,
        String summary,
        String detail,
        Double rating,
        Double price,
        String priceUnit,
        java.util.List<String> tags,
        String imageUrl,
        Double latitude,
        Double longitude,
        String sourceName) {
}
