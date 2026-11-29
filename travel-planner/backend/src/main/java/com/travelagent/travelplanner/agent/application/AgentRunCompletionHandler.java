package com.travelagent.travelplanner.agent.application;

/**
 * 完稿落库的扩展点，由 E 实现（行程版本 + 事实数据 + agent_traces）。
 *
 * <p>为什么放在接口里：落库要写行程表、版本号、事实校验结果，那是 E 的领域；
 * 本模块只负责把回调可靠地送到这里，不替 E 决定表结构与版本策略。</p>
 *
 * <p>实现方必须保证按 {@code runId} 幂等（唯一键或先查后写）：
 * 进程内的去重表重启会丢，不能当唯一防线。</p>
 */
public interface AgentRunCompletionHandler {

    /**
     * 处理一次完稿回调。
     *
     * @param completion 回调载荷，含行程 JSON 与终态
     */
    void handle(AgentRunCompletion completion);
}
