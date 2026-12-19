package com.travelagent.travelplanner.support.infrastructure.persistence;

import java.util.List;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 客服会话与消息的读写。
 *
 * <p>会话列表要带用户名和最后一条消息，用相关子查询而不是 join：
 * support_message 按 (conversation_id, id) 有索引，取最后一条就是一次索引回表，
 * 比先 join 再 group by 再挑最新一条省得多。</p>
 */
@Mapper
public interface SupportMapper {

    /**
     * 查用户进行中的会话。
     *
     * @param userId 用户主键
     * @return 会话行，没有时为 null
     */
    @Select("""
            SELECT c.id, c.user_id AS userId, c.assignee_id AS assigneeId, c.status,
                   c.last_message_at AS lastMessageAt, c.unread_for_user AS unreadForUser,
                   c.unread_for_admin AS unreadForAdmin, c.create_time AS createTime,
                   u.username AS username, u.nickname AS nickname,
                   COALESCE(NULLIF(a.nickname, ''), a.username) AS assigneeName,
                   (SELECT m.content FROM support_message m
                     WHERE m.conversation_id = c.id ORDER BY m.id DESC LIMIT 1) AS lastMessage,
                   (SELECT m.content_type FROM support_message m
                     WHERE m.conversation_id = c.id ORDER BY m.id DESC LIMIT 1) AS lastMessageType
            FROM support_conversation c
            JOIN users u ON u.id = c.user_id
            LEFT JOIN users a ON a.id = c.assignee_id
            WHERE c.user_id = #{userId} AND c.status = 'OPEN'
            ORDER BY c.id DESC
            LIMIT 1
            """)
    SupportConversationRow findOpenByUser(@Param("userId") long userId);

    /**
     * 按主键查会话。
     *
     * @param id 会话主键
     * @return 会话行，不存在时为 null
     */
    @Select("""
            SELECT c.id, c.user_id AS userId, c.assignee_id AS assigneeId, c.status,
                   c.last_message_at AS lastMessageAt, c.unread_for_user AS unreadForUser,
                   c.unread_for_admin AS unreadForAdmin, c.create_time AS createTime,
                   u.username AS username, u.nickname AS nickname,
                   COALESCE(NULLIF(a.nickname, ''), a.username) AS assigneeName,
                   (SELECT m.content FROM support_message m
                     WHERE m.conversation_id = c.id ORDER BY m.id DESC LIMIT 1) AS lastMessage,
                   (SELECT m.content_type FROM support_message m
                     WHERE m.conversation_id = c.id ORDER BY m.id DESC LIMIT 1) AS lastMessageType
            FROM support_conversation c
            JOIN users u ON u.id = c.user_id
            LEFT JOIN users a ON a.id = c.assignee_id
            WHERE c.id = #{id}
            """)
    SupportConversationRow findById(@Param("id") long id);

    /**
     * 新建一条进行中会话。
     *
     * @param insert 插入参数，其中 userId 为用户主键
     * @return 影响行数
     */
    @Insert("""
            INSERT INTO support_conversation (user_id, status, create_time, update_time)
            VALUES (#{userId}, 'OPEN', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertConversation(SupportConversationInsert insert);

    /**
     * 后台按状态翻页，最后消息时间倒序。
     *
     * @param status 状态，为空则全部
     * @param limit 条数
     * @param offset 偏移
     * @return 会话行
     */
    @Select("""
            <script>
            SELECT c.id, c.user_id AS userId, c.assignee_id AS assigneeId, c.status,
                   c.last_message_at AS lastMessageAt, c.unread_for_user AS unreadForUser,
                   c.unread_for_admin AS unreadForAdmin, c.create_time AS createTime,
                   u.username AS username, u.nickname AS nickname,
                   COALESCE(NULLIF(a.nickname, ''), a.username) AS assigneeName,
                   (SELECT m.content FROM support_message m
                     WHERE m.conversation_id = c.id ORDER BY m.id DESC LIMIT 1) AS lastMessage,
                   (SELECT m.content_type FROM support_message m
                     WHERE m.conversation_id = c.id ORDER BY m.id DESC LIMIT 1) AS lastMessageType
            FROM support_conversation c
            JOIN users u ON u.id = c.user_id
            LEFT JOIN users a ON a.id = c.assignee_id
            <where>
                <if test="status != null and status != ''">c.status = #{status}</if>
            </where>
            ORDER BY COALESCE(c.last_message_at, c.create_time) DESC, c.id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<SupportConversationRow> pageConversations(
            @Param("status") String status,
            @Param("limit") int limit,
            @Param("offset") int offset);

    /**
     * 统计后台列表总数。
     *
     * @param status 状态，为空则全部
     * @return 总数
     */
    @Select("""
            <script>
            SELECT COUNT(*) FROM support_conversation
            <where>
                <if test="status != null and status != ''">status = #{status}</if>
            </where>
            </script>
            """)
    long countConversations(@Param("status") String status);

    /**
     * 插入消息并回填主键。
     *
     * @param insert 消息
     * @return 影响行数
     */
    @Insert("""
            INSERT INTO support_message (conversation_id, sender_id, sender_role, content,
                                         content_type, client_msg_id, create_time)
            VALUES (#{conversationId}, #{senderId}, #{senderRole}, #{content},
                    #{contentType}, #{clientMsgId}, CURRENT_TIMESTAMP)
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertMessage(SupportMessageInsert insert);

    /**
     * 按增量游标拉消息，老消息在前。
     *
     * @param conversationId 会话
     * @param afterId 只取此 id 之后的消息，从 0 开始
     * @param limit 条数
     * @return 消息行
     */
    @Select("""
            SELECT id, conversation_id AS conversationId, sender_id AS senderId,
                   sender_role AS senderRole, content, content_type AS contentType,
                   client_msg_id AS clientMsgId, create_time AS createTime
            FROM support_message
            WHERE conversation_id = #{conversationId} AND id > #{afterId}
            ORDER BY id ASC
            LIMIT #{limit}
            """)
    List<SupportMessageRow> messagesAfter(
            @Param("conversationId") long conversationId,
            @Param("afterId") long afterId,
            @Param("limit") int limit);

    /**
     * 按主键查一条消息。
     *
     * @param id 消息主键
     * @return 消息行，不存在时为 null
     */
    @Select("""
            SELECT id, conversation_id AS conversationId, sender_id AS senderId,
                   sender_role AS senderRole, content, content_type AS contentType,
                   client_msg_id AS clientMsgId, create_time AS createTime
            FROM support_message WHERE id = #{id}
            """)
    SupportMessageRow findMessageById(@Param("id") long id);

    /**
     * 按幂等键查已存在的消息，用于重发时直接返回原消息。
     *
     * @param conversationId 会话
     * @param clientMsgId 前端幂等键
     * @return 消息行，没有时为 null
     */
    @Select("""
            SELECT id, conversation_id AS conversationId, sender_id AS senderId,
                   sender_role AS senderRole, content, content_type AS contentType,
                   client_msg_id AS clientMsgId, create_time AS createTime
            FROM support_message
            WHERE conversation_id = #{conversationId} AND client_msg_id = #{clientMsgId}
            LIMIT 1
            """)
    SupportMessageRow findMessageByClientId(
            @Param("conversationId") long conversationId,
            @Param("clientMsgId") String clientMsgId);

    /**
     * 记一条新消息的时间。
     *
     * @param id 会话
     * @return 影响行数
     */
    @Update("""
            UPDATE support_conversation
            SET last_message_at = CURRENT_TIMESTAMP, update_time = CURRENT_TIMESTAMP
            WHERE id = #{id}
            """)
    int touchConversation(@Param("id") long id);

    /**
     * 用户侧未读数 +1。
     *
     * @param id 会话
     * @return 影响行数
     */
    @Update("UPDATE support_conversation SET unread_for_user = unread_for_user + 1 WHERE id = #{id}")
    int incrementUnreadForUser(@Param("id") long id);

    /**
     * 管理员侧未读数 +1。
     *
     * @param id 会话
     * @return 影响行数
     */
    @Update("UPDATE support_conversation SET unread_for_admin = unread_for_admin + 1 WHERE id = #{id}")
    int incrementUnreadForAdmin(@Param("id") long id);

    /**
     * 清空某一侧的未读数。
     *
     * @param id 会话
     * @param side user 或 admin
     * @return 影响行数
     */
    @Update("""
            <script>
            UPDATE support_conversation
            <choose>
                <when test="side == 'user'">SET unread_for_user = 0</when>
                <otherwise>SET unread_for_admin = 0</otherwise>
            </choose>
            WHERE id = #{id}
            </script>
            """)
    int resetUnread(@Param("id") long id, @Param("side") String side);

    /**
     * 管理员接管会话，只有"无人接入"或"本来就是自己"时才更新成功。
     *
     * <p>把唯一性判断压进 SQL 而不是先查再写：两个管理员同时点「接入」时，
     * 先查再写会双双通过校验、后写的把先写的顶掉。这里靠 {@code assignee_id IS NULL}
     * 做乐观锁，影响行数为 0 就说明被别人抢先了。</p>
     *
     * @param id 会话
     * @param adminId 管理员
     * @return 影响行数，0 表示已被他人接入或会话不在进行中
     */
    @Update("""
            UPDATE support_conversation
            SET assignee_id = #{adminId}, update_time = CURRENT_TIMESTAMP
            WHERE id = #{id}
              AND status = 'OPEN'
              AND (assignee_id IS NULL OR assignee_id = #{adminId})
            """)
    int claim(@Param("id") long id, @Param("adminId") long adminId);

    /**
     * 结束会话，只有进行中的会话能被结束。
     *
     * @param id 会话
     * @return 影响行数，0 表示会话已经是结束状态
     */
    @Update("""
            UPDATE support_conversation
            SET status = 'CLOSED', update_time = CURRENT_TIMESTAMP
            WHERE id = #{id} AND status = 'OPEN'
            """)
    int close(@Param("id") long id);

    /**
     * 退出接待：把自己的 assignee 让出来，会话仍是进行中。
     *
     * <p>条件里带 {@code assignee_id = #{adminId}}：只有当前接待人能退，退完这一行回到
     * 「等待接入」，别的客服（或自己）可以再接入一次。会话状态不动，用户那边的消息流不断。</p>
     *
     * @param id 会话
     * @param adminId 当前接待人
     * @return 影响行数，0 表示会话不在进行中或接待人已经变了
     */
    @Update("""
            UPDATE support_conversation
            SET assignee_id = NULL, update_time = CURRENT_TIMESTAMP
            WHERE id = #{id} AND status = 'OPEN' AND assignee_id = #{adminId}
            """)
    int release(@Param("id") long id, @Param("adminId") long adminId);

    /**
     * 取用户显示名：优先昵称，没昵称用账号。
     *
     * <p>用在「XX 已接入对话」这类系统提示里，所以一定要有可读的值，
     * 查不到就返回 null 让调用方自己兜底。</p>
     *
     * @param id 用户主键
     * @return 显示名，用户不存在时为 null
     */
    @Select("SELECT COALESCE(NULLIF(nickname, ''), username) FROM users WHERE id = #{id}")
    String findDisplayName(@Param("id") long id);
}
