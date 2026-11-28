package com.travelagent.travelplanner.tool.infrastructure.mock;

import com.travelagent.travelplanner.domain.tool.ToolNames;
import com.travelagent.travelplanner.domain.tool.ToolProvenance;
import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.domain.tool.TravelTool;
import com.travelagent.travelplanner.domain.tool.dto.TransportOption;
import com.travelagent.travelplanner.domain.tool.dto.TransportSearchRequest;
import com.travelagent.travelplanner.domain.tool.mock.MockCatalog;
import com.travelagent.travelplanner.tool.application.ToolCacheTtl;
import com.travelagent.travelplanner.tool.application.ToolResultCache;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * 大交通工具。
 *
 * <p>对应《需求文档》FR-3.3 与《技术方案》工具 {@code search_transport}。支持飞机、高铁、
 * 火车三类，排序开关只做透传：{@code TIME_FIRST} 按出发时刻，{@code PRICE_FIRST} 按最低票价。
 * 价格属于实时事实，返回时必须带 {@code PRICE_DISCLAIMER}。</p>
 */
@Component
public class SearchTransportTool implements TravelTool<TransportSearchRequest, List<TransportOption>> {

    private final ToolResultCache cache;

    /**
     * 构造工具。
     *
     * @param cache 工具结果缓存
     */
    public SearchTransportTool(ToolResultCache cache) {
        this.cache = cache;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String name() {
        return ToolNames.SEARCH_TRANSPORT;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ToolResult<List<TransportOption>> execute(TransportSearchRequest request) {
        String key = name() + ":" + request.fromCity() + ":" + request.toCity()
                + ":" + request.date() + ":" + request.transportType() + ":" + request.sortBy();
        var cached = cache.get(key);
        if (cached.isPresent()) {
            @SuppressWarnings("unchecked")
            ToolResult<List<TransportOption>> hit =
                    (ToolResult<List<TransportOption>>) cached.get().value();
            return hit;
        }
        Comparator<TransportOption> comparator = TransportSearchRequest.SORT_TIME_FIRST
                .equals(request.sortBy())
                ? Comparator.comparing(TransportOption::departTime)
                : Comparator.comparing(TransportOption::lowestPrice);
        List<TransportOption> data = MockCatalog.transports(
                        request.fromCity(), request.toCity(), request.date(), request.transportType())
                .stream()
                .sorted(comparator)
                .limit(request.maxResults())
                .toList();
        ToolProvenance provenance = new ToolProvenance(
                MockCatalog.SOURCE_NAME, null, Instant.now(), null, true,
                com.travelagent.travelplanner.domain.tool.ToolDegradeReason.NOT_CONFIGURED,
                ToolProvenance.PRICE_DISCLAIMER);
        ToolResult<List<TransportOption>> result = ToolResult.degraded(
                data, provenance, List.of("班次与票价为演示数据，请以实际购票页面为准"));
        cache.put(key, result, ToolCacheTtl.TRANSPORT);
        return result;
    }
}
