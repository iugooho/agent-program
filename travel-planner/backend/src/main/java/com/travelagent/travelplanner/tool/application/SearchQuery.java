package com.travelagent.travelplanner.tool.application;

/**
 * 检索条件。
 *
 * @param keyword  用户输入的关键词，可为空（空则只按过滤条件查）
 * @param city     城市过滤，可为空
 * @param tags     标签过滤，多个标签取交集，可为空
 * @param minPrice 最低价，可为空
 * @param maxPrice 最高价，可为空
 * @param page     页码，从 1 开始
 * @param size     每页条数
 */
public record SearchQuery(
        String keyword,
        String city,
        java.util.List<String> tags,
        Double minPrice,
        Double maxPrice,
        int page,
        int size) {

    /** 单页上限，防止前端传大数把 ES 拖垮。 */
    public static final int MAX_SIZE = 50;

    public SearchQuery {
        page = Math.max(page, 1);
        size = Math.min(Math.max(size, 1), MAX_SIZE);
        tags = tags == null ? java.util.List.of() : java.util.List.copyOf(tags);
    }

    /** 只带关键词的最简构造。 */
    public static SearchQuery of(String keyword) {
        return new SearchQuery(keyword, null, java.util.List.of(), null, null, 1, 10);
    }

    /** ES 的 from 偏移量。 */
    public int offset() {
        return (page - 1) * size;
    }
}
