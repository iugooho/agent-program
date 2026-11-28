package com.travelagent.travelplanner.domain.tool.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * 景点列表查询入参，对应工具 {@code search_attractions}。
 *
 * <p>字段口径来自《需求文档》FR-3.1：按城市、主题、季节筛选景点，返回坐标与标签。
 * 风格与季节都允许为空，为空表示不限。</p>
 *
 * @param city 城市名，必填
 * @param date 出行日期，用于判断是否受季节或闭园影响，可为空
 * @param styles 风格或主题标签，例如"自然风光""人文历史""亲子"，空表示不限
 * @param maxDurationHours 单景点最长可接受游玩时长（小时），为空表示不限
 * @param limit 返回条数上限
 */
public record AttractionSearchRequest(
        String city,
        LocalDate date,
        List<String> styles,
        Integer maxDurationHours,
        Integer limit) {

    /**
     * 规范化入参，补齐默认值并去掉空白标签。
     */
    public AttractionSearchRequest {
        city = city == null ? "" : city.trim();
        styles = styles == null ? List.of() : styles.stream()
                .filter(style -> style != null && !style.isBlank())
                .map(String::trim)
                .toList();
        limit = limit == null || limit <= 0 ? 20 : Math.min(limit, 50);
    }
}
