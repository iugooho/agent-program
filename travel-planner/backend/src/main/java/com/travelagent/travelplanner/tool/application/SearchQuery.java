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
 * @param mode     检索模式：{@code lexical}（默认，关键词）/ {@code semantic}（语义向量）
 */
public record SearchQuery(
        String keyword,
        String city,
        java.util.List<String> tags,
        Double minPrice,
        Double maxPrice,
        int page,
        int size,
        String mode) {

    /** 单页上限，防止前端传大数把 ES 拖垮。 */
    public static final int MAX_SIZE = 50;

    /** 关键词检索模式。 */
    public static final String MODE_LEXICAL = "lexical";

    /** 语义检索模式。 */
    public static final String MODE_SEMANTIC = "semantic";

    public SearchQuery {
        page = Math.max(page, 1);
        size = Math.min(Math.max(size, 1), MAX_SIZE);
        tags = tags == null ? java.util.List.of() : java.util.List.copyOf(tags);
        mode = mode == null || mode.isBlank() ? MODE_LEXICAL : mode.trim().toLowerCase(java.util.Locale.ROOT);
    }

    /** 兼容旧构造：默认关键词模式。 */
    public SearchQuery(
            String keyword,
            String city,
            java.util.List<String> tags,
            Double minPrice,
            Double maxPrice,
            int page,
            int size) {
        this(keyword, city, tags, minPrice, maxPrice, page, size, MODE_LEXICAL);
    }

    /** 只带关键词的最简构造。 */
    public static SearchQuery of(String keyword) {
        return new SearchQuery(keyword, null, java.util.List.of(), null, null, 1, 10);
    }

    /** 语义模式查询。 */
    public static SearchQuery semantic(String keyword) {
        return new SearchQuery(keyword, null, java.util.List.of(), null, null, 1, 10, MODE_SEMANTIC);
    }

    /** 是否语义检索。 */
    public boolean isSemantic() {
        return MODE_SEMANTIC.equals(mode);
    }

    /** ES 的 from 偏移量。 */
    public int offset() {
        return (page - 1) * size;
    }

    /** 换一个关键词，其余条件不变（纠错后重试用）。 */
    public SearchQuery withKeyword(String newKeyword) {
        return new SearchQuery(newKeyword, city, tags, minPrice, maxPrice, page, size, mode);
    }
}
