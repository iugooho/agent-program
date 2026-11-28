package com.travelagent.travelplanner.tool.infrastructure.mock;

import com.travelagent.travelplanner.domain.geo.GeoCalculator;
import com.travelagent.travelplanner.domain.tool.ToolDegradeReason;
import com.travelagent.travelplanner.domain.tool.ToolNames;
import com.travelagent.travelplanner.domain.tool.ToolProvenance;
import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.domain.tool.TravelTool;
import com.travelagent.travelplanner.domain.tool.dto.GeoPoint;
import com.travelagent.travelplanner.domain.tool.dto.RouteMatrix;
import com.travelagent.travelplanner.domain.tool.dto.RouteMatrixRequest;
import com.travelagent.travelplanner.domain.tool.mock.MockCatalog;
import com.travelagent.travelplanner.tool.application.ToolCacheTtl;
import com.travelagent.travelplanner.tool.application.ToolResultCache;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 多点位矩阵工具。
 *
 * <p>对应《需求文档》FR-3.4 与《技术方案》工具 {@code get_route_matrix}。外部矩阵接口不可用时
 * 用球面距离加平均速度估算通行时间，结果仍可用于行程排期，只是精度下降，因此降级原因标为
 * {@link ToolDegradeReason#NOT_CONFIGURED} 并在告警里说明。</p>
 *
 * <p>直线距离超过 300 公里的配对标记为 {@code reachable=false}，避免把跨城通勤当成市内交通排进日程。</p>
 */
@Component
public class GetRouteMatrixTool implements TravelTool<RouteMatrixRequest, RouteMatrix> {

    /** 单次矩阵计算允许的最大点位数量。 */
    private static final int MAX_POINTS = 25;

    /** 视为市内通行的距离上限，米。 */
    private static final double REACHABLE_METERS = 300_000d;

    private final ToolResultCache cache;

    /**
     * 构造工具。
     *
     * @param cache 工具结果缓存
     */
    public GetRouteMatrixTool(ToolResultCache cache) {
        this.cache = cache;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String name() {
        return ToolNames.GET_ROUTE_MATRIX;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ToolResult<RouteMatrix> execute(RouteMatrixRequest request) {
        if (request.origins().size() > MAX_POINTS || request.destinations().size() > MAX_POINTS) {
            throw new IllegalArgumentException(
                    "坐标点数量超出上限，单次最多 " + MAX_POINTS + " 个起点与 " + MAX_POINTS + " 个终点");
        }
        List<GeoPoint> origins = request.origins();
        List<GeoPoint> destinations = request.destinations();
        String key = name() + ":" + request.mode() + ":" + origins + ":" + destinations;
        var cached = cache.get(key);
        if (cached.isPresent()) {
            @SuppressWarnings("unchecked")
            ToolResult<RouteMatrix> hit = (ToolResult<RouteMatrix>) cached.get().value();
            return hit;
        }
        List<RouteMatrix.MatrixEntry> entries = new ArrayList<>();
        for (GeoPoint origin : origins) {
            for (GeoPoint destination : destinations) {
                double meters = GeoCalculator.distanceMeters(
                        origin.latitude(), origin.longitude(),
                        destination.latitude(), destination.longitude());
                int minutes = GeoCalculator.estimateMinutes(meters, request.mode());
                entries.add(new RouteMatrix.MatrixEntry(
                        origin.key(), destination.key(),
                        (int) Math.round(meters), minutes, meters <= REACHABLE_METERS));
            }
        }
        RouteMatrix matrix = new RouteMatrix(request.mode(), entries);
        ToolProvenance provenance = ToolProvenance.degraded(
                MockCatalog.SOURCE_NAME, ToolDegradeReason.NOT_CONFIGURED, Instant.now());
        List<String> warnings = List.of("未接入实时路况，通行时间按球面距离与平均速度估算");
        ToolResult<RouteMatrix> result = ToolResult.degraded(matrix, provenance, warnings);
        cache.put(key, result, ToolCacheTtl.ROUTE_MATRIX);
        return result;
    }
}
