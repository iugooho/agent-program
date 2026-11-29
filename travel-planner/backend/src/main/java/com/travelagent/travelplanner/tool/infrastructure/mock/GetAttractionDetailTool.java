package com.travelagent.travelplanner.tool.infrastructure.mock;

import com.travelagent.travelplanner.domain.tool.ToolNames;
import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.domain.tool.TravelTool;
import com.travelagent.travelplanner.domain.tool.dto.AttractionDetail;
import com.travelagent.travelplanner.domain.tool.dto.AttractionDetailRequest;
import com.travelagent.travelplanner.domain.tool.mock.MockCatalog;
import com.travelagent.travelplanner.tool.application.ToolCacheTtl;
import com.travelagent.travelplanner.tool.application.ToolResultCache;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 景点详情工具。
 *
 * <p>对应《需求文档》FR-3.2 与《技术方案》工具 {@code get_attraction_detail}。
 * 返回门票、开放时间、预约要求、建议游玩时长与临时闭园提示。景点不存在时返回空数据并给出告警，
 * 不走异常分支，避免上游因为单个景点缺失打断整条行程生成。</p>
 */
@Component
public class GetAttractionDetailTool implements TravelTool<AttractionDetailRequest, AttractionDetail> {

    private final ToolResultCache cache;

    /**
     * 构造工具。
     *
     * @param cache 工具结果缓存
     */
    public GetAttractionDetailTool(ToolResultCache cache) {
        this.cache = cache;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String name() {
        return ToolNames.GET_ATTRACTION_DETAIL;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ToolResult<AttractionDetail> execute(AttractionDetailRequest request) {
        String key = name() + ":" + request.attractionId() + ":" + request.visitDate();
        var cached = cache.get(key);
        if (cached.isPresent()) {
            @SuppressWarnings("unchecked")
            ToolResult<AttractionDetail> hit = (ToolResult<AttractionDetail>) cached.get().value();
            return hit;
        }
        ToolResult<AttractionDetail> result = MockCatalog.attraction(
                        request.attractionId() == null ? -1L : request.attractionId())
                .map(summary -> ToolResult.degraded(
                        MockCatalog.detail(summary, request.visitDate()),
                        MockProvenance.of("景点详情"),
                        List.of("景点详情来自本地演示数据集，未接入真实数据源")))
                .orElseGet(() -> ToolResult.degraded(
                        null,
                        MockProvenance.of("景点详情"),
                        List.of("未找到景点 " + request.attractionId() + "，请确认景点编号")));
        cache.put(key, result, ToolCacheTtl.ATTRACTION);
        return result;
    }
}
