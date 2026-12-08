package com.travelagent.travelplanner.agent.infrastructure.persistence;

import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * {@code agent_traces} 的一行：一个 Agent 在某一轮的一次执行记录。
 *
 * <p>表结构见 {@code db/migration/V17__agent_module.sql}，正文列由
 * {@code V24__agent_trace_output_text.sql} 补上，事件唯一标识与 seq/attempt 由
 * {@code V36__runtime_events_and_trace_seq.sql} 补上。V36 起唯一键改为 {@code event_id}，
 * 同一轮里连续多次工具调用（同 run/agent/round）靠不同 seq 各自留痕，不再互相吞掉；
 * 真正重复投递的同一帧由 event_id 唯一索引挡掉。</p>
 */
@TableName("agent_traces")
public class AgentTraceRecord {

    /** 主键，自增。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** run 标识。 */
    private String runId;

    /** 行程标识。 */
    private String tripId;

    /** 轨迹类型：{@code agent}（图节点）或 {@code tool}（一次工具调用）。 */
    private String kind;

    /** Agent 名，例如 {@code requirement} / {@code risk}；工具轨迹里存工具名。 */
    private String agentName;

    /** 轮次，从 1 开始。 */
    private Integer round;

    /** 执行状态：ok / degraded / failed。 */
    private String status;

    /** 耗时毫秒。 */
    private Integer durationMs;

    /** 输出摘要，用于比对两次运行是否产出了同样的东西。 */
    private String outputDigest;

    /** 输出正文摘要，调试台回放时看这一次到底产出了什么，最多 1000 字符。 */
    private String outputText;

    /** 错误或降级原因，最多 512 字符。 */
    private String errorMsg;

    /** 事件唯一标识（Python 帧为 runId:seq），重复投递靠它幂等。 */
    private String eventId;

    /** 事件在 run 内的单调序号，来自 Python EventSink，保证同轮多次调用各自留痕。 */
    private Long seq;

    /** 第几次尝试，同一工具重试时递增。 */
    private Integer attempt;

    /** 触发本次事件的 HTTP 请求 ID，可与 tool_calls / 日志串联。 */
    private String requestId;

    /** 结构化原因码，例如 AMAP_TIMEOUT / EMPTY_RESULT。 */
    private String reasonCode;

    /** 结构化错误码，外部数据源返回的错误码。 */
    private String errorCode;

    /** 写入时间：由数据库默认值填充，插入后不回读就不带值。 */
    private LocalDateTime createTime;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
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

    public String getKind() {
        return kind;
    }

    public void setKind(String kind) {
        this.kind = kind;
    }

    public String getAgentName() {
        return agentName;
    }

    public void setAgentName(String agentName) {
        this.agentName = agentName;
    }

    public Integer getRound() {
        return round;
    }

    public void setRound(Integer round) {
        this.round = round;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getDurationMs() {
        return durationMs;
    }

    public void setDurationMs(Integer durationMs) {
        this.durationMs = durationMs;
    }

    public String getOutputDigest() {
        return outputDigest;
    }

    public void setOutputDigest(String outputDigest) {
        this.outputDigest = outputDigest;
    }

    public String getOutputText() {
        return outputText;
    }

    public void setOutputText(String outputText) {
        this.outputText = outputText;
    }

    public String getErrorMsg() {
        return errorMsg;
    }
    public void setErrorMsg(String errorMsg) {
        this.errorMsg = errorMsg;
    }

    public String getEventId() {
        return eventId;
    }

    public void setEventId(String eventId) {
        this.eventId = eventId;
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

    public String getRequestId() {
        return requestId;
    }

    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }

    public String getReasonCode() {
        return reasonCode;
    }

    public void setReasonCode(String reasonCode) {
        this.reasonCode = reasonCode;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public void setErrorCode(String errorCode) {
        this.errorCode = errorCode;
    }

    public LocalDateTime getCreateTime() {
        return createTime;
    }

    public void setCreateTime(LocalDateTime createTime) {
        this.createTime = createTime;
    }
}
