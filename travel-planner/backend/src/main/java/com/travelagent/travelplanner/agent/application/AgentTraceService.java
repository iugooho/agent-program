package com.travelagent.travelplanner.agent.application;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.travelagent.travelplanner.agent.infrastructure.persistence.AgentTraceMapper;
import com.travelagent.travelplanner.agent.infrastructure.persistence.AgentTraceRecord;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 把 Agent 事件落成 {@code agent_traces} 的一行。
 *
 * <p>幂等不靠内存 Set：表上有 {@code (run_id, agent_name, round)} 唯一键，
 * 重复事件插入会抛 {@link DuplicateKeyException}，这里吞掉当作"已经记过"。
 * 这样多实例部署、进程重启都不会写出两行。</p>
 *
 * <p>只认 {@code agent.result}：它有 status / digest / ms / reason 四个字段，
 * 正好对上表结构；{@code step.start} 缺结果信息，{@code step.end} 丢状态，都不如它完整。</p>
 */
@Service
public class AgentTraceService {

    private static final Logger log = LoggerFactory.getLogger(AgentTraceService.class);

    /** error_msg 列宽。 */
    private static final int MAX_ERROR_LEN = 512;

    /** output_digest 列宽（CHAR(16)）。 */
    private static final int MAX_DIGEST_LEN = 16;

    /** agent_name 列宽。 */
    private static final int MAX_AGENT_LEN = 64;

    private final AgentTraceMapper agentTraceMapper;

    /**
     * 构造服务。
     *
     * @param agentTraceMapper 轨迹表访问入口
     */
    public AgentTraceService(AgentTraceMapper agentTraceMapper) {
        this.agentTraceMapper = agentTraceMapper;
    }

    /**
     * 记录一个 Agent 的执行结果。
     *
     * @param tripId 行程标识
     * @param runId run 标识
     * @param event 事件载荷（{@code agent.result}）
     * @return true 表示新写入；false 表示重复事件或字段不全，已忽略
     */
    public boolean recordAgentResult(String tripId, String runId, Map<String, Object> event) {
        if (runId == null || runId.isBlank() || tripId == null || tripId.isBlank()) {
            log.warn("轨迹缺少 tripId/runId，跳过");
            return false;
        }
        String agent = text(event.get("agent"));
        if (agent.isBlank()) {
            log.warn("轨迹事件没有 agent 字段，跳过 run={}", runId);
            return false;
        }

        AgentTraceRecord record = new AgentTraceRecord();
        record.setRunId(runId);
        record.setTripId(tripId);
        record.setAgentName(cut(agent, MAX_AGENT_LEN));
        record.setRound(Math.max(1, intOf(event.get("round"), 1)));
        record.setStatus(cut(statusOf(event), 16));
        record.setDurationMs(Math.max(0, intOf(event.get("ms"), 0)));
        record.setOutputDigest(cut(text(event.get("digest")), MAX_DIGEST_LEN));
        // degraded 也算"没干净完成"，把原因留下，否则排查时只看到 status 看不出为什么
        record.setErrorMsg(cut(text(event.get("reason")), MAX_ERROR_LEN));

        try {
            agentTraceMapper.insert(record);
            return true;
        } catch (DuplicateKeyException duplicate) {
            log.debug("轨迹已存在，按唯一键幂等忽略 run={} agent={} round={}",
                    runId, record.getAgentName(), record.getRound());
            return false;
        }
    }

    /**
     * 查一个 run 的全部轨迹，按写入顺序返回。
     *
     * <p>只读接口，给调试台看"这次是哪个 Agent 慢了、哪个降级了"。
     * 按 {@code create_time, id} 排序：同一毫秒插入的多行靠自增主键定序，避免顺序抖动。</p>
     *
     * @param runId run 标识
     * @return 轨迹视图列表；run 不存在时为空列表
     */
    public List<AgentTraceView> listByRun(String runId) {
        if (runId == null || runId.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "runId 不能为空");
        }
        return agentTraceMapper.selectList(new QueryWrapper<AgentTraceRecord>()
                        .eq("run_id", runId)
                        .orderByAsc("create_time")
                        .orderByAsc("id"))
                .stream()
                .map(this::toView)
                .toList();
    }

    /**
     * 实体转视图，把 null 归一成空串。
     *
     * @param record 实体
     * @return 视图
     */
    private AgentTraceView toView(AgentTraceRecord record) {
        return new AgentTraceView(
                record.getAgentName(),
                record.getRound() == null ? 0 : record.getRound(),
                record.getStatus() == null ? "" : record.getStatus(),
                record.getDurationMs() == null ? 0 : record.getDurationMs(),
                record.getOutputDigest() == null ? "" : record.getOutputDigest(),
                record.getErrorMsg() == null ? "" : record.getErrorMsg(),
                record.getCreateTime());
    }

    /**
     * 状态取值：优先用事件里的 status，降级时按 degraded 兜底。
     *
     * @param event 事件载荷
     * @return 落库状态
     */
    private String statusOf(Map<String, Object> event) {
        String status = text(event.get("status"));
        if (!status.isBlank()) {
            return status;
        }
        return Boolean.TRUE.equals(event.get("degraded")) ? "degraded" : "ok";
    }

    /**
     * 安全取字符串：JSON 里可能是 null、数字或嵌套对象，统一转成文本。
     *
     * @param value 原值
     * @return 文本，null 转空串
     */
    private String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /**
     * 安全取整数：模型/事件里可能是字符串或浮点。
     *
     * @param value 原值
     * @param fallback 取不到时的默认值
     * @return 整数
     */
    private int intOf(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    /**
     * 按列宽截断，避免一次脏事件把整条 insert 打回。
     *
     * @param value 原文
     * @param max 列宽
     * @return 截断后的文本
     */
    private String cut(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    /**
     * 轨迹视图：调试台只需要这七个字段，别把整行实体扔出去。
     *
     * @param agentName Agent 名
     * @param round 轮次
     * @param status 状态
     * @param durationMs 耗时毫秒
     * @param outputDigest 输出摘要
     * @param errorMsg 错误或降级原因
     * @param createTime 写入时间
     */
    public record AgentTraceView(
            @JsonProperty("agentName") String agentName,
            @JsonProperty("round") int round,
            @JsonProperty("status") String status,
            @JsonProperty("durationMs") int durationMs,
            @JsonProperty("outputDigest") String outputDigest,
            @JsonProperty("errorMsg") String errorMsg,
            @JsonProperty("createTime") LocalDateTime createTime) {
    }
}
