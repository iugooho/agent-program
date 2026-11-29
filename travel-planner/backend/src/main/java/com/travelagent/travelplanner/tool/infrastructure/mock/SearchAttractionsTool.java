package com.travelagent.travelplanner.tool.infrastructure.mock;

import com.travelagent.travelplanner.domain.tool.ToolNames;
import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.domain.tool.TravelTool;
import com.travelagent.travelplanner.domain.tool.dto.AttractionSearchRequest;
import com.travelagent.travelplanner.domain.tool.dto.AttractionSummary;
import com.travelagent.travelplanner.domain.tool.mock.MockCatalog;
import com.travelagent.travelplanner.tool.application.ToolCacheTtl;
import com.travelagent.travelplanner.tool.application.ToolResultCache;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 景点列表工具。
 *
 * <p>对应《需求文档》FR-3.1 与《技术方案》工具 {@code search_attractions}。
 * 数据来源优先本地库（{@code attractions} 表），本地库没有外部数据源配置时回落到
 * {@link MockCatalog} 的演示数据，并标注来源与有效期。</p>
 */
@Component
public class SearchAttractionsTool implements TravelTool<AttractionSearchRequest, List<AttractionSummary>> {

    private final ToolResultCache cache;

    /**
     * 构造工具。
     *
     * @param cache 工具结果缓存
     */
    public SearchAttractionsTool(ToolResultCache cache) {
        this.cache = cache;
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
        List<AttractionSummary> data = MockCatalog.attractions(request.city(), request.styles()).stream()
                .filter(item -> request.maxDurationHours() == null
                        || item.suggestedHours() == null
                        || item.suggestedHours().doubleValue() <= request.maxDurationHours())
                .limit(request.limit())
                .toList();
        ToolResult<List<AttractionSummary>> result = ToolResult.degraded(
                data,
                MockProvenance.of("景点数据"),
                MockProvenance.warning("景点数据"));
        cache.put(key, result, ToolCacheTtl.ATTRACTION);
        return result;
    }
}
