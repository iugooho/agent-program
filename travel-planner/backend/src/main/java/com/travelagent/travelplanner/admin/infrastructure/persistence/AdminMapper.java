package com.travelagent.travelplanner.admin.infrastructure.persistence;

import com.travelagent.travelplanner.admin.application.AdminAuditService.AuditQuery;
import com.travelagent.travelplanner.admin.domain.AdminModels.AdminTrip;
import com.travelagent.travelplanner.admin.domain.AdminModels.AdminTripDetail;
import com.travelagent.travelplanner.admin.domain.AdminModels.AdminUser;
import com.travelagent.travelplanner.admin.domain.AdminModels.AuditLog;
import com.travelagent.travelplanner.admin.domain.AdminModels.AuditOverview;
import com.travelagent.travelplanner.admin.domain.AdminModels.ReviewRecord;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 企业后台的用户、操作日志与审核记录查询。 */
@Mapper
public interface AdminMapper {

    /**
     * 分页查询后台用户。
     *
     * @param keyword 账号 / 邮箱 / 昵称关键字，可为空
     * @param status 状态过滤，可为空
     * @param emailHash 邮箱等值查找指纹（加密开启时由关键字计算），可为空
     * @param limit 每页条数
     * @param offset 偏移量
     * @return 用户行
     */
    @Select("""
            <script>
            SELECT id, username, nickname, email,
                   (SELECT GROUP_CONCAT(r.code ORDER BY r.code)
                      FROM sys_user_role ur
                      JOIN sys_role r ON r.id = ur.role_id
                     WHERE ur.user_id = users.id) AS role,
                   status,
                   create_time AS createTime, last_login_time AS lastLoginTime
            FROM users
            WHERE status &lt;&gt; 'DELETED'
            <if test="keyword != null and keyword != ''">
                AND (username LIKE CONCAT('%', #{keyword}, '%')
                     OR email LIKE CONCAT('%', #{keyword}, '%')
                     <if test="emailHash != null and emailHash != ''">
                         OR email_hash = #{emailHash}
                     </if>
                     OR nickname LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            <if test="status != null and status != ''">
                AND status = #{status}
            </if>
            ORDER BY id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<AdminUser> findUsers(
            @Param("keyword") String keyword,
            @Param("status") String status,
            @Param("emailHash") String emailHash,
            @Param("limit") int limit,
            @Param("offset") int offset);

    /**
     * 统计后台用户总数。
     *
     * @param keyword 关键字，可为空
     * @param status 状态过滤，可为空
     * @param emailHash 邮箱等值查找指纹（加密开启时由关键字计算），可为空
     * @return 总条数
     */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM users
            WHERE status &lt;&gt; 'DELETED'
            <if test="keyword != null and keyword != ''">
                AND (username LIKE CONCAT('%', #{keyword}, '%')
                     OR email LIKE CONCAT('%', #{keyword}, '%')
                     <if test="emailHash != null and emailHash != ''">
                         OR email_hash = #{emailHash}
                     </if>
                     OR nickname LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            <if test="status != null and status != ''">
                AND status = #{status}
            </if>
            </script>
            """)
    long countUsers(
            @Param("keyword") String keyword,
            @Param("status") String status,
            @Param("emailHash") String emailHash);

    /**
     * 按主键查询用户。
     *
     * @param userId 用户主键
     * @return 用户行，不存在时为 null
     */
    @Select("""
            SELECT id, username, nickname, email,
                   (SELECT GROUP_CONCAT(r.code ORDER BY r.code)
                      FROM sys_user_role ur
                      JOIN sys_role r ON r.id = ur.role_id
                     WHERE ur.user_id = users.id) AS role,
                   status,
                   create_time AS createTime, last_login_time AS lastLoginTime
            FROM users
            WHERE id = #{userId}
            """)
    AdminUser findUserById(@Param("userId") long userId);

    /**
     * 更新账号状态。
     *
     * @param userId 用户主键
     * @param status 目标状态
     * @return 受影响行数
     */
    @Update("""
            UPDATE users
            SET status = #{status}, update_time = CURRENT_TIMESTAMP(6)
            WHERE id = #{userId} AND status &lt;&gt; 'DELETED'
            """)
    int updateUserStatus(@Param("userId") long userId, @Param("status") String status);

    /**
     * 写入一条管理员操作日志。
     *
     * @param log 日志内容
     * @return 受影响行数
     */
    @Insert("""
            INSERT INTO admin_audit_log (actor_id, actor_name, actor_role, action, target_type, target_id,
                                         detail, http_method, path, status_code, client_ip)
            VALUES (#{log.actorId}, #{log.actorName}, #{log.actorRole}, #{log.action}, #{log.targetType},
                    #{log.targetId}, #{log.detail}, #{log.httpMethod}, #{log.path},
                    #{log.statusCode}, #{log.clientIp})
            """)
    int insertAuditLog(@Param("log") AuditLog log);

    /**
     * 按主键查询审计日志。
     *
     * @param id 日志主键
     * @return 日志行，不存在时为 null
     */
    @Select("""
            SELECT id, actor_id AS actorId, actor_name AS actorName, actor_role AS actorRole,
                   action, target_type AS targetType, target_id AS targetId, detail,
                   http_method AS httpMethod, path, status_code AS statusCode, client_ip AS clientIp,
                   create_time AS createTime
            FROM admin_audit_log
            WHERE id = #{id}
            """)
    AuditLog findAuditLogById(@Param("id") long id);

    /**
     * 分页查询操作日志。
     *
     * @param query 规范化查询条件
     * @param limit 每页条数
     * @param offset 偏移量
     * @return 日志行
     */
    @Select("""
            <script>
            SELECT id, actor_id AS actorId, actor_name AS actorName, actor_role AS actorRole,
                   action, target_type AS targetType, target_id AS targetId, detail,
                   http_method AS httpMethod, path, status_code AS statusCode, client_ip AS clientIp,
                   create_time AS createTime
            FROM admin_audit_log
            WHERE 1 = 1
            <if test="query.actor != null and query.actor != ''">
                AND actor_name LIKE CONCAT('%', #{query.actor}, '%')
            </if>
            <if test="query.action != null and query.action != ''">
                AND action LIKE CONCAT('%', #{query.action}, '%')
            </if>
            <if test="query.path != null and query.path != ''">
                AND path LIKE CONCAT('%', #{query.path}, '%')
            </if>
            <if test="query.targetType != null and query.targetType != ''">
                AND target_type = #{query.targetType}
            </if>
            <if test="query.statusCode != null">
                AND status_code = #{query.statusCode}
            </if>
            <if test="query.from != null">
                AND create_time &gt;= #{query.from}
            </if>
            <if test="query.to != null">
                AND create_time &lt;= #{query.to}
            </if>
            ORDER BY id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<AuditLog> findAuditLogs(@Param("query") AuditQuery query,
            @Param("limit") int limit, @Param("offset") int offset);

    /**
     * 统计操作日志条数。
     *
     * @param query 规范化查询条件
     * @return 总条数
     */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM admin_audit_log
            WHERE 1 = 1
            <if test="query.actor != null and query.actor != ''">
                AND actor_name LIKE CONCAT('%', #{query.actor}, '%')
            </if>
            <if test="query.action != null and query.action != ''">
                AND action LIKE CONCAT('%', #{query.action}, '%')
            </if>
            <if test="query.path != null and query.path != ''">
                AND path LIKE CONCAT('%', #{query.path}, '%')
            </if>
            <if test="query.targetType != null and query.targetType != ''">
                AND target_type = #{query.targetType}
            </if>
            <if test="query.statusCode != null">
                AND status_code = #{query.statusCode}
            </if>
            <if test="query.from != null">
                AND create_time &gt;= #{query.from}
            </if>
            <if test="query.to != null">
                AND create_time &lt;= #{query.to}
            </if>
            </script>
            """)
    long countAuditLogs(@Param("query") AuditQuery query);

    /**
     * 统计当前筛选条件下的审计概览。
     *
     * @param query 规范化查询条件
     * @return 概览统计
     */
    @Select("""
            <script>
            SELECT
                COUNT(*) AS total,
                COALESCE(SUM(CASE WHEN status_code &gt;= 200 AND status_code &lt; 300 THEN 1 ELSE 0 END), 0)
                    AS successCount,
                COALESCE(SUM(CASE WHEN status_code &gt;= 400 AND status_code &lt; 500 THEN 1 ELSE 0 END), 0)
                    AS clientErrorCount,
                COALESCE(SUM(CASE WHEN status_code &gt;= 500 THEN 1 ELSE 0 END), 0)
                    AS serverErrorCount,
                COUNT(DISTINCT actor_id) AS distinctActors
            FROM admin_audit_log
            WHERE 1 = 1
            <if test="query.actor != null and query.actor != ''">
                AND actor_name LIKE CONCAT('%', #{query.actor}, '%')
            </if>
            <if test="query.action != null and query.action != ''">
                AND action LIKE CONCAT('%', #{query.action}, '%')
            </if>
            <if test="query.path != null and query.path != ''">
                AND path LIKE CONCAT('%', #{query.path}, '%')
            </if>
            <if test="query.targetType != null and query.targetType != ''">
                AND target_type = #{query.targetType}
            </if>
            <if test="query.statusCode != null">
                AND status_code = #{query.statusCode}
            </if>
            <if test="query.from != null">
                AND create_time &gt;= #{query.from}
            </if>
            <if test="query.to != null">
                AND create_time &lt;= #{query.to}
            </if>
            </script>
            """)
    AuditOverview auditOverview(@Param("query") AuditQuery query);

    /**
     * 分页查询审核记录。
     *
     * @param status 状态过滤，可为空
     * @param targetType 对象类型过滤，可为空
     * @param limit 每页条数
     * @param offset 偏移量
     * @return 审核记录
     */
    @Select("""
            <script>
            SELECT id, target_type AS targetType, target_id AS targetId, title, summary, status,
                   submitter_id AS submitterId, submitter_name AS submitterName,
                   reviewer_id AS reviewerId, reviewer_name AS reviewerName,
                   review_comment AS reviewComment, submit_time AS submitTime,
                   review_time AS reviewTime
            FROM admin_review_record
            WHERE 1 = 1
            <if test="status != null and status != ''">
                AND status = #{status}
            </if>
            <if test="targetType != null and targetType != ''">
                AND target_type = #{targetType}
            </if>
            ORDER BY id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<ReviewRecord> findReviews(
            @Param("status") String status,
            @Param("targetType") String targetType,
            @Param("limit") int limit,
            @Param("offset") int offset);

    /**
     * 统计审核记录条数。
     *
     * @param status 状态过滤，可为空
     * @param targetType 对象类型过滤，可为空
     * @return 总条数
     */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM admin_review_record
            WHERE 1 = 1
            <if test="status != null and status != ''">
                AND status = #{status}
            </if>
            <if test="targetType != null and targetType != ''">
                AND target_type = #{targetType}
            </if>
            </script>
            """)
    long countReviews(@Param("status") String status, @Param("targetType") String targetType);

    /**
     * 按主键查询审核记录。
     *
     * @param reviewId 主键
     * @return 审核记录，不存在时为 null
     */
    @Select("""
            SELECT id, target_type AS targetType, target_id AS targetId, title, summary, status,
                   submitter_id AS submitterId, submitter_name AS submitterName,
                   reviewer_id AS reviewerId, reviewer_name AS reviewerName,
                   review_comment AS reviewComment, submit_time AS submitTime,
                   review_time AS reviewTime
            FROM admin_review_record
            WHERE id = #{reviewId}
            """)
    ReviewRecord findReviewById(@Param("reviewId") long reviewId);

    /**
     * 新增一条待审记录。
     *
     * @param record 记录内容
     * @return 受影响行数
     */
    @Insert("""
            INSERT INTO admin_review_record (target_type, target_id, title, summary, status,
                                            submitter_id, submitter_name)
            VALUES (#{record.targetType}, #{record.targetId}, #{record.title}, #{record.summary},
                    'PENDING', #{record.submitterId}, #{record.submitterName})
            """)
    int insertReview(@Param("record") ReviewRecord record);

    /**
     * 审核：只有待审状态的记录可以被处理，避免并发下重复决策。
     *
     * @param reviewId 记录主键
     * @param status 目标状态
     * @param reviewerId 审核人主键
     * @param reviewerName 审核人账号
     * @param comment 审核意见
     * @return 受影响行数，0 表示已被他人处理或不存在
     */
    @Update("""
            UPDATE admin_review_record
            SET status = #{status}, reviewer_id = #{reviewerId}, reviewer_name = #{reviewerName},
                review_comment = #{comment}, review_time = CURRENT_TIMESTAMP(6)
            WHERE id = #{reviewId} AND status = 'PENDING'
            """)
    int decideReview(
            @Param("reviewId") long reviewId,
            @Param("status") String status,
            @Param("reviewerId") long reviewerId,
            @Param("reviewerName") String reviewerName,
            @Param("comment") String comment);

    /**
     * 读取当前事务连接最后一次插入生成的主键。
     *
     * @return 自增主键
     */
    @Select("SELECT LAST_INSERT_ID()")
    long lastInsertId();

    /**
     * 分页查询全站行程。
     *
     * <p>列表只带报文字符数（CHAR_LENGTH），不把 LONGTEXT 拉进列表响应。</p>
     *
     * @param keyword 所属用户账号关键字，可为空
     * @param mode 生成模式过滤，可为空
     * @param limit 每页条数
     * @param offset 偏移量
     * @return 行程行
     */
    @Select("""
            <script>
            SELECT p.id, p.owner_id AS ownerId, u.username AS ownerName, p.mode,
                   CHAR_LENGTH(p.itinerary_payload) AS payloadSize,
                   p.create_time AS createTime, p.update_time AS updateTime
            FROM travel_plan p
            JOIN users u ON u.id = p.owner_id
            <where>
                <if test="keyword != null and keyword != ''">
                    AND u.username LIKE CONCAT('%', #{keyword}, '%')
                </if>
                <if test="mode != null and mode != ''">
                    AND p.mode = #{mode}
                </if>
            </where>
            ORDER BY p.create_time DESC, p.id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<AdminTrip> findTrips(
            @Param("keyword") String keyword,
            @Param("mode") String mode,
            @Param("limit") int limit,
            @Param("offset") int offset);

    /**
     * 统计全站行程条数。
     *
     * @param keyword 所属用户账号关键字，可为空
     * @param mode 生成模式过滤，可为空
     * @return 总条数
     */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM travel_plan p
            JOIN users u ON u.id = p.owner_id
            <where>
                <if test="keyword != null and keyword != ''">
                    AND u.username LIKE CONCAT('%', #{keyword}, '%')
                </if>
                <if test="mode != null and mode != ''">
                    AND p.mode = #{mode}
                </if>
            </where>
            </script>
            """)
    long countTrips(@Param("keyword") String keyword, @Param("mode") String mode);

    /**
     * 读取单个行程的完整报文。
     *
     * @param tripId 行程主键
     * @return 行程详情，不存在时返回 null
     */
    @Select("""
            SELECT p.id, p.owner_id AS ownerId, u.username AS ownerName, p.mode,
                   p.department_id AS departmentId,
                   p.request_payload AS requestPayload, p.itinerary_payload AS itineraryPayload,
                   p.create_time AS createTime, p.update_time AS updateTime
            FROM travel_plan p
            JOIN users u ON u.id = p.owner_id
            WHERE p.id = #{tripId}
            """)
    AdminTripDetail findTrip(@Param("tripId") long tripId);
}
