package com.travelagent.travelplanner.agent.infrastructure.persistence;

import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 规划会话 Mapper：conversations 表里 {@code trip_id} 非空的那部分。
 *
 * <p>规划页的"会话历史"只关心带行程的会话，所以这里单独出 SQL，不去改聊天模块
 * 已有的会话列表查询（那边 join 的是 {@code trip_requests}，是另一条规划通道）。</p>
 */
@Mapper
public interface PlanningSessionMapper {

    /**
     * 新建一个规划会话，回填主键。
     *
     * @param insert 插入参数
     * @return 插入行数
     */
    @Insert("""
            INSERT INTO conversations (user_id, title, thread_id, trip_id, last_message_time, update_time)
            VALUES (#{userId}, #{title}, #{threadId}, #{tripId}, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertPlanning(PlanningSessionInsert insert);

    /**
     * 按线程号查会话：一次规划对话从头到尾只有一个线程号。
     *
     * @param userId 用户主键
     * @param threadId 线程号（前端 conversationId）
     * @return 会话行，没有则为 null
     */
    @Select("""
            SELECT c.id, c.title, c.thread_id AS threadId, c.trip_id AS tripId, c.latest_run_id AS latestRunId,
                   c.last_message_time AS lastMessageTime, c.create_time AS createTime,
                   (SELECT COUNT(*) FROM messages m WHERE m.conversation_id = c.id) AS messageCount,
                   (SELECT m2.content FROM messages m2
                    WHERE m2.conversation_id = c.id
                    ORDER BY m2.id DESC LIMIT 1) AS lastMessagePreview
            FROM conversations c
            WHERE c.user_id = #{userId}
              AND c.thread_id = #{threadId}
              AND c.status != 'DELETED'
            ORDER BY c.id DESC
            LIMIT 1
            """)
    PlanningSessionRow findByThread(
            @Param("userId") long userId,
            @Param("threadId") String threadId);

    /**
     * 把会话指向最新一轮的行程（每轮 generate 都会换 tripId）。
     *
     * @param conversationId 会话主键
     * @param tripId 行程标识
     * @return 更新行数
     */
    @Update("""
            UPDATE conversations
            SET trip_id = #{tripId}
            WHERE id = #{conversationId}
            """)
    int bindTrip(
            @Param("conversationId") long conversationId,
            @Param("tripId") String tripId);

    /**
     * 按用户与行程查会话。
     *
     * @param userId 用户主键
     * @param tripId 行程标识
     * @return 会话行，没有则为 null
     */
    @Select("""
            SELECT c.id, c.title, c.thread_id AS threadId, c.trip_id AS tripId, c.latest_run_id AS latestRunId,
                   c.last_message_time AS lastMessageTime, c.create_time AS createTime,
                   (SELECT COUNT(*) FROM messages m WHERE m.conversation_id = c.id) AS messageCount,
                   (SELECT m2.content FROM messages m2
                    WHERE m2.conversation_id = c.id
                    ORDER BY m2.id DESC LIMIT 1) AS lastMessagePreview
            FROM conversations c
            WHERE c.user_id = #{userId}
              AND c.trip_id = #{tripId}
              AND c.status != 'DELETED'
            ORDER BY c.id DESC
            LIMIT 1
            """)
    PlanningSessionRow findByTrip(
            @Param("userId") long userId,
            @Param("tripId") String tripId);

    /**
     * 按用户列出规划会话，最近消息时间倒序。
     *
     * @param userId 用户主键
     * @param limit 每页条数
     * @param offset 偏移量
     * @return 会话行
     */
    @Select("""
            SELECT c.id, c.title, c.thread_id AS threadId, c.trip_id AS tripId, c.latest_run_id AS latestRunId,
                   c.last_message_time AS lastMessageTime, c.create_time AS createTime,
                   (SELECT COUNT(*) FROM messages m WHERE m.conversation_id = c.id) AS messageCount,
                   (SELECT m2.content FROM messages m2
                    WHERE m2.conversation_id = c.id
                    ORDER BY m2.id DESC LIMIT 1) AS lastMessagePreview
            FROM conversations c
            WHERE c.user_id = #{userId}
              AND c.thread_id IS NOT NULL
              AND c.status != 'DELETED'
            ORDER BY COALESCE(c.last_message_time, c.create_time) DESC, c.id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<PlanningSessionRow> listByUser(
            @Param("userId") long userId,
            @Param("limit") int limit,
            @Param("offset") int offset);

    /**
     * 只按行程查会话主键，供事件流收尾时回写消息（那里拿不到当前用户）。
     *
     * @param tripId 行程标识
     * @return 会话主键，没有则为 null
     */
    @Select("""
            SELECT c.id
            FROM conversations c
            WHERE c.trip_id = #{tripId}
              AND c.status != 'DELETED'
            ORDER BY c.id DESC
            LIMIT 1
            """)
    Long findConversationIdByTrip(@Param("tripId") String tripId);

    /**
     * 记录最近一次 run，重进会话时据此取回成稿。
     *
     * @param conversationId 会话主键
     * @param runId run 标识
     * @return 更新行数
     */
    @Update("""
            UPDATE conversations
            SET latest_run_id = #{runId}
            WHERE id = #{conversationId}
            """)
    int updateLatestRun(
            @Param("conversationId") long conversationId,
            @Param("runId") String runId);

    /**
     * 按行程（不分用户）记录最近一次 run。
     *
     * @param tripId 行程标识
     * @param runId run 标识
     * @return 更新行数
     */
    @Update("""
            UPDATE conversations
            SET latest_run_id = #{runId}
            WHERE trip_id = #{tripId}
              AND status != 'DELETED'
            """)
    int updateLatestRunByTrip(
            @Param("tripId") String tripId,
            @Param("runId") String runId);

    /**
     * 刷新最近消息时间，让会话列表按活跃度排序。
     *
     * @param conversationId 会话主键
     * @return 更新行数
     */
    @Update("""
            UPDATE conversations
            SET last_message_time = CURRENT_TIMESTAMP(6)
            WHERE id = #{conversationId}
            """)
    int touch(@Param("conversationId") long conversationId);

    /**
     * 重命名规划会话。
     *
     * @param conversationId 会话主键
     * @param title 新标题
     * @return 更新行数
     */
    @Update("""
            UPDATE conversations
            SET title = #{title}
            WHERE id = #{conversationId}
            """)
    int rename(
            @Param("conversationId") long conversationId,
            @Param("title") String title);

    /**
     * 软删除规划会话。
     *
     * @param conversationId 会话主键
     * @param userId 用户主键，防止越权删除
     * @return 更新行数
     */
    @Update("""
            UPDATE conversations
            SET status = 'DELETED'
            WHERE id = #{conversationId}
              AND user_id = #{userId}
            """)
    int softDelete(
            @Param("conversationId") long conversationId,
            @Param("userId") long userId);

    /**
     * 会话行。
     *
     * @param id 会话主键
     * @param title 标题
     * @param threadId 线程号
     * @param tripId 行程标识
     * @param latestRunId 最近一次 run
     * @param lastMessageTime 最近消息时间
     * @param createTime 创建时间
     * @param messageCount 消息条数
     * @param lastMessagePreview 最近消息预览
     */
    record PlanningSessionRow(
            long id,
            String title,
            String threadId,
            String tripId,
            String latestRunId,
            LocalDateTime lastMessageTime,
            LocalDateTime createTime,
            Integer messageCount,
            String lastMessagePreview) {
    }
}



