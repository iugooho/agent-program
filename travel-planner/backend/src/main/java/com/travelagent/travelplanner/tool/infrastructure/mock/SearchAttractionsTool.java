package com.travelagent.travelplanner.tool.infrastructure.mock;

import com.travelagent.travelplanner.domain.tool.ToolNames;
import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.domain.tool.TravelTool;
import com.travelagent.travelplanner.domain.tool.dto.AttractionSearchRequest;
import com.travelagent.travelplanner.domain.tool.dto.AttractionSummary;
import com.travelagent.travelplanner.domain.tool.mock.MockCatalog;
import com.travelagent.travelplanner.tool.application.ToolCacheTtl;
import com.travelagent.travelplanner.tool.application.ToolResultCache;
import com.travelagent.travelplanner.tool.infrastructure.persistence.AttractionRow;
import com.travelagent.travelplanner.tool.infrastructure.persistence.SpatialQueryMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * 景点列表工具。
 *
 * <p>对应《需求文档》FR-3.1 与《技术方案》工具 {@code search_attractions}。
 * 数据来源按顺序：先查本地 {@code attractions} 表（它是唯一事实来源，检索页与 ES 索引都由它派生），
 * 查不到再回落到 {@link MockCatalog} 的演示数据并明确降级标注。</p>
 *
 * <p>为什么不再直接读演示数据：库与代码两份数据并存时，用户在检索页看到的是库里的景点，
 * 而工具层返回的是代码里的另一批，两边对不上。现在库优先，演示数据只在库为空时兜底。</p>
 */
@Component
public class SearchAttractionsTool implements TravelTool<AttractionSearchRequest, List<AttractionSummary>> {

    private static final Logger log = LoggerFactory.getLogger(SearchAttractionsTool.class);

    private final ToolResultCache cache;

    private final SpatialQueryMapper spatialQueryMapper;

    /**
     * 构造工具。
     *
     * @param cache 工具结果缓存
     * @param spatialQueryMapper 景点数据访问
     */
    public SearchAttractionsTool(ToolResultCache cache, SpatialQueryMapper spatialQueryMapper) {
        this.cache = cache;
        this.spatialQueryMapper = spatialQueryMapper;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String name() {
        return ToolNames.SEARCH_ATTRACTIONS;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ToolResult<List<AttractionSummary>> execute(AttractionSearchRequest request) {
        String key = name() + ":" + request.city() + ":" + request.styles()
                + ":" + request.maxDurationHours() + ":" + request.limit();
        var cached = cache.get(key);
        if (cached.isPresent()) {
            @SuppressWarnings("unchecked")
            ToolResult<List<AttractionSummary>> hit =
                    (ToolResult<List<AttractionSummary>>) cached.get().value();
            return hit;
        }
        ToolResult<List<AttractionSummary>> result = fromDatabase(request).orElseGet(() -> fromMock(request));
        cache.put(key, result, ToolCacheTtl.ATTRACTION);
        return result;
    }

    /** 先查库；库为空或不可用时返回 empty，交给调用方回落到演示数据。 */
    private java.util.Optional<ToolResult<List<AttractionSummary>>> fromDatabase(
            AttractionSearchRequest request) {
        List<AttractionRow> rows;
        try {
            rows = spatialQueryMapper.searchAttractions(request.city(), null, request.limit());
        } catch (RuntimeException ex) {
            log.warn("景点表查询失败，回落到演示数据: city={}, cause={}",
                    request.city(), ex.getMessage());
            return java.util.Optional.empty();
        }
        if (rows.isEmpty()) {
            log.debug("景点表没有 {} 的数据，回落到演示数据", request.city());
            return java.util.Optional.empty();
        }
        List<AttractionSummary> data = rows.stream()
                .map(ToolRowMapper::toSummary)
                .filter(item -> matchesStyles(request.styles(), item))
                .filter(item -> request.maxDurationHours() == null
                        || item.suggestedHours() == null
                        || item.suggestedHours().compareTo(
                                BigDecimal.valueOf(request.maxDurationHours())) <= 0)
                .limit(request.limit())
                .toList();
        Instant now = Instant.now();
        Duration ttl = ToolCacheTtl.ATTRACTION;
        // 库里有这个城市的数据但条件筛空，就是真的没有匹配项，不能回落演示数据。
        return java.util.Optional.of(ToolResult.ok(
                data,
                ToolRowMapper.databaseProvenance(
                        ToolRowMapper.firstSourceName(rows).orElse(null), now, ttl),
                List.of()));
    }

    /** 库里没有时的兜底：演示数据，明确标注降级原因。 */
    private ToolResult<List<AttractionSummary>> fromMock(AttractionSearchRequest request) {
        List<AttractionSummary> data = MockCatalog.attractions(request.city(), request.styles()).stream()
                .filter(item -> request.maxDurationHours() == null
                        || item.suggestedHours() == null
                        || item.suggestedHours().doubleValue() <= request.maxDurationHours())
                .limit(request.limit())
                .toList();
        return ToolResult.degraded(
                data,
                MockProvenance.of("景点数据"),
                MockProvenance.warning("景点数据"));
    }

    /** 风格标签按「分类包含」或「标签相等」命中，任一即可。 */
    private boolean matchesStyles(List<String> styles, AttractionSummary item) {
        if (styles.isEmpty()) {
            return true;
        }
        String category = item.category() == null ? "" : item.category();
        return styles.stream().anyMatch(style ->
                category.contains(style) || item.tags().contains(style));
    }
}
