package com.travelagent.travelplanner.tool.infrastructure.mock;

import com.travelagent.travelplanner.domain.tool.ToolDegradeReason;
import com.travelagent.travelplanner.domain.tool.ToolProvenance;
import com.travelagent.travelplanner.domain.tool.mock.MockCatalog;

import java.time.Instant;
import java.util.List;

/**
 * 演示数据来源标注工厂。
 *
 * <p>所有走 Mock 数据的工具都必须经过这里生成 {@link ToolProvenance}，保证前端能明确提示
 * "当前为演示数据"。降级原因固定为 {@link ToolDegradeReason#NOT_CONFIGURED}，
 * 与真实外部接口故障区分开。</p>
 */
public final class MockProvenance {

    private MockProvenance() {
    }

    /**
     * 生成演示数据来源标注。
     *
     * @param detail 补充说明，例如"景点数据"
     * @return 来源标注
     */
    public static ToolProvenance of(String detail) {
        return ToolProvenance.degraded(
                MockCatalog.SOURCE_NAME, ToolDegradeReason.NOT_CONFIGURED, Instant.now());
    }

    /**
     * 演示数据的固定告警文案。
     *
     * @param detail 补充说明
     * @return 告警列表
     */
    public static List<String> warning(String detail) {
        return List.of(detail + "来自本地演示数据集，未接入真实数据源");
    }
}
