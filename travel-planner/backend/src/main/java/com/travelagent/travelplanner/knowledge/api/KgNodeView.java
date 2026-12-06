package com.travelagent.travelplanner.knowledge.api;

import java.util.List;

/**
 * 图谱节点（画布上的一个点）。
 *
 * @param nodeKey 业务键，稳定不变
 * @param name 显示名
 * @param type 类型：景点 / 餐饮 / 住宿 / 交通方式 / 季节时段 …
 * @param province 省级行政区，全国 5A 数据按它归属
 * @param city 城市
 * @param district 片区
 * @param lat 纬度
 * @param lng 经度
 * @param degree 连边数
 * @param description 描述
 * @param aliases 别名
 * @param source 数据来源：graphrag / manual
 */
public record KgNodeView(
        String nodeKey,
        String name,
        String type,
        String province,
        String city,
        String district,
        Double lat,
        Double lng,
        Integer degree,
        String description,
        List<String> aliases,
        String source) {
}
