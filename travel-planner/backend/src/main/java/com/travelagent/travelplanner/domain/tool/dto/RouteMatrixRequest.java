package com.travelagent.travelplanner.domain.tool.dto;

import java.util.List;

/**
 * 多点位矩阵查询入参，对应工具 {@code get_route_matrix}。
 *
 * <p>《需求文档》FR-3.4 要求给出任意两点之间的距离与通行时间。参数里的
 * {@code origins} 与 {@code destinations} 可以相同也可以不同，重复点位在工具实现里会去重。</p>
 *
 * @param origins 起点集合，不能为空
 * @param destinations 终点集合，不能为空
 * @param mode 通行方式，取值 DRIVING / TRANSIT / WALKING；默认 DRIVING
 */
public record RouteMatrixRequest(
        List<GeoPoint> origins,
        List<GeoPoint> destinations,
        String mode) {

    /** 通行方式：驾车。 */
    public static final String MODE_DRIVING = "DRIVING";

    /** 通行方式：公共交通。 */
    public static final String MODE_TRANSIT = "TRANSIT";

    /** 通行方式：步行。 */
    public static final String MODE_WALKING = "WALKING";

    /**
     * 规范化构造。
     */
    public RouteMatrixRequest {
        origins = origins == null ? List.of() : List.copyOf(origins);
        destinations = destinations == null ? List.of() : List.copyOf(destinations);
        mode = mode == null || mode.isBlank() ? MODE_DRIVING : mode.trim().toUpperCase();
    }
}
