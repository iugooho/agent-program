package com.travelagent.travelplanner.tool.application;

/**
 * 检索实体类型：景点 / 餐厅 / 酒店。
 *
 * <p>三类的检索能力完全一致（联想、高亮、纠错、语义），差别只有两处：
 * 索引名不同、数据源里 {@code type} 列的取值不同。因此用同一个枚举把
 * 「接口参数 → 索引后缀 → 知识图谱类型」三者的映射收在一处，
 * 避免各层各写一份字符串常量后对不上。</p>
 *
 * <ul>
 *   <li>{@code code}：API 参数取值，前端用它</li>
 *   <li>{@code label}：展示名，用于默认数据来源文案</li>
 *   <li>{@code kgType}：知识图谱 {@code kg_node.type} 的取值</li>
 *   <li>{@code indexSuffix}：ES 索引后缀，与前缀拼成完整索引名</li>
 * </ul>
 */
public enum SearchEntityType {

    /** 景点。 */
    ATTRACTION("attraction", "景点", "景点", "attractions_n5a"),

    /** 餐厅。 */
    RESTAURANT("restaurant", "餐厅", "餐饮", "restaurants"),

    /** 酒店 / 住宿。 */
    HOTEL("hotel", "酒店", "住宿", "hotels");

    private final String code;
    private final String label;
    private final String kgType;
    private final String indexSuffix;

    SearchEntityType(String code, String label, String kgType, String indexSuffix) {
        this.code = code;
        this.label = label;
        this.kgType = kgType;
        this.indexSuffix = indexSuffix;
    }

    /** API 参数取值。 */
    public String code() {
        return code;
    }

    /** 展示名。 */
    public String label() {
        return label;
    }

    /** 知识图谱节点类型。 */
    public String kgType() {
        return kgType;
    }

    /** ES 索引后缀。 */
    public String indexSuffix() {
        return indexSuffix;
    }

    /**
     * 宽松解析：前端传 {@code attraction / attractions / 景点 / scenic / spot} 都认。
     *
     * <p>解析失败回退景点而不是抛异常：搜索页是只读功能，
     * 一个拼错的 type 参数不该让整页 500。</p>
     *
     * @param raw 原始参数，可为空
     * @return 实体类型，永不为 null
     */
    public static SearchEntityType parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return ATTRACTION;
        }
        String value = raw.trim().toLowerCase(java.util.Locale.ROOT);
        for (SearchEntityType type : values()) {
            if (type.code.equals(value)
                    || type.name().toLowerCase(java.util.Locale.ROOT).equals(value)
                    || type.indexSuffix.equals(value)) {
                return type;
            }
        }
        return switch (value) {
            case "景点", "景区", "attractions", "spot", "spots", "scenic", "sight" -> ATTRACTION;
            case "餐厅", "餐饮", "美食", "吃饭", "restaurants", "food", "foods", "eat" -> RESTAURANT;
            case "酒店", "住宿", "民宿", "hotels", "hotel", "stay", "lodging" -> HOTEL;
            default -> ATTRACTION;
        };
    }
}
