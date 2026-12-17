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
     * 取会话最近一版落库的行程 JSON，供 agent 侧 run 台账丢失时兜底。
     *
     * <p>为什么要兜底：成稿取的是 agent 进程内的 run，agent 一重启旧 run 就没了，
     * 但行程本体早就写进 {@code itineraries} 了。库里明明有，界面却打不开，只能说明
     * 取数链路短了一截。这里沿 {@code conversations.trip_id → trip_requests.conversation_id
     * → itineraries.trip_request_id} 反向找回最近一版。</p>
     *
     * @param userId 用户主键，限定只能取自己的行程
     * @param tripId 行程标识
     * @return 行程 JSON，没有则为 null
     */
    @Select("""
            SELECT i.itinerary_json
            FROM itineraries i
            JOIN trip_requests r ON r.id = i.trip_request_id
            JOIN conversations c ON c.id = r.conversation_id
            WHERE c.user_id = #{userId}
              AND c.trip_id = #{tripId}
            ORDER BY i.is_current DESC, i.id DESC
            LIMIT 1
            """)
    String findLatestItineraryJson(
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
     * 按行程反查会话归属，run 收尾落库时确定"这是谁的行程"。
     *
     * @param tripId 行程标识
     * @return 会话归属，没有则为 null
     */
    @Select("""
            SELECT c.id AS conversationId, c.user_id AS userId, c.title AS title
            FROM conversations c
            WHERE c.trip_id = #{tripId}
              AND c.status != 'DELETED'
            ORDER BY c.id DESC
            LIMIT 1
            """)
    PlanningTripOwner findTripOwner(@Param("tripId") String tripId);

    /**
     * 按 run 反查会话归属，完稿回调不带 tripId 时用来兜底。
     *
     * @param runId run 标识
     * @return 会话归属，没有则为 null
     */
    @Select("""
            SELECT c.id AS conversationId, c.user_id AS userId, c.title AS title
            FROM conversations c
            WHERE c.latest_run_id = #{runId}
              AND c.status != 'DELETED'
            ORDER BY c.id DESC
            LIMIT 1
            """)
    PlanningTripOwner findTripOwnerByRun(@Param("runId") String runId);

    /**
     * 记一份 agent 原始成稿，供规划页历史恢复渲染。
     *
     * @param itineraryId 行程主键
     * @param runId run 标识
     * @param payloadJson agent 原文 JSON
     * @return 插入行数
     */
    @Insert("""
            INSERT INTO itinerary_agent_payload (itinerary_id, run_id, payload_json)
            VALUES (#{itineraryId}, #{runId}, #{payloadJson})
            """)
    int insertAgentPayload(
            @Param("itineraryId") long itineraryId,
            @Param("runId") String runId,
            @Param("payloadJson") String payloadJson);

    /**
     * 取会话最近一版 agent 原始成稿。
     *
     * @param userId 用户主键
     * @param tripId 行程标识
     * @return agent 原文 JSON，没有则为 null
     */
    @Select("""
            SELECT p.payload_json
            FROM itinerary_agent_payload p
            JOIN itineraries i ON i.id = p.itinerary_id
            JOIN trip_requests r ON r.id = i.trip_request_id
            JOIN conversations c ON c.id = r.conversation_id
            WHERE c.user_id = #{userId}
              AND c.trip_id = #{tripId}
            ORDER BY i.id DESC
            LIMIT 1
            """)
    String findAgentPayload(
            @Param("userId") long userId,
            @Param("tripId") String tripId);

    /**
     * 取用户的主部门，写进行程的部门归属以便数据范围过滤。
     *
     * @param userId 用户主键
     * @return 部门主键，没有则为 null
     */
    @Select("""
            SELECT department_id
            FROM sys_user_department
            WHERE user_id = #{userId}
            ORDER BY department_id
            LIMIT 1
            """)
    Long findDepartmentId(@Param("userId") long userId);

    /**
     * 查某个 run 已经落库过的行程，用于落库幂等。
     *
     * @param runId run 标识
     * @return 行程主键，没落过则为 null
     */
    @Select("SELECT itinerary_id FROM itinerary_runs WHERE run_id = #{runId}")
    Long findItineraryIdByRun(@Param("runId") String runId);

    /**
     * 记录 run 与行程的绑定。
     *
     * @param runId run 标识
     * @param itineraryId 行程主键
     * @param tripRequestId 需求主键
     * @return 插入行数
     */
    @Insert("""
            INSERT INTO itinerary_runs (run_id, itinerary_id, trip_request_id)
            VALUES (#{runId}, #{itineraryId}, #{tripRequestId})
            """)
    int bindRun(
            @Param("runId") String runId,
            @Param("itineraryId") long itineraryId,
            @Param("tripRequestId") long tripRequestId);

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



