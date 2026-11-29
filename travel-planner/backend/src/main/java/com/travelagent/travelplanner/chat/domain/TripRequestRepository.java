package com.travelagent.travelplanner.chat.domain;

import java.time.LocalDateTime;
import java.util.Optional;

/** 规划请求仓储。 */
public interface TripRequestRepository {

    /**
     * 落库一次规划请求，并返回带主键的记录。
     *
     * @param conversationId 关联会话
     * @param requestJson 请求原文 JSON
     * @return 新请求
     */
    TripRequest create(long conversationId, String requestJson);

    /**
     * 按 tripId 查询请求，调用方必须自行校验会话归属。
     *
     * @param tripId 请求主键
     * @return 请求，不存在时为空
     */
    Optional<TripRequest> findById(long tripId);

    /**
     * 查询会话关联的规划请求主键，用于会话列表把 tripId 一并返回。
     *
     * @param conversationId 会话主键
     * @return tripId，普通对话为空
     */
    Optional<Long> findIdByConversation(long conversationId);

    /**
     * 回写解析完成时间，供需求解析模块（C）在解析成功后调用。
     *
     * @param tripId 请求主键
     * @param parsedAt 解析完成时间
     * @return 是否更新到记录
     */
    boolean markParsed(long tripId, LocalDateTime parsedAt);
}
