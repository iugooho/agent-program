package com.travelagent.travelplanner.agent.application;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * run 收尾回调的入口：做幂等去重，再交给落库实现。
 *
 * <p>为什么必须幂等：SSE 只是体验通道，complete 回调才是交付保证。网络抖动、超时重试都会
 * 让同一 run 的回调到达两次；按 run_id 去重之后，落库方就不会给同一行程写两个版本。</p>
 *
 * <p>当前落库实现归 E（行程版本 + {@code agent_traces}），所以这里用 {@code ObjectProvider}
 * 注入：E 声明一个 {@link AgentRunCompletionHandler} 就会自动生效；没有实现时只记日志，
 * 保证联调阶段链路能通、但不产生脏数据。</p>
 *
 * <p>去重表是进程内的，重启即失效。这是临时方案：真正的幂等要靠落库侧对 run_id 建唯一键。</p>
 */
@Service
public class AgentRunCompletionService {

    private static final Logger log = LoggerFactory.getLogger(AgentRunCompletionService.class);

    private final Map<String, String> handled = new ConcurrentHashMap<>();

    private final ObjectProvider<AgentRunCompletionHandler> handlers;

    /**
     * 构造服务。
     *
     * @param handlers 落库实现，可能为空
     */
    public AgentRunCompletionService(ObjectProvider<AgentRunCompletionHandler> handlers) {
        this.handlers = handlers;
    }

    /**
     * 处理一次完稿回调。
     *
     * @param completion 回调载荷
     * @return true 表示首次处理；false 表示同一 run 的重复回调，已忽略
     */
    public boolean complete(AgentRunCompletion completion) {
        if (completion.runId() == null || completion.runId().isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "runId 不能为空");
        }
        String previous = handled.putIfAbsent(completion.runId(), String.valueOf(completion.status()));
        if (previous != null) {
            log.info("重复的完稿回调，已按 run_id 幂等忽略 run={} status={}", completion.runId(), completion.status());
            return false;
        }

        Optional<AgentRunCompletionHandler> handler = Optional.ofNullable(handlers.getIfAvailable());
        if (handler.isEmpty()) {
            log.warn("尚未实现行程落库，回调只记录不落库 run={} status={} error={}",
                    completion.runId(), completion.status(), completion.error());
            return true;
        }
        handler.get().handle(completion);
        log.info("行程落库完成 run={} status={}", completion.runId(), completion.status());
        return true;
    }
}
