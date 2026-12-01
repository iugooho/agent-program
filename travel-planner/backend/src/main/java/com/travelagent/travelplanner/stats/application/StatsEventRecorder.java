package com.travelagent.travelplanner.stats.application;

import com.travelagent.travelplanner.stats.domain.StatsEventPublisher;
import com.travelagent.travelplanner.stats.domain.StatsModels;
import org.springframework.stereotype.Service;

/** 埋点记录入口：其他模块只调这里，不直接碰表也不直接碰队列。 */
@Service
public class StatsEventRecorder {

    private static final int MAX_DIM_LENGTH = 64;

    private final StatsEventPublisher statsEventPublisher;

    /**
     * 创建记录器。
     *
     * @param statsEventPublisher 埋点出口
     */
    public StatsEventRecorder(StatsEventPublisher statsEventPublisher) {
        this.statsEventPublisher = statsEventPublisher;
    }

    /**
     * 记录一次会话创建。
     *
     * @param userId 用户主键
     */
    public void recordConversationCreated(Long userId) {
        statsEventPublisher.publish(StatsModels.Event.success(
                StatsModels.EVENT_CONVERSATION_CREATED, userId, null, null));
    }

    /**
     * 记录一次登录成功。
     *
     * <p>有了这条事件，活跃用户（UV）才是「当天登录过的人」，而不是「最后一次登录时间落在今天的人」——
     * 后者会被同一用户第二天再登录覆盖掉，历史 UV 越跑越小。</p>
     *
     * @param userId 用户主键
     */
    public void recordLogin(Long userId) {
        statsEventPublisher.publish(StatsModels.Event.success(
                StatsModels.EVENT_LOGIN, userId, null, null));
    }

    /**
     * 记录一次行程生成。
     *
     * @param destination 目的地，作为热门城市维度
     * @param durationMs 规划耗时毫秒
     * @param userId 用户主键
     */
    public void recordTripGenerated(String destination, int durationMs, Long userId) {
        statsEventPublisher.publish(StatsModels.Event.success(
                StatsModels.EVENT_TRIP_GENERATED, userId, durationMs, trim(destination)));
    }

    /**
     * 记录一次导出完成。
     *
     * @param exportType 导出格式
     * @param userId 用户主键
     */
    public void recordExportCompleted(String exportType, Long userId) {
        statsEventPublisher.publish(StatsModels.Event.success(
                StatsModels.EVENT_EXPORT_COMPLETED, userId, null, trim(exportType)));
    }

    /**
     * 记录一次工具调用。
     *
     * @param toolName 工具名称
     * @param success 是否成功
     * @param degraded 是否降级
     * @param durationMs 耗时毫秒
     */
    public void recordToolCalled(String toolName, boolean success, boolean degraded, int durationMs) {
        statsEventPublisher.publish(new StatsModels.Event(
                StatsModels.Event.newEventId(),
                StatsModels.EVENT_TOOL_CALLED, null, durationMs, success, degraded, trim(toolName)));
    }

    /**
     * 记录智能体单个环节的耗时。
     *
     * @param stepName 环节名称
     * @param durationMs 耗时毫秒
     * @param success 是否成功
     */
    public void recordAgentStep(String stepName, int durationMs, boolean success) {
        statsEventPublisher.publish(new StatsModels.Event(
                StatsModels.Event.newEventId(),
                StatsModels.EVENT_AGENT_STEP, null, durationMs, success, false, trim(stepName)));
    }

    /**
     * 记录一次智能体降级。
     *
     * @param component 降级环节
     * @param durationMs 耗时毫秒
     */
    public void recordDegraded(String component, int durationMs) {
        statsEventPublisher.publish(new StatsModels.Event(
                StatsModels.Event.newEventId(),
                StatsModels.EVENT_DEGRADED, null, durationMs, false, true, trim(component)));
    }

    private static String trim(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.length() <= MAX_DIM_LENGTH ? value : value.substring(0, MAX_DIM_LENGTH);
    }
}
