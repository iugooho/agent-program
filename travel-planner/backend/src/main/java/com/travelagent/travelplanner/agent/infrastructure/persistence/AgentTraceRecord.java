package com.travelagent.travelplanner.agent.infrastructure.persistence;

import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * {@code agent_traces} 的一行：一个 Agent 在某一轮的一次执行记录。
 *
 * <p>表结构见 {@code db/migration/V17__agent_module.sql}，正文列由
 * {@code V21__agent_trace_output_text.sql} 补上。唯一键是
 * {@code (run_id, agent_name, round)}，所以同一 Agent 同一轮重复到达的事件不会写两行——
 * 幂等靠数据库约束，不靠 Java 内存去重。</p>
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

    public LocalDateTime getCreateTime() {
        return createTime;
    }

    public void setCreateTime(LocalDateTime createTime) {
        this.createTime = createTime;
    }
}
