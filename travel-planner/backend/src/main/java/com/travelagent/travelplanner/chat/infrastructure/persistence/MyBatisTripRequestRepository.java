package com.travelagent.travelplanner.chat.infrastructure.persistence;

import com.travelagent.travelplanner.chat.domain.TripRequest;
import com.travelagent.travelplanner.chat.domain.TripRequestRepository;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/** 基于 MyBatis 的规划请求仓储。 */
@Repository
public class MyBatisTripRequestRepository implements TripRequestRepository {

    private final TripRequestMapper mapper;

    /**
     * 创建仓储。
     *
     * @param mapper trip_requests Mapper
     */
    public MyBatisTripRequestRepository(TripRequestMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public TripRequest create(long conversationId, String requestJson) {
        TripRequestInsert insert = new TripRequestInsert(conversationId, requestJson);
        mapper.insert(insert);
        Long generatedId = insert.getId();
        if (generatedId == null) {
            throw new IllegalStateException("规划请求保存后未返回主键");
        }
        return findById(generatedId)
                .orElseThrow(() -> new IllegalStateException("规划请求保存后未能查询到"));
    }

    @Override
    public Optional<TripRequest> findById(long tripId) {
        return Optional.ofNullable(mapper.findById(tripId)).map(this::toDomain);
    }

    @Override
    public Optional<Long> findIdByConversation(long conversationId) {
        return Optional.ofNullable(mapper.findIdByConversation(conversationId));
    }

    @Override
    public boolean markParsed(long tripId, LocalDateTime parsedAt) {
        return mapper.markParsed(tripId, parsedAt) > 0;
    }

    private TripRequest toDomain(TripRequestRow row) {
        return new TripRequest(
                row.id(),
                row.conversationId(),
                row.requestJson(),
                row.parsedAt(),
                row.createTime());
    }
}
