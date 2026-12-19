package com.travelagent.travelplanner.profile.infrastructure.persistence;

import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 后台用户画像查询：账号信息 + 行为计数。
 *
 * <p>只读。画像本身仍由 {@code user_interest_features} 实时聚合，
 * 这里补的是「有哪些用户值得看」——按行为量排序，没埋点的用户沉到底部。</p>
 */
@Mapper
public interface AdminPortraitMapper {

    /**
     * 分页查询有画像的用户。
     *
     * @param keyword 账号 / 昵称 / 邮箱关键字，可为空
     * @param since 近 7 天统计的起点
     * @param emailHash 邮箱等值查找指纹（加密开启时由关键字计算），可为空
     * @param limit 条数
     * @param offset 偏移
     * @return 用户行，按累计行为数倒序
     */
    @Select("""
            <script>
            SELECT u.id AS userId,
                   u.username,
                   u.nickname,
                   u.avatar_url AS avatarUrl,
                   (SELECT COUNT(*) FROM user_events e WHERE e.user_id = u.id) AS eventCount,
                   (SELECT COUNT(*) FROM user_events e
                     WHERE e.user_id = u.id AND e.create_time &gt;= #{since}) AS recent7dCount,
                   (SELECT MAX(e.create_time) FROM user_events e WHERE e.user_id = u.id) AS lastEventAt
            FROM users u
            WHERE u.status &lt;&gt; 'DELETED'
            <if test="keyword != null and keyword != ''">
                AND (u.username LIKE CONCAT('%', #{keyword}, '%')
                     OR u.nickname LIKE CONCAT('%', #{keyword}, '%')
                     <if test="emailHash != null and emailHash != ''">
                         OR u.email_hash = #{emailHash}
                     </if>
                     OR u.email LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            ORDER BY eventCount DESC, u.id ASC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<PortraitUserRow> pageUsers(
            @Param("keyword") String keyword,
            @Param("since") LocalDateTime since,
            @Param("emailHash") String emailHash,
            @Param("limit") int limit,
            @Param("offset") int offset);

    /**
     * 统计用户总数。
     *
     * @param keyword 关键字，可为空
     * @param emailHash 邮箱等值查找指纹（加密开启时由关键字计算），可为空
     * @return 总数
     */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM users u
            WHERE u.status &lt;&gt; 'DELETED'
            <if test="keyword != null and keyword != ''">
                AND (u.username LIKE CONCAT('%', #{keyword}, '%')
                     OR u.nickname LIKE CONCAT('%', #{keyword}, '%')
                     <if test="emailHash != null and emailHash != ''">
                         OR u.email_hash = #{emailHash}
                     </if>
                     OR u.email LIKE CONCAT('%', #{keyword}, '%'))
            </if>
            </script>
            """)
    long countUsers(@Param("keyword") String keyword, @Param("emailHash") String emailHash);

    /**
     * 按主键查一个用户的画像基础信息。
     *
     * @param userId 用户主键
     * @param since 近 7 天统计的起点
     * @return 用户行，不存在时为 null
     */
    @Select("""
            SELECT u.id AS userId,
                   u.username,
                   u.nickname,
                   u.avatar_url AS avatarUrl,
                   (SELECT COUNT(*) FROM user_events e WHERE e.user_id = u.id) AS eventCount,
                   (SELECT COUNT(*) FROM user_events e
                     WHERE e.user_id = u.id AND e.create_time >= #{since}) AS recent7dCount,
                   (SELECT MAX(e.create_time) FROM user_events e WHERE e.user_id = u.id) AS lastEventAt
            FROM users u
            WHERE u.id = #{userId} AND u.status <> 'DELETED'
            """)
    PortraitUserRow findUser(@Param("userId") long userId, @Param("since") LocalDateTime since);
}
