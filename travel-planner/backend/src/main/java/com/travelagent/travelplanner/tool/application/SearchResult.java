package com.travelagent.travelplanner.tool.application;

/**
 * 检索结果集。
 *
 * @param total 命中总数
 * @param page  当前页
 * @param size  每页条数
 * @param hits  命中列表
 */
public record SearchResult(long total, int page, int size, java.util.List<SearchHit> hits) {

    public static SearchResult empty(int page, int size) {
        return new SearchResult(0L, page, size, java.util.List.of());
    }
}
