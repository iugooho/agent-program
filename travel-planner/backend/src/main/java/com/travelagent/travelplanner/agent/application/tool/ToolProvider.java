package com.travelagent.travelplanner.agent.application.tool;

import java.util.Map;

/**
 * 内部工具的唯一扩展点。
 *
 * <p>Python 侧只认工具名（attractions / transports / hotels / foods / weather / route-matrix /
 * validate-itinerary），不认实现。所以工具实现放在 Java 这边、按名字注册即可，
 * 换数据源、加限流、改缓存都不需要动智能体的代码。</p>
 *
 * <p>实现方约定：返回的 Map 必须是可 JSON 序列化的结构化数据，不要塞异常对象；
 * 失败直接抛 {@code BusinessException}，由控制器统一包成 {@code ApiResponse}。</p>
 */
public interface ToolProvider {

    /**
     * 工具名，与智能体侧的工具白名单一一对应。
     *
     * @return 工具名，例如 attractions
     */
    String toolName();

    /**
     * 执行一次工具调用。
     *
     * @param invocation 调用上下文，含 runId、tripId 与参数
     * @return 结构化结果，键名与智能体侧 Agent 的解析口径一致
     */
    Map<String, Object> invoke(ToolInvocation invocation);
}
