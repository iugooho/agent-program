package com.travelagent.travelplanner.runtime.infrastructure.persistence;

import com.travelagent.travelplanner.runtime.domain.LogManageModels.ClientErrorLog;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.ClientErrorQuery;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.DayCount;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.LoginLog;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.LoginQuery;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.SuspiciousIp;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.TableStat;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 日志管理的两个台账查询：登录日志（auth_security_event）与错误日志（client_errors）。
 *
 * <p>两张表的写入方各自独立，这里只读。列顺序必须与 record 的构造参数顺序一致：
 * MyBatis 按列序装配 record，顺序错了不会报错，只会把字段串到别的属性上。</p>
 */
@Mapper
public interface LogManageMapper {

    /**
     * 分页查询登录日志。
     *
     * @param query 规范化查询条件
     * @param limit 每页条数
     * @param offset 偏移量
     * @return 事件行
     */
    @Select("""
            <script>
            SELECT e.id, e.user_id AS userId, u.username AS username,
                   e.event_type AS eventType, e.description, e.client_ip AS clientIp,
                   e.user_agent AS userAgent, e.create_time AS createTime
            FROM auth_security_event e
            LEFT JOIN users u ON u.id = e.user_id
            WHERE 1 = 1
            <if test="query.eventType != null and query.eventType != ''">
                AND e.event_type = #{query.eventType}
            </if>
            <if test="query.keyword != null and query.keyword != ''">
                AND (u.username LIKE CONCAT('%', #{query.keyword}, '%')
                     OR e.client_ip LIKE CONCAT('%', #{query.keyword}, '%')
                     OR e.description LIKE CONCAT('%', #{query.keyword}, '%'))
            </if>
            <if test="query.from != null">
                AND e.create_time &gt;= #{query.from}
            </if>
            <if test="query.to != null">
                AND e.create_time &lt;= #{query.to}
            </if>
            ORDER BY e.id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<LoginLog> findLoginLogs(@Param("query") LoginQuery query,
            @Param("limit") int limit, @Param("offset") int offset);

    /**
     * 统计登录日志条数。
     *
     * @param query 规范化查询条件
     * @return 总条数
     */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM auth_security_event e
            LEFT JOIN users u ON u.id = e.user_id
            WHERE 1 = 1
            <if test="query.eventType != null and query.eventType != ''">
                AND e.event_type = #{query.eventType}
            </if>
            <if test="query.keyword != null and query.keyword != ''">
                AND (u.username LIKE CONCAT('%', #{query.keyword}, '%')
                     OR e.client_ip LIKE CONCAT('%', #{query.keyword}, '%')
                     OR e.description LIKE CONCAT('%', #{query.keyword}, '%'))
            </if>
            <if test="query.from != null">
                AND e.create_time &gt;= #{query.from}
            </if>
            <if test="query.to != null">
                AND e.create_time &lt;= #{query.to}
            </if>
            </script>
            """)
    long countLoginLogs(@Param("query") LoginQuery query);

    /**
     * 分页查询错误日志。
     *
     * @param query 规范化查询条件
     * @param limit 每页条数
     * @param offset 偏移量
     * @return 错误行
     */
    @Select("""
            <script>
            SELECT c.id, c.user_id AS userId, u.username AS username, c.kind, c.message,
                   c.source, c.route, c.stack, c.client_time AS clientTime,
                   c.create_time AS createTime
            FROM client_errors c
            LEFT JOIN users u ON u.id = c.user_id
            WHERE 1 = 1
            <if test="query.kind != null and query.kind != ''">
                AND c.kind = #{query.kind}
            </if>
            <if test="query.keyword != null and query.keyword != ''">
                AND (c.message LIKE CONCAT('%', #{query.keyword}, '%')
                     OR c.route LIKE CONCAT('%', #{query.keyword}, '%')
                     OR c.source LIKE CONCAT('%', #{query.keyword}, '%'))
            </if>
            <if test="query.from != null">
                AND c.create_time &gt;= #{query.from}
            </if>
            <if test="query.to != null">
                AND c.create_time &lt;= #{query.to}
            </if>
            ORDER BY c.id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<ClientErrorLog> findClientErrors(@Param("query") ClientErrorQuery query,
            @Param("limit") int limit, @Param("offset") int offset);

    /**
     * 统计错误日志条数。
     *
     * @param query 规范化查询条件
     * @return 总条数
     */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM client_errors c
            LEFT JOIN users u ON u.id = c.user_id
            WHERE 1 = 1
            <if test="query.kind != null and query.kind != ''">
                AND c.kind = #{query.kind}
            </if>
            <if test="query.keyword != null and query.keyword != ''">
                AND (c.message LIKE CONCAT('%', #{query.keyword}, '%')
                     OR c.route LIKE CONCAT('%', #{query.keyword}, '%')
                     OR c.source LIKE CONCAT('%', #{query.keyword}, '%'))
            </if>
            <if test="query.from != null">
                AND c.create_time &gt;= #{query.from}
            </if>
            <if test="query.to != null">
                AND c.create_time &lt;= #{query.to}
            </if>
            </script>
            """)
    long countClientErrors(@Param("query") ClientErrorQuery query);

    /**
     * 操作日志计数：总量、今日增量、今日失败量（4xx/5xx）。
     *
     * @param today 今日零点
     * @return 计数行
     */
    @Select("""
            SELECT COUNT(*) AS total,
                   COUNT(CASE WHEN create_time >= #{today} THEN 1 END) AS today,
                   COUNT(CASE WHEN create_time >= #{today} AND status_code >= 400 THEN 1 END) AS todayIssues
            FROM admin_audit_log
            """)
    TableStat auditStat(@Param("today") LocalDateTime today);

    /**
     * 登录日志计数：今日失败量只算失败类事件。
     *
     * @param today 今日零点
     * @return 计数行
     */
    @Select("""
            SELECT COUNT(*) AS total,
                   COUNT(CASE WHEN create_time >= #{today} THEN 1 END) AS today,
                   COUNT(CASE WHEN create_time >= #{today}
                              AND event_type IN ('LOGIN_FAILED', 'CAPTCHA_FAILED') THEN 1 END) AS todayIssues
            FROM auth_security_event
            """)
    TableStat loginStat(@Param("today") LocalDateTime today);

    /**
     * 运行日志计数：今日异常量含 failed 与 timeout，降级不算异常。
     *
     * @param today 今日零点
     * @return 计数行
     */
    @Select("""
            SELECT COUNT(*) AS total,
                   COUNT(CASE WHEN create_time >= #{today} THEN 1 END) AS today,
                   COUNT(CASE WHEN create_time >= #{today}
                              AND status IN ('failed', 'timeout') THEN 1 END) AS todayIssues
            FROM runtime_events
            """)
    TableStat runtimeStat(@Param("today") LocalDateTime today);

    /**
     * 前端错误计数：每一行都是异常，今日异常量等于今日总量。
     *
     * @param today 今日零点
     * @return 计数行
     */
    @Select("""
            SELECT COUNT(*) AS total,
                   COUNT(CASE WHEN create_time >= #{today} THEN 1 END) AS today,
                   COUNT(CASE WHEN create_time >= #{today} THEN 1 END) AS todayIssues
            FROM client_errors
            """)
    TableStat errorStat(@Param("today") LocalDateTime today);

    /**
     * 操作日志按天计数。
     *
     * @param since 起始时间
     * @return 每天一行
     */
    @Select("""
            SELECT CAST(create_time AS CHAR(10)) AS day_key, COUNT(*) AS total_count
            FROM admin_audit_log
            WHERE create_time >= #{since}
            GROUP BY day_key
            ORDER BY day_key
            """)
    List<DayCount> auditTrend(@Param("since") LocalDateTime since);

    /**
     * 登录日志按天计数。
     *
     * @param since 起始时间
     * @return 每天一行
     */
    @Select("""
            SELECT CAST(create_time AS CHAR(10)) AS day_key, COUNT(*) AS total_count
            FROM auth_security_event
            WHERE create_time >= #{since}
            GROUP BY day_key
            ORDER BY day_key
            """)
    List<DayCount> loginTrend(@Param("since") LocalDateTime since);

    /**
     * 运行日志按天计数。
     *
     * @param since 起始时间
     * @return 每天一行
     */
    @Select("""
            SELECT CAST(create_time AS CHAR(10)) AS day_key, COUNT(*) AS total_count
            FROM runtime_events
            WHERE create_time >= #{since}
            GROUP BY day_key
            ORDER BY day_key
            """)
    List<DayCount> runtimeTrend(@Param("since") LocalDateTime since);

    /**
     * 前端错误按天计数。
     *
     * @param since 起始时间
     * @return 每天一行
     */
    @Select("""
            SELECT CAST(create_time AS CHAR(10)) AS day_key, COUNT(*) AS total_count
            FROM client_errors
            WHERE create_time >= #{since}
            GROUP BY day_key
            ORDER BY day_key
            """)
    List<DayCount> errorTrend(@Param("since") LocalDateTime since);

    /**
     * 可疑登录来源：窗口内失败次数达到阈值的 IP。
     *
     * <p>只针对失败类事件（登录失败、人机验证失败），成功登录不计入，
     * 否则正常用户的连续操作也会被算成爆破。</p>
     *
     * @param since     窗口起点
     * @param threshold 失败次数阈值
     * @param limit     最多返回多少个 IP
     * @return 可疑 IP 列表
     */
    @Select("""
            SELECT e.client_ip AS clientIp,
                   COUNT(*) AS failureCount,
                   MIN(e.create_time) AS firstTime,
                   MAX(e.create_time) AS lastTime,
                   LEFT(GROUP_CONCAT(DISTINCT u.username SEPARATOR ','), 120) AS accounts
            FROM auth_security_event e
            LEFT JOIN users u ON u.id = e.user_id
            WHERE e.event_type IN ('LOGIN_FAILED', 'CAPTCHA_FAILED')
              AND e.client_ip IS NOT NULL
              AND e.client_ip <> ''
              AND e.create_time >= #{since}
            GROUP BY e.client_ip
            HAVING COUNT(*) >= #{threshold}
            ORDER BY COUNT(*) DESC, lastTime DESC
            LIMIT #{limit}
            """)
    List<SuspiciousIp> findSuspiciousIps(@Param("since") LocalDateTime since,
            @Param("threshold") int threshold, @Param("limit") int limit);
}
