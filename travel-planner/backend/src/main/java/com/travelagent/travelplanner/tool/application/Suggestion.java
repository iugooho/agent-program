package com.travelagent.travelplanner.tool.application;

/**
 * 联想候选词。
 *
 * @param text   候选文本
 * @param type   来源类型：{@code name} 名称前缀、{@code pinyin} 拼音、
 *               {@code tag} 标签、{@code city} 城市
 * @param weight 权重，越大越靠前
 * @param city   所属城市，可为空
 */
public record Suggestion(String text, String type, int weight, String city) {
}
