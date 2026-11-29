package com.travelagent.travelplanner.chat.infrastructure.persistence;

import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** trip_requests 表 Mapper。 */
@Mapper
public interface TripRequestMapper {

    /**
     * 插入规划请求并回填主键。
     *
     * @param insert 插入参数
     * @return 插入行数
     */
    @Insert("""
            INSERT INTO trip_requests (conversation_id, request_json)
            VALUES (#{conversationId}, #{requestJson})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(TripRequestInsert insert);

    /**
     * 按主键查询请求。
     *
     * @param tripId 请求主键
     * @return 请求行
     */
    @Select("""
            SELECT id, conversation_id AS conversationId, request_json AS requestJson,
                   parsed_at AS parsedAt, create_time AS createTime
            FROM trip_requests
            WHERE id = #{tripId}
            """)
    TripRequestRow findById(@Param("tripId") long tripId);

    /**
     * 按会话查询规划请求主键。
     *
     * @param conversationId 会话主键
     * @return 请求主键，不存在时为空
     */
    @Select("SELECT id FROM trip_requests WHERE conversation_id = #{conversationId}")
    Long findIdByConversation(@Param("conversationId") long conversationId);

    /**
     * 回写解析完成时间。
     *
     * @param tripId 请求主键
     * @param parsedAt 解析完成时间
     * @return 更新行数
     */
    @Update("""
            UPDATE trip_requests
            SET parsed_at = #{parsedAt}
            WHERE id = #{tripId}
            """)
    int markParsed(
            @Param("tripId") long tripId,
            @Param("parsedAt") LocalDateTime parsedAt);
}
