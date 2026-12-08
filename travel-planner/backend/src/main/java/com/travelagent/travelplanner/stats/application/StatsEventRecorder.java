package com.travelagent.travelplanner.stats.application;

import com.travelagent.travelplanner.stats.domain.StatsEventPublisher;
import com.travelagent.travelplanner.stats.domain.StatsModels;
import com.travelagent.travelplanner.stats.domain.StatsModels.DegradeReason;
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
     * 记录一次工具调用（不带结构化原因，兼容旧调用方）。
     *
     * @param toolName 工具名称
     * @param success 是否成功
     * @param degraded 是否降级
     * @param durationMs 耗时毫秒
     */
    public void recordToolCalled(String toolName, boolean success, boolean degraded, int durationMs) {
        recordToolCalled(toolName, success, degraded, durationMs, DegradeReason.empty());
    }

    /**
     * 记录一次工具调用，并带上结构化降级原因。
     *
     * @param toolName 工具名称
     * @param success 是否成功
     * @param degraded 是否降级
     * @param durationMs 耗时毫秒
     * @param reason 结构化原因上下文，可为 null
     */
    public void recordToolCalled(String toolName, boolean success, boolean degraded, int durationMs,
                                 DegradeReason reason) {
        DegradeReason r = reason == null ? DegradeReason.empty() : reason;
        statsEventPublisher.publish(new StatsModels.Event(
                StatsModels.Event.newEventId(),
                StatsModels.EVENT_TOOL_CALLED, null, durationMs, success, degraded, trim(toolName),
                trim(r.reasonCode()), trimReason(r.reasonText()), trim(r.errorCode()), trim(r.source()),
                trim(r.fallbackAction()), trim(r.runId()), trim(r.tripId()), trim(r.requestId()),
                r.attempt()));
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
     * 记录一次智能体降级（不带结构化原因，兼容旧调用方）。
     *
     * @param component 降级环节
     * @param durationMs 耗时毫秒
     */
    public void recordDegraded(String component, int durationMs) {
        recordDegraded(component, durationMs, DegradeReason.empty());
    }

    /**
     * 记录一次智能体降级，并带上结构化原因。
     *
     * @param component 降级环节
     * @param durationMs 耗时毫秒
     * @param reason 结构化原因上下文，可为 null
     */
    public void recordDegraded(String component, int durationMs, DegradeReason reason) {
        DegradeReason r = reason == null ? DegradeReason.empty() : reason;
        statsEventPublisher.publish(new StatsModels.Event(
                StatsModels.Event.newEventId(),
                StatsModels.EVENT_DEGRADED, null, durationMs, false, true, trim(component),
                trim(r.reasonCode()), trimReason(r.reasonText()), trim(r.errorCode()), trim(r.source()),
                trim(r.fallbackAction()), trim(r.runId()), trim(r.tripId()), trim(r.requestId()),
                r.attempt()));
    }

    private static String trim(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.length() <= MAX_DIM_LENGTH ? value : value.substring(0, MAX_DIM_LENGTH);
    }

    /** 原因文本列宽 512，比维度列宽。 */
    private static String trimReason(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String collapsed = value.replaceAll("\\s+", " ").trim();
        return collapsed.length() <= 512 ? collapsed : collapsed.substring(0, 512);
    }
}
