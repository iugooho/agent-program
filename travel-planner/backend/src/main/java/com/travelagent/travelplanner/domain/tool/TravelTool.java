package com.travelagent.travelplanner.domain.tool;

/**
 * 旅行工具统一协议。
 *
 * <p>与《Java 技术方案》4.4 节定义一致：工具以名称注册，调用方只认名称和入参类型，
 * 不关心数据来自外部 API、本地库还是 Mock。所有实现必须返回 {@link ToolResult}，
 * 外部故障由实现内部降级，不向外抛异常。</p>
 *
 * @param <Q> 入参类型
 * @param <R> 出参类型，实现类固定为 {@code ToolResult<R>}
 */
public interface TravelTool<Q, R> {

    /**
     * 工具名称，取值见 {@link ToolNames}。
     *
     * @return 工具名称
     */
    String name();

    /**
     * 执行一次调用。
     *
     * @param request 入参
     * @return 带来源标注的调用结果
     */
    ToolResult<R> execute(Q request);
}
