package com.travelagent.travelplanner.tool.infrastructure.mock;

import com.travelagent.travelplanner.domain.tool.ToolDegradeReason;
import com.travelagent.travelplanner.domain.tool.ToolNames;
import com.travelagent.travelplanner.domain.tool.ToolProvenance;
import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.domain.tool.TravelTool;
import com.travelagent.travelplanner.domain.tool.dto.RestaurantItem;
import com.travelagent.travelplanner.domain.tool.dto.RestaurantSearchRequest;
import com.travelagent.travelplanner.domain.tool.mock.MockCatalog;
import com.travelagent.travelplanner.domain.geo.GeoCalculator;
import com.travelagent.travelplanner.tool.application.ToolCacheTtl;
import com.travelagent.travelplanner.tool.application.ToolResultCache;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * 餐饮查询工具。
 *
 * <p>对应《需求文档》FR-3.8 与《技术方案》工具 {@code search_restaurants}。支持按特色菜、
 * 餐厅、小吃街检索，支持忌口过滤（不吃辣、清真、素食），并可用基准点做"顺路"裁剪。
 * 顺路判断用球面距离，与 {@code get_route_matrix} 口径一致。</p>
 */
@Component
public class SearchRestaurantsTool implements TravelTool<RestaurantSearchRequest, List<RestaurantItem>> {

    private final ToolResultCache cache;

    /**
     * 构造工具。
     *
     * @param cache 工具结果缓存
     */
    public SearchRestaurantsTool(ToolResultCache cache) {
        this.cache = cache;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String name() {
        return ToolNames.SEARCH_RESTAURANTS;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ToolResult<List<RestaurantItem>> execute(RestaurantSearchRequest request) {
        String key = name() + ":" + request.city() + ":" + request.keyword() + ":"
                + request.dietary() + ":" + request.anchorLatitude() + ":" + request.anchorLongitude();
        var cached = cache.get(key);
        if (cached.isPresent()) {
            @SuppressWarnings("unchecked")
            ToolResult<List<RestaurantItem>> hit = (ToolResult<List<RestaurantItem>>) cached.get().value();
            return hit;
        }
        List<RestaurantItem> data = MockCatalog.restaurants(
                        request.city(), request.keyword(), request.dietary())
                .stream()
                .filter(item -> nearby(request, item))
                .filter(item -> request.maxPricePerPerson() == null
                        || item.pricePerPerson().compareTo(request.maxPricePerPerson()) <= 0)
                .sorted(Comparator.comparing(RestaurantItem::pricePerPerson))
                .limit(request.limit())
                .toList();
        ToolProvenance provenance = ToolProvenance.degraded(
                MockCatalog.SOURCE_NAME, ToolDegradeReason.NOT_CONFIGURED, Instant.now());
        ToolResult<List<RestaurantItem>> result = ToolResult.degraded(
                data, provenance, List.of("餐饮数据为演示数据，人均消费请以门店实际为准"));
        cache.put(key, result, ToolCacheTtl.RESTAURANT);
        return result;
    }

    private boolean nearby(RestaurantSearchRequest request, RestaurantItem item) {
        if (request.anchorLatitude() == null || request.anchorLongitude() == null) {
            return true;
        }
        double meters = GeoCalculator.distanceMeters(
                request.anchorLatitude(), request.anchorLongitude(),
                item.latitude(), item.longitude());
        return meters <= request.maxDistanceMeters();
    }
}
