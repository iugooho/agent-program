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
 * @param category 实体类别：{@code attraction} / {@code restaurant} / {@code hotel}；
 *                 {@code null} 或空串表示三类混排（跨类别检索）
 * @param cursor   深分页游标（search_after），{@code null} 表示按 {@code page} 做浅分页
 */
public record SearchQuery(
        String keyword,
        String city,
        java.util.List<String> tags,
        Double minPrice,
        Double maxPrice,
        int page,
        int size,
        String mode,
        String category,
        String cursor) {

    /** 景点类别取值。 */
    public static final String CATEGORY_ATTRACTION = "attraction";

    /** 餐厅类别取值。 */
    public static final String CATEGORY_RESTAURANT = "restaurant";

    /** 酒店类别取值。 */
    public static final String CATEGORY_HOTEL = "hotel";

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
        category = category == null || category.isBlank()
                ? null
                : category.trim().toLowerCase(java.util.Locale.ROOT);
        cursor = cursor == null || cursor.isBlank() ? null : cursor.trim();
    }

    /** 兼容旧构造：不带深分页游标。 */
    public SearchQuery(
            String keyword,
            String city,
            java.util.List<String> tags,
            Double minPrice,
            Double maxPrice,
            int page,
            int size,
            String mode,
            String category) {
        this(keyword, city, tags, minPrice, maxPrice, page, size, mode, category, null);
    }

    /** 兼容旧构造：默认关键词模式、不限类别。 */
    public SearchQuery(
            String keyword,
            String city,
            java.util.List<String> tags,
            Double minPrice,
            Double maxPrice,
            int page,
            int size) {
        this(keyword, city, tags, minPrice, maxPrice, page, size, MODE_LEXICAL, null);
    }

    /** 兼容带 mode 的构造：不限类别。 */
    public SearchQuery(
            String keyword,
            String city,
            java.util.List<String> tags,
            Double minPrice,
            Double maxPrice,
            int page,
            int size,
            String mode) {
        this(keyword, city, tags, minPrice, maxPrice, page, size, mode, null);
    }

    /** 是否限定了某一类实体。 */
    public boolean hasCategory() {
        return category != null;
    }

    /** 只带关键词的最简构造。 */
    public static SearchQuery of(String keyword) {
        return new SearchQuery(keyword, null, java.util.List.of(), null, null, 1, 10);
    }

    /** 语义模式查询。 */
    public static SearchQuery semantic(String keyword) {
        return new SearchQuery(keyword, null, java.util.List.of(), null, null, 1, 10, MODE_SEMANTIC);
    }

    /** 浏览某一类实体（无关键词）。 */
    public static SearchQuery browse(String category, int page, int size) {
        return new SearchQuery(null, null, java.util.List.of(), null, null, page, size, MODE_LEXICAL, category);
    }

    /** 是否语义检索。 */
    public boolean isSemantic() {
        return MODE_SEMANTIC.equals(mode);
    }

    /** ES 的 from 偏移量。 */
    public int offset() {
        return (page - 1) * size;
    }

    /** 换一个关键词，其余条件不变（纠错后重试用）；游标绑定原查询，换词后作废。 */
    public SearchQuery withKeyword(String newKeyword) {
        return new SearchQuery(newKeyword, city, tags, minPrice, maxPrice, page, size, mode, category, null);
    }

    /** 是否携带深分页游标。 */
    public boolean hasCursor() {
        return cursor != null;
    }

    /** 带上深分页游标的新查询。 */
    public SearchQuery withCursor(String newCursor) {
        return new SearchQuery(keyword, city, tags, minPrice, maxPrice, page, size, mode, category, newCursor);
    }
}
