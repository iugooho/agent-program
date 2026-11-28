package com.travelagent.travelplanner.domain.tool.dto;

import java.util.List;

/**
 * 点位矩阵结果，对应《需求文档》FR-3.4。
 *
 * @param mode 实际使用的通行方式
 * @param entries 起终点配对的耗时与距离，按起点、终点入参顺序排列
 */
public record RouteMatrix(
        String mode,
        List<MatrixEntry> entries) {

    /**
     * 规范化构造。
     */
    public RouteMatrix {
        entries = entries == null ? List.of() : List.copyOf(entries);
    }

    /**
     * 一行矩阵数据。
     *
     * @param originKey 起点标识
     * @param destinationKey 终点标识
     * @param distanceMeters 距离，米
     * @param durationMinutes 通行时间，分钟
     * @param reachable 是否在合理通行范围内
     */
    public record MatrixEntry(
            String originKey,
            String destinationKey,
            int distanceMeters,
            int durationMinutes,
            boolean reachable) {
    }
}
