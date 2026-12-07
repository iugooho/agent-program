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
     * @param query 检索条件
     * @return 命中列表，按相关性降序
     */
    SearchResult searchAttractions(SearchQuery query);

    /**
     * 拼写纠正：判断用户输入是否需要纠正，并给出最可能的正确写法。
     *
     * <p>不依赖大模型：先用原词检索，命中数为 0 时再取前两字做 LIKE 前缀匹配，
     * 命中的最近一条景区名即作为建议词。</p>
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
