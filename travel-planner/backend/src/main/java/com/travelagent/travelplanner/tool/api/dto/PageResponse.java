package com.travelagent.travelplanner.tool.api.dto;

import java.util.List;

/**
 * 分页响应外壳，替换掉原先直接吐 {@code Map<String, Object>} 的做法。
 *
 * <p>用 Map 时 OpenAPI 只能生成 {@code Record<string, unknown>}，
 * 前端拿不到字段提示、拼错了也要等到运行时才炸。这里把外壳定死，
 * 泛型参数由 springdoc 展开成具体类型。</p>
 *
 * @param items 当前页数据
 * @param total 总条数
 * @param page  当前页码，从 1 开始
 * @param size  每页条数
 * @param <T>   元素类型
 */
public record PageResponse<T>(List<T> items, long total, int page, int size) {
}
