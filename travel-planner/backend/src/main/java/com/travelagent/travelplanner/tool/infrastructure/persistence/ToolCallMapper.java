package com.travelagent.travelplanner.tool.infrastructure.persistence;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;

/**
 * 工具调用记录与数据溯源证据的持久化。
 *
 * <p>《需求文档》要求"tool_calls 与 source_evidences 与业务操作同事务提交，保证可审计"，
 * 所以这两个 Mapper 只做插入与查询，不自己开事务；事务边界由调用方
 * （{@code ToolInvocationService}）通过 {@code @Transactional} 控制。</p>
 */
@Mapper
public interface ToolCallMapper {

    /**
     * 插入一次工具调用记录。
     *
     * @param params 插入参数，键见实现类
     * @return 影响行数
     */
    @Insert("""
            INSERT INTO tool_calls
                (conversation_id, message_id, user_id, tool_name, request_param, response_body,
                 status, cost_ms, degraded, degrade_reason, error_message, request_id)
            VALUES
                (#{conversationId}, #{messageId}, #{userId}, #{toolName},
                 CAST(#{requestParam} AS JSON), CAST(#{responseBody} AS JSON),
                 #{status}, #{costMs}, #{degraded}, #{degradeReason}, #{errorMessage}, #{requestId})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertCall(Map<String, Object> params);

    /**
     * 插入一条溯源证据。
     *
     * @param params 插入参数，键见实现类
     * @return 影响行数
     */
    @Insert("""
            INSERT INTO source_evidences
                (ref_type, ref_id, tool_call_id, source_name, source_url, query_time,
                 expires_at, degraded, disclaimer, raw_response_json)
            VALUES
                (#{refType}, #{refId}, #{toolCallId}, #{sourceName}, #{sourceUrl}, #{queryTime},
                 #{expiresAt}, #{degraded}, #{disclaimer}, CAST(#{rawResponse} AS JSON))
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertEvidence(Map<String, Object> params);

    /**
     * 按用户分页查询工具调用记录。
     *
     * @param userId 用户主键
     * @param offset 偏移
     * @param limit 条数
     * @return 记录列表
     */
    @Select("""
            SELECT id, conversation_id, message_id, user_id, tool_name, CAST(request_param AS CHAR) AS request_param,
                   status, cost_ms, degraded, degrade_reason, error_message, request_id, create_time
            FROM tool_calls
            WHERE user_id = #{userId}
            ORDER BY id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<Map<String, Object>> findByUser(
            @Param("userId") long userId,
            @Param("offset") int offset,
            @Param("limit") int limit);

    /**
     * 统计用户的工具调用总数。
     *
     * @param userId 用户主键
     * @return 总数
     */
    @Select("SELECT COUNT(*) FROM tool_calls WHERE user_id = #{userId}")
    long countByUser(@Param("userId") long userId);

    /**
     * 按用户与工具名统计调用次数，用于限流与审计。
     *
     * @param userId 用户主键
     * @param toolName 工具名
     * @return 次数
     */
    @Select("SELECT COUNT(*) FROM tool_calls WHERE user_id = #{userId} AND tool_name = #{toolName}")
    long countByUserAndTool(@Param("userId") long userId, @Param("toolName") String toolName);

    /**
     * 统计某次工具调用是否归属于指定用户。
     *
     * @param userId 用户主键
     * @param toolCallId 工具调用主键
     * @return 归属返回 1，不存在或不属于返回 0
     */
    @Select("SELECT COUNT(*) FROM tool_calls WHERE id = #{toolCallId} AND user_id = #{userId}")
    long countOwned(@Param("userId") long userId, @Param("toolCallId") long toolCallId);

    /**
     * 分页查询全部工具调用记录，仅供管理员审计使用。
     *
     * @param offset 偏移
     * @param limit 条数
     * @return 记录列表
     */
    @Select("""
            SELECT id, conversation_id, message_id, user_id, tool_name, CAST(request_param AS CHAR) AS request_param,
                   status, cost_ms, degraded, degrade_reason, error_message, request_id, create_time
            FROM tool_calls
            ORDER BY id DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<Map<String, Object>> findAll(@Param("offset") int offset, @Param("limit") int limit);

    /**
     * 统计全部工具调用记录条数。
     *
     * @return 总数
     */
    @Select("SELECT COUNT(*) FROM tool_calls")
    long countAll();

    /**
     * 按证据引用查询溯源记录。
     *
     * @param refType 引用类型
     * @param refId 引用主键
     * @return 证据列表，按查询时间倒序
     */
    @Select("""
            SELECT id, ref_type, ref_id, tool_call_id, source_name, source_url,
                   query_time, expires_at, degraded, disclaimer,
                   CAST(raw_response_json AS CHAR) AS raw_response_json
            FROM source_evidences
            WHERE ref_type = #{refType} AND ref_id = #{refId}
            ORDER BY query_time DESC
            LIMIT 50
            """)
    List<Map<String, Object>> findEvidences(
            @Param("refType") String refType, @Param("refId") long refId);

    /**
     * 按工具调用主键查询溯源记录。
     *
     * @param toolCallId 工具调用主键
     * @return 证据列表
     */
    @Select("""
            SELECT id, ref_type, ref_id, tool_call_id, source_name, source_url,
                   query_time, expires_at, degraded, disclaimer
            FROM source_evidences
            WHERE tool_call_id = #{toolCallId}
            ORDER BY id DESC
            """)
    List<Map<String, Object>> findEvidencesByToolCall(@Param("toolCallId") long toolCallId);

    /**
     * 把一次工具调用记录挂到行程上。
     *
     * <p>{@code conversation_id} 与 {@code message_id} 保持原值不动：
     * 会话里产生的调用仍然归会话，行程只是多一个可以反查的落点。</p>
     *
     * @param tripId 行程主键
     * @param userId 发起人主键，作为归属校验条件
     * @param toolCallId 工具调用主键
     * @return 影响行数
     */
    @Update("""
            UPDATE tool_calls
            SET user_id = #{userId}
            WHERE id = #{toolCallId} AND (user_id = #{userId} OR user_id = 0)
            """)
    int bindCallToUser(
            @Param("tripId") long tripId,
            @Param("userId") long userId,
            @Param("toolCallId") long toolCallId);

    /**
     * 把一次工具调用产生的溯源证据复制成行程证据。
     *
     * <p>原来的证据仍挂在 {@code tool_call} 上，这里再写一份 {@code travel_plan} 引用，
     * 这样既能按调用查，也能按行程查，两者指向同一次取数，不会出现两份不一致的事实。</p>
     *
     * <p>注意 {@code tool_call_id} 必须显式写回源行的 {@code tool_call_id}，
     * 不能写 {@code id}——{@code id} 是 {@code source_evidences} 自己的自增主键，
     * 写进去会撞 {@code fk_source_evidences_tool_call} 外键。</p>
     *
     * @param tripId 行程主键
     * @param toolCallId 工具调用主键
     * @return 复制条数
     */
    @Insert("""
            INSERT INTO source_evidences
                (ref_type, ref_id, tool_call_id, source_name, source_url, query_time,
                 expires_at, degraded, disclaimer, raw_response_json)
            SELECT 'travel_plan', #{tripId}, tool_call_id, source_name, source_url, query_time,
                   expires_at, degraded, disclaimer, raw_response_json
            FROM source_evidences
            WHERE ref_type = 'tool_call' AND tool_call_id = #{toolCallId}
            """)
    int copyEvidenceToTrip(
            @Param("tripId") long tripId,
            @Param("toolCallId") long toolCallId);

    /**
     * 删除某次工具调用复制出来的行程证据，供行程重算时清理。
     *
     * @param tripId 行程主键
     * @param refType 引用类型
     * @return 影响行数
     */
    @Delete("DELETE FROM source_evidences WHERE ref_type = #{refType} AND ref_id = #{tripId}")
    int deleteEvidencesByRef(
            @Param("tripId") long tripId,
            @Param("refType") String refType);
}
