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
import com.travelagent.travelplanner.tool.infrastructure.persistence.HotelRow;
import com.travelagent.travelplanner.tool.infrastructure.persistence.SpatialQueryMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * 住宿查询工具。
 *
 * <p>对应《需求文档》FR-3.6 与《技术方案》工具 {@code search_hotels}。按城市、位置偏好、
 * 必需设施与预算做交集过滤，返回名称、位置、价格、评分、设施与数据源给出的推荐说明。
 * 价格与库存会变动，必须带 {@link ToolProvenance#PRICE_DISCLAIMER}。</p>
 *
 * <p>数据来源优先本地 {@code hotels} 表，库里没有才回落到 {@link MockCatalog} 的演示数据。</p>
 */
@Component
public class SearchHotelsTool implements TravelTool<HotelSearchRequest, List<HotelItem>> {

    private static final Logger log = LoggerFactory.getLogger(SearchHotelsTool.class);

    private final ToolResultCache cache;

    private final SpatialQueryMapper spatialQueryMapper;

    /**
     * 构造工具。
     *
     * @param cache 工具结果缓存
     * @param spatialQueryMapper 住宿数据访问
     */
    public SearchHotelsTool(ToolResultCache cache, SpatialQueryMapper spatialQueryMapper) {
        this.cache = cache;
        this.spatialQueryMapper = spatialQueryMapper;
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
        ToolResult<List<HotelItem>> result = fromDatabase(request)
                .orElseGet(() -> fromMock(request, request.maxPricePerNight(), request.location()));
        cache.put(key, result, ToolCacheTtl.HOTEL);
        return result;
    }

    /** 先查库；库为空或查询失败时返回 empty，交给调用方回落。 */
    private Optional<ToolResult<List<HotelItem>>> fromDatabase(HotelSearchRequest request) {
        List<HotelRow> rows;
        try {
            rows = spatialQueryMapper.searchHotels(
                    request.city(), request.maxPricePerNight(), request.limit());
            log.debug("住宿表命中 {} 行: city={}, price={}",
                    rows.size(), request.city(), request.maxPricePerNight());
        } catch (RuntimeException ex) {
            log.warn("住宿表查询失败，回落到演示数据: city={}, cause={}",
                    request.city(), ex.getMessage());
            return Optional.empty();
        }
        if (rows.isEmpty()) {
            log.debug("住宿表没有 {} 的数据，回落到演示数据 (price={})", request.city(),
                    request.maxPricePerNight());
            return Optional.empty();
        }
        List<HotelItem> data = rows.stream()
                .map(ToolRowMapper::toHotel)
                .filter(item -> request.location().isBlank()
                        || contains(item.location(), request.location())
                        || contains(item.name(), request.location()))
                .filter(item -> item.facilities().containsAll(request.facilities()))
                .sorted(Comparator.comparing(HotelItem::pricePerNight))
                .limit(request.limit())
                .toList();
        // 库里有这个城市的数据、但条件筛完一条不剩，就是真的没有匹配项。
        // 这时必须返回空列表（未降级），否则会把演示数据混进来冒充真实结果。
        if (data.isEmpty()) {
            log.debug("住宿表有数据但筛选后为空，返回空列表不回落 (rows={})", rows.size());
            return Optional.of(ToolResult.ok(
                    List.of(),
                    ToolRowMapper.databasePricedProvenance(
                            rows.get(0).sourceName(), Instant.now(), ToolCacheTtl.HOTEL),
                    List.of("当前城市没有符合全部条件的住宿，建议放宽预算或去掉部分设施要求")));
        }
        Instant now = Instant.now();
        String sourceName = rows.stream()
                .map(HotelRow::sourceName)
                .filter(name -> name != null && !name.isBlank())
                .findFirst()
                .orElse(null);
        return Optional.of(ToolResult.ok(
                data,
                ToolRowMapper.databasePricedProvenance(sourceName, now, ToolCacheTtl.HOTEL),
                List.of()));
    }

    /**
     * 库里没有时的兜底：演示数据，价格类必须带免责文案。
     *
     * @param request 原始请求
     * @param maxPrice 请求里的预算上限，为空表示不限
     * @param location 请求里的位置偏好
     * @return 降级结果
     */
    private ToolResult<List<HotelItem>> fromMock(
            HotelSearchRequest request, BigDecimal maxPrice, String location) {
        List<HotelItem> data = MockCatalog.hotels(
                        request.city(), request.facilities(), maxPrice)
                .stream()
                .filter(item -> location.isBlank()
                        || contains(item.location(), location)
                        || contains(item.name(), location))
                .sorted(Comparator.comparing(HotelItem::pricePerNight))
                .limit(request.limit())
                .toList();
        ToolProvenance provenance = new ToolProvenance(
                MockCatalog.SOURCE_NAME, null, Instant.now(), null, true,
                ToolDegradeReason.NOT_CONFIGURED, ToolProvenance.PRICE_DISCLAIMER);
        // 演示数据是兜底，不能因为「筛完为空」就换成升级提示。
        if (data.isEmpty()) {
            return ToolResult.degraded(
                    data, provenance, List.of("住宿数据为演示数据，价格与房态请以预订页面为准"));
        }
        List<String> warnings = new ArrayList<>();
        warnings.add("住宿数据为演示数据，价格与房态请以预订页面为准");
        BigDecimal cheapest = MockCatalog.hotels(request.city(), List.of(), null).stream()
                .map(HotelItem::pricePerNight)
                .filter(price -> price != null)
                .min(Comparator.naturalOrder())
                .orElse(null);
        if (maxPrice != null && cheapest != null && cheapest.compareTo(maxPrice) > 0) {
            warnings.add("该城市演示数据最低价为 " + cheapest.setScale(0, RoundingMode.HALF_UP)
                    + " 元，已放宽预算下限展示；实际房价请重新查询");
        }
        return ToolResult.degraded(data, provenance, List.copyOf(warnings));
    }

    /** 空安全包含判断。 */
    private boolean contains(String source, String part) {
        return source != null && source.contains(part);
    }
}
