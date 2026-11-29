package com.travelagent.travelplanner.domain.tool;

import java.util.List;

/**
 * 工具统一返回包装。
 *
 * <p>工具层对外的唯一返回类型。外部数据源出问题时**不抛异常**，《需求文档》要求"外部数据源
 * 不可用时降级处理并标注来源与有效期"，所以失败也走这里，用 {@code provenance.degraded()}
 * 表达，让上游能继续排期。</p>
 *
 * @param data 业务数据，降级且无可用数据时为空列表
 * @param provenance 来源与有效期标注
 * @param warnings 需要展示给用户的告警，按出现顺序排列
 * @param <T> 业务数据类型
 */
public record ToolResult<T>(
        T data,
        ToolProvenance provenance,
        List<String> warnings) {

    /**
     * 构造一个正常结果。
     *
     * @param data 业务数据
     * @param provenance 来源标注
     * @param <T> 业务数据类型
     * @return 工具结果
     */
    public static <T> ToolResult<T> ok(T data, ToolProvenance provenance) {
        return new ToolResult<>(data, provenance, List.of());
    }

    /**
     * 构造一个正常结果并附带告警。
     *
     * @param data 业务数据
     * @param provenance 来源标注
     * @param warnings 告警
     * @param <T> 业务数据类型
     * @return 工具结果
     */
    public static <T> ToolResult<T> ok(T data, ToolProvenance provenance, List<String> warnings) {
        return new ToolResult<>(data, provenance, List.copyOf(warnings));
    }

    /**
     * 构造一个降级结果。
     *
     * @param data 降级后可用的数据，可为空
     * @param provenance 降级来源标注
     * @param warnings 告警
     * @param <T> 业务数据类型
     * @return 工具结果
     */
    public static <T> ToolResult<T> degraded(
            T data, ToolProvenance provenance, List<String> warnings) {
        return new ToolResult<>(data, provenance, List.copyOf(warnings));
    }

    /**
     * 是否处于降级状态。
     *
     * @return 降级时返回 true
     */
    public boolean isDegraded() {
        return provenance != null && provenance.degraded();
    }
}
