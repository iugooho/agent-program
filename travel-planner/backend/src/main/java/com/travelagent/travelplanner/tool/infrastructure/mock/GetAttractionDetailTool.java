package com.travelagent.travelplanner.tool.infrastructure.mock;

import com.travelagent.travelplanner.domain.tool.ToolNames;
import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.domain.tool.TravelTool;
import com.travelagent.travelplanner.domain.tool.dto.AttractionDetail;
import com.travelagent.travelplanner.domain.tool.dto.AttractionDetailRequest;
import com.travelagent.travelplanner.domain.tool.dto.AttractionSummary;
import com.travelagent.travelplanner.domain.tool.mock.MockCatalog;
import com.travelagent.travelplanner.tool.application.ToolCacheTtl;
import com.travelagent.travelplanner.tool.application.ToolResultCache;
import com.travelagent.travelplanner.tool.infrastructure.persistence.AttractionRow;
import com.travelagent.travelplanner.tool.infrastructure.persistence.SpatialQueryMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 景点详情工具。
 *
 * <p>对应《需求文档》FR-3.2 与《技术方案》工具 {@code get_attraction_detail}。
 * 返回门票、开放时间、预约要求、建议游玩时长与临时闭园提示。</p>
 *
 * <p>数据来源优先本地 {@code attractions} 表；只有主键落在演示数据集范围内
 * （1-12）且库里确实没有这条时，才回落到 {@link MockCatalog}。景点彻底不存在时返回空数据
 * 加告警，不走异常分支，避免上游因为单个景点缺失打断整条行程生成。</p>
 */
@Component
public class GetAttractionDetailTool implements TravelTool<AttractionDetailRequest, AttractionDetail> {

    private static final Logger log = LoggerFactory.getLogger(GetAttractionDetailTool.class);

    private final ToolResultCache cache;

    private final SpatialQueryMapper spatialQueryMapper;

    /**
     * 构造工具。
     *
     * @param cache 工具结果缓存
     * @param spatialQueryMapper 景点数据访问
     */
    public GetAttractionDetailTool(ToolResultCache cache, SpatialQueryMapper spatialQueryMapper) {
        this.cache = cache;
        this.spatialQueryMapper = spatialQueryMapper;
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
        ToolResult<AttractionDetail> result = fromDatabase(request).orElseGet(() -> fromMock(request));
        cache.put(key, result, ToolCacheTtl.ATTRACTION);
        return result;
    }

    /** 主键为空或库查询失败时返回 empty，交给调用方回落。 */
    private Optional<ToolResult<AttractionDetail>> fromDatabase(AttractionDetailRequest request) {
        if (request.attractionId() == null) {
            return Optional.empty();
        }
        AttractionRow row;
        try {
            row = spatialQueryMapper.findAttraction(request.attractionId());
        } catch (RuntimeException ex) {
            log.warn("景点详情查询失败，尝试演示数据: id={}, cause={}",
                    request.attractionId(), ex.getMessage());
            return Optional.empty();
        }
        if (row == null) {
            return Optional.empty();
        }
        Instant now = Instant.now();
        return Optional.of(ToolResult.ok(
                ToolRowMapper.toDetail(row, request.visitDate()),
                ToolRowMapper.databaseProvenance(row.sourceName(), now, ToolCacheTtl.ATTRACTION),
                List.of()));
    }

    /** 库里没有时的兜底：只有演示数据集里存在的编号才有数据，否则返回带告警的空结果。 */
    private ToolResult<AttractionDetail> fromMock(AttractionDetailRequest request) {
        long id = request.attractionId() == null ? -1L : request.attractionId();
        Optional<AttractionSummary> summary = MockCatalog.attraction(id);
        if (summary.isEmpty()) {
            return ToolResult.degraded(
                    null,
                    MockProvenance.of("景点详情"),
                    List.of("未找到景点 " + id + "，请确认景点编号"));
        }
        return ToolResult.degraded(
                MockCatalog.detail(summary.get(), request.visitDate()),
                MockProvenance.of("景点详情"),
                List.of("景点详情来自本地演示数据集，未接入真实数据源"));
    }
}
