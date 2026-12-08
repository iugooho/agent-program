package com.travelagent.travelplanner.runtime.infrastructure.persistence;

import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * {@code runtime_events} 的一行：一次 Agent 步骤或一次工具调用的统一运行事件。
 *
 * <p>Python agent_core 的事件（经 SSE {@code agent.result}/{@code tool.result}）与
 * Java 原生工具（{@code tool_calls}）都写这张表，后台“运行日志”一个接口查全量。
 * 表结构见 {@code V36__runtime_events_and_trace_seq.sql}。</p>
 */
@TableName("runtime_events")
public class RuntimeEventRecord {

    /** 主键，自增。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 事件唯一标识，重复投递靠它幂等。 */
    private String eventId;

    /** 来源链路：PYTHON_AGENT / JAVA_TOOL。 */
    private String eventSource;

    /** 事件类型：AGENT_STEP / TOOL_CALL。 */
    private String eventType;

    /** 状态：ok / degraded / failed / timeout / success。 */
    private String status;

    /** run 标识（Python 链路有，Java 工具可能为空）。 */
    private String runId;

    /** 行程标识。 */
    private String tripId;

    /** 触发用户主键。 */
    private Long userId;

    /** 关联 agent_traces.id（Python 链路）。 */
    private Long traceId;

    /** 关联 tool_calls.id（Java 链路）。 */
    private Long toolCallId;

    /** HTTP 请求 ID，与日志、tool_calls 串联。 */
    private String requestId;

    /** Agent 名（Agent 步骤事件）。 */
    private String agentName;

    /** 工具名（工具调用事件）。 */
    private String toolName;

    /** 轮次。 */
    private Integer round;

    /** run 内单调序号。 */
    private Long seq;

    /** 第几次尝试。 */
    private Integer attempt;

    /** 结构化原因码，例如 AMAP_TIMEOUT / EMPTY_RESULT。 */
    private String reasonCode;

    /** 结构化原因文本。 */
    private String reasonText;

    /** 外部数据源错误码。 */
    private String errorCode;

    /** 数据来源，例如 amap。 */
    private String sourceName;

    /** 降级后的兜底动作，例如 fallback_llm / empty_casts。 */
    private String fallbackAction;

    /** 城市（天气等城市维度工具）。 */
    private String city;

    /** 高德 adcode。 */
    private String adcode;

    /** 耗时毫秒。 */
    private Integer durationMs;

    /** 入参/结果摘要正文，已截断，不含完整 Prompt 与密钥。 */
    private String detail;

    /** 写入时间。 */
    private LocalDateTime createTime;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getEventId() {
        return eventId;
    }

    public void setEventId(String eventId) {
        this.eventId = eventId;
    }

    public String getEventSource() {
        return eventSource;
    }

    public void setEventSource(String eventSource) {
        this.eventSource = eventSource;
    }

    public String getEventType() {
        return eventType;
    }

    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getRunId() {
        return runId;
    }

    public void setRunId(String runId) {
        this.runId = runId;
    }

    public String getTripId() {
        return tripId;
    }

    public void setTripId(String tripId) {
        this.tripId = tripId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Long getTraceId() {
        return traceId;
    }

    public void setTraceId(Long traceId) {
        this.traceId = traceId;
    }

    public Long getToolCallId() {
        return toolCallId;
    }

    public void setToolCallId(Long toolCallId) {
        this.toolCallId = toolCallId;
    }

    public String getRequestId() {
        return requestId;
    }

    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }

    public String getAgentName() {
        return agentName;
    }

    public void setAgentName(String agentName) {
        this.agentName = agentName;
    }

    public String getToolName() {
        return toolName;
    }

    public void setToolName(String toolName) {
        this.toolName = toolName;
    }

    public Integer getRound() {
        return round;
    }

    public void setRound(Integer round) {
        this.round = round;
    }

    public Long getSeq() {
        return seq;
    }

    public void setSeq(Long seq) {
        this.seq = seq;
    }

    public Integer getAttempt() {
        return attempt;
    }

    public void setAttempt(Integer attempt) {
        this.attempt = attempt;
    }

    public String getReasonCode() {
        return reasonCode;
    }

    public void setReasonCode(String reasonCode) {
        this.reasonCode = reasonCode;
    }

    public String getReasonText() {
        return reasonText;
    }

    public void setReasonText(String reasonText) {
        this.reasonText = reasonText;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public void setErrorCode(String errorCode) {
        this.errorCode = errorCode;
    }

    public String getSourceName() {
        return sourceName;
    }

    public void setSourceName(String sourceName) {
        this.sourceName = sourceName;
    }

    public String getFallbackAction() {
        return fallbackAction;
    }

    public void setFallbackAction(String fallbackAction) {
        this.fallbackAction = fallbackAction;
    }

    public String getCity() {
        return city;
    }

    public void setCity(String city) {
        this.city = city;
    }

    public String getAdcode() {
        return adcode;
    }

    public void setAdcode(String adcode) {
        this.adcode = adcode;
    }

    public Integer getDurationMs() {
        return durationMs;
    }

    public void setDurationMs(Integer durationMs) {
        this.durationMs = durationMs;
    }

    public String getDetail() {
        return detail;
    }

    public void setDetail(String detail) {
        this.detail = detail;
    }

    public LocalDateTime getCreateTime() {
        return createTime;
    }

    public void setCreateTime(LocalDateTime createTime) {
        this.createTime = createTime;
    }
}
