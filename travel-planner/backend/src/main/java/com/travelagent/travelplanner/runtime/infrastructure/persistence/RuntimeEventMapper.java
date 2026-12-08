package com.travelagent.travelplanner.runtime.infrastructure.persistence;

import java.time.LocalDateTime;
import java.util.List;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.travelagent.travelplanner.runtime.domain.RuntimeEventModels.RuntimeAlertRow;
import com.travelagent.travelplanner.runtime.domain.RuntimeEventModels.RuntimeGroupRow;
import com.travelagent.travelplanner.runtime.domain.RuntimeEventModels.RuntimeRunSummary;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * {@code runtime_events} 的读写入口。
 *
 * <p>列表/计数/时间线走 MyBatis-Plus QueryWrapper；分组聚合与最近运行用注解 SQL，
 * 因为它们有 GROUP BY 和聚合列。{@code groupColumn} 由 Service 白名单校验后才拼进 SQL，
 * 不存在注入面。</p>
 */
@Mapper
public interface RuntimeEventMapper extends BaseMapper<RuntimeEventRecord> {

    /**
     * 按某个维度分组统计当前筛选条件下的事件。
     *
     * @param groupColumn 白名单列名（tool_name / reason_code / agent_name / event_source / status）
     * @param from 起始时间，可空
     * @param to 结束时间，可空
     * @param userId 用户 ID，可空
     * @param tripId 行程 ID，可空
     * @param runId run ID，可空
     * @param agentName Agent 名，可空
     * @param toolName 工具名，可空
     * @param status 状态，可空
     * @param eventType 事件类型，可空
     * @param eventSource 来源链路，可空
     * @param reasonCode 原因码，可空
     * @param degraded 是否只看降级，可空
     * @param keyword 关键字，可空
     * @return 分组行，按总量倒序
     */
    @Select("""
            <script>
            SELECT ${groupColumn} AS group_key,
                   COUNT(*) AS total_count,
                   SUM(CASE WHEN status = 'degraded' THEN 1 ELSE 0 END) AS degraded_count,
                   SUM(CASE WHEN status IN ('failed', 'timeout') THEN 1 ELSE 0 END) AS failed_count,
                   ROUND(AVG(duration_ms), 1) AS avg_duration_ms
            FROM runtime_events
            <where>
                <if test="from != null">AND create_time &gt;= #{from}</if>
                <if test="to != null">AND create_time &lt;= #{to}</if>
                <if test="userId != null">AND user_id = #{userId}</if>
                <if test="tripId != null and tripId != ''">AND trip_id = #{tripId}</if>
                <if test="runId != null and runId != ''">AND run_id = #{runId}</if>
                <if test="agentName != null and agentName != ''">AND agent_name = #{agentName}</if>
                <if test="toolName != null and toolName != ''">AND tool_name = #{toolName}</if>
                <if test="status != null and status != ''">AND status = #{status}</if>
                <if test="eventType != null and eventType != ''">AND event_type = #{eventType}</if>
                <if test="eventSource != null and eventSource != ''">AND event_source = #{eventSource}</if>
                <if test="reasonCode != null and reasonCode != ''">AND reason_code = #{reasonCode}</if>
                <if test="degraded != null and degraded == true">AND status = 'degraded'</if>
                <if test="keyword != null and keyword != ''">
                    AND (reason_text LIKE CONCAT('%', #{keyword}, '%')
                         OR error_code LIKE CONCAT('%', #{keyword}, '%')
                         OR tool_name LIKE CONCAT('%', #{keyword}, '%')
                         OR agent_name LIKE CONCAT('%', #{keyword}, '%')
                         OR run_id LIKE CONCAT('%', #{keyword}, '%')
                         OR trip_id LIKE CONCAT('%', #{keyword}, '%'))
                </if>
            </where>
            GROUP BY ${groupColumn}
            ORDER BY total_count DESC
            LIMIT 50
            </script>
            """)
    List<RuntimeGroupRow> selectGroups(
            @Param("groupColumn") String groupColumn,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to,
            @Param("userId") Long userId,
            @Param("tripId") String tripId,
            @Param("runId") String runId,
            @Param("agentName") String agentName,
            @Param("toolName") String toolName,
            @Param("status") String status,
            @Param("eventType") String eventType,
            @Param("eventSource") String eventSource,
            @Param("reasonCode") String reasonCode,
            @Param("degraded") Boolean degraded,
            @Param("keyword") String keyword);

    /**
     * 最近运行列表：按 run_id 聚合，供调试台“最近运行”选择。
     *
     * @param limit 最多返回条数
     * @param keyword runId/tripId 关键字，可空
     * @return 运行汇总，按最后事件时间倒序
     */
    @Select("""
            <script>
            SELECT run_id,
                   MAX(trip_id) AS trip_id,
                   MAX(user_id) AS user_id,
                   MIN(create_time) AS start_time,
                   MAX(create_time) AS last_time,
                   COUNT(*) AS event_count,
                   SUM(CASE WHEN status = 'degraded' THEN 1 ELSE 0 END) AS degraded_count,
                   SUM(CASE WHEN status IN ('failed', 'timeout') THEN 1 ELSE 0 END) AS failed_count
            FROM runtime_events
            WHERE run_id IS NOT NULL AND run_id &lt;&gt; ''
            <if test="keyword != null and keyword != ''">
                AND (run_id LIKE CONCAT('%', #{keyword}, '%')
                     OR trip_id LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            GROUP BY run_id
            ORDER BY last_time DESC
            LIMIT #{limit}
            </script>
            """)
    List<RuntimeRunSummary> selectRecentRuns(@Param("limit") int limit, @Param("keyword") String keyword);

    /**
     * 查询时间窗口内重复出现的工具异常，按工具和原因码聚合。
     *
     * @param since 起始时间
     * @param threshold 最少异常次数
     * @return 告警行
     */
    @Select("""
            SELECT tool_name,
                   COALESCE(reason_code, status) AS reason_code,
                   COUNT(*) AS abnormal_count,
                   SUM(CASE WHEN status = 'degraded' THEN 1 ELSE 0 END) AS degraded_count,
                   SUM(CASE WHEN status IN ('failed', 'timeout') THEN 1 ELSE 0 END) AS failed_count,
                   MAX(create_time) AS last_time
            FROM runtime_events
            WHERE create_time >= #{since}
              AND event_type = 'TOOL_CALL'
              AND status IN ('degraded', 'failed', 'timeout')
            GROUP BY tool_name, COALESCE(reason_code, status)
            HAVING COUNT(*) >= #{threshold}
            ORDER BY abnormal_count DESC, last_time DESC
            LIMIT 20
            """)
    List<RuntimeAlertRow> selectAlerts(
            @Param("since") LocalDateTime since,
            @Param("threshold") int threshold);
}
