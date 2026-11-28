package com.travelagent.travelplanner.domain.tool;

/**
 * 工具标识常量。
 *
 * <p>取值与《Java 技术方案》4.4 节工具表逐字对应，Agent 侧按字符串调用，
 * 任何改动都会破坏 C 侧编排，所以集中定义一次，禁止在实现类里再写裸字面量。</p>
 */
public final class ToolNames {

    /** 景点列表查询。 */
    public static final String SEARCH_ATTRACTIONS = "search_attractions";

    /** 景点详情查询。 */
    public static final String GET_ATTRACTION_DETAIL = "get_attraction_detail";

    /** 大交通方案查询。 */
    public static final String SEARCH_TRANSPORT = "search_transport";

    /** 住宿查询。 */
    public static final String SEARCH_HOTELS = "search_hotels";

    /** 天气查询。 */
    public static final String GET_WEATHER = "get_weather";

    /** 餐饮查询。 */
    public static final String SEARCH_RESTAURANTS = "search_restaurants";

    /** 多点位距离与耗时矩阵。 */
    public static final String GET_ROUTE_MATRIX = "get_route_matrix";

    /** 预约、证件与购票条件校验。 */
    public static final String CHECK_RESERVATION = "check_reservation";

    private ToolNames() {
    }
}
