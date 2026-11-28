package com.travelagent.travelplanner.tool.infrastructure.mock;

import com.travelagent.travelplanner.domain.tool.ToolDegradeReason;
import com.travelagent.travelplanner.domain.tool.ToolNames;
import com.travelagent.travelplanner.domain.tool.ToolProvenance;
import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.domain.tool.TravelTool;
import com.travelagent.travelplanner.domain.tool.dto.HotelItem;
import com.travelagent.travelplanner.domain.tool.dto.HotelSearchRequest;
import com.travelagent.travelplanner.domain.tool.mock.MockCatalog;
import com.travelagent.travelplanner.tool.application.ToolCacheTtl;
import com.travelagent.travelplanner.tool.application.ToolResultCache;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * 住宿查询工具。
 *
 * <p>对应《需求文档》FR-3.6 与《技术方案》工具 {@code search_hotels}。按城市、位置偏好、
 * 必需设施与预算做交集过滤，返回名称、位置、价格、评分、设施与数据源给出的推荐说明。
 * 价格与库存会变动，必须带 {@link ToolProvenance#PRICE_DISCLAIMER}。</p>
 */
@Component
public class SearchHotelsTool implements TravelTool<HotelSearchRequest, List<HotelItem>> {

    private final ToolResultCache cache;

    /**
     * 构造工具。
     *
     * @param cache 工具结果缓存
     */
    public SearchHotelsTool(ToolResultCache cache) {
        this.cache = cache;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String name() {
        return ToolNames.SEARCH_HOTELS;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ToolResult<List<HotelItem>> execute(HotelSearchRequest request) {
        String key = name() + ":" + request.city() + ":" + request.location()
                + ":" + request.facilities() + ":" + request.maxPricePerNight() + ":" + request.limit();
        var cached = cache.get(key);
        if (cached.isPresent()) {
            @SuppressWarnings("unchecked")
            ToolResult<List<HotelItem>> hit = (ToolResult<List<HotelItem>>) cached.get().value();
            return hit;
        }
        List<HotelItem> data = MockCatalog.hotels(
                        request.city(), request.facilities(), request.maxPricePerNight())
                .stream()
                .filter(item -> request.location().isBlank()
                        || item.location().contains(request.location())
                        || item.name().contains(request.location()))
                .sorted(Comparator.comparing(HotelItem::pricePerNight))
                .limit(request.limit())
                .toList();
        ToolProvenance provenance = new ToolProvenance(
                MockCatalog.SOURCE_NAME, null, Instant.now(), null, true,
                ToolDegradeReason.NOT_CONFIGURED, ToolProvenance.PRICE_DISCLAIMER);
        ToolResult<List<HotelItem>> result = ToolResult.degraded(
                data, provenance, List.of("住宿数据为演示数据，价格与房态请以预订页面为准"));
        cache.put(key, result, ToolCacheTtl.HOTEL);
        return result;
    }
}
