package com.travelagent.travelplanner.tool.application;

/**
 * 全文检索的高级能力：联想、高亮、语义、纠错。
 *
 * <p>与 {@link SearchService} 的分工：{@code SearchService} 只返回 ID 列表，
 * 供工具层做「按关键词过滤」；本接口返回带高亮片段与相关性分数的完整命中，
 * 供前端搜索框与搜索页使用。</p>
 *
 * <p>实现方需要保证：所有方法在检索后端不可用时返回空集合而不是抛异常，
 * 与 D 组「工具永不抛异常」的约束保持一致。</p>
 */
public interface SearchFacade {

    /** 检索后端是否可用（景区库不可达时返回 false，页面据此提示）。 */
    boolean available();

    /**
     * 联想提示：根据用户已输入的片段返回候选词。
     *
     * @param fragment 用户已输入的文字，可为中文、拼音或首字母
     * @param limit    最多返回条数
     * @return 候选词列表，按权重降序
     */
    java.util.List<Suggestion> suggest(String fragment, int limit);

    /**
     * 全文检索景点，返回带高亮片段的命中。
     *
     * <p>实现要点：关键词零命中时，内部先用 {@link #correct(String)} 纠错，
     * 再用纠错词重试一次，命中则把 {@code corrected/correctedFrom/correctedTo}
     * 三个字段填上，前端据此提示「已按 X 搜索」。</p>
     *
     * @param query 检索条件
     * @return 命中列表，按相关性降序
     */
    SearchResult searchAttractions(SearchQuery query);

    /**
     * 三类实体（景点 / 餐厅 / 酒店）统一检索。
     *
     * <p>类别在 {@link SearchQuery#category()} 里；为空时三类混排，
     * 搜索引擎按相关性统一排序。默认实现退回景点检索，保证旧实现仍可用。</p>
     *
     * @param query 检索条件
     * @return 命中列表
     */
    default SearchResult searchPoi(SearchQuery query) {
        return searchAttractions(query);
    }

    /**
     * 类别分面：各实体在库里的条目数，供搜索页 Tab 上显示数量。
     *
     * @param city 城市过滤，可为空
     * @return key 为类别 code，value 为数量；不支持时返回空 Map
     */
    default java.util.Map<String, Long> categoryFacets(String city) {
        return java.util.Map.of();
    }

    /**
     * 单条 POI 详情。
     *
     * <p>检索结果只带列表所需的轻量字段；用户点开某条时再单独取完整描述，
     * 避免每次搜索都把长文本搬一遍。</p>
     *
     * @param id 文档主键
     * @return 详情；条目不存在或后端不可用时返回 null
     */
    default PoiDetail poiDetail(long id) {
        return null;
    }

    /**
     * 语义检索：把关键词编码成向量后做 kNN，理解「带小孩爬山」这类意图。
     *
     * <p>默认实现退回关键词检索，保证没有向量能力的实现（MySQL 直连）仍可用。</p>
     *
     * @param query 检索条件
     * @return 命中列表；向量不可用时 {@code semantic=false}
     */
    default SearchResult semanticSearch(SearchQuery query) {
        return searchAttractions(query);
    }

    /**
     * 语义检索是否真正可用（编码器就绪 + 索引有向量）。
     *
     * <p>搜索页据此决定要不要给用户「智能搜索」开关，避免点了没反应。</p>
     *
     * @return true 表示 {@link #semanticSearch} 会走 kNN
     */
    default boolean semanticAvailable() {
        return false;
    }

    /**
     * 拼写纠正：判断用户输入是否需要纠错，并给出最可能的正确写法。
     *
     * <p>不依赖大模型：先用原词检索，命中数为 0 时走编辑距离/拼音相似度，
     * 取分数过门槛且与原词不同的最近景点名作为建议词。</p>
     *
     * @param term 用户原始输入
     * @return 纠正结果；无需纠正时 {@code corrected} 为 false
     */
    CorrectionResult correct(String term);

    /**
     * 城市下拉数据：当前库里出现过的城市及其景区数量。
     *
     * <p>搜索页的「城市」选择框用它填充候选，避免用户手输城市名对不上库里写法。
     * 按景区数量降序，数量相同按城市名拼音序，保证每次刷新顺序稳定。</p>
     *
     * @param limit 最多返回城市数量，后端上限 200
     * @return 城市列表；库不可用时返回空列表
     */
    default java.util.List<CityFacet> listCities(int limit) {
        return java.util.List.of();
    }

    /**
     * 城市分面。
     *
     * @param city  城市名
     * @param count 该城 5A 景区数量
     */
    record CityFacet(String city, long count) {
    }
}
