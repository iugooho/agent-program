package com.travelagent.travelplanner.itinerary.infrastructure.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.itinerary.application.TravelPlanRepository;
import com.travelagent.travelplanner.itinerary.domain.Itinerary;
import com.travelagent.travelplanner.itinerary.domain.SavedTravelPlan;
import com.travelagent.travelplanner.itinerary.domain.TripRequest;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Repository;

/** 基于 MyBatis 的旅行计划仓储。 */
@Repository
public class MyBatisTravelPlanRepository implements TravelPlanRepository {

    private final TravelPlanMapper mapper;
    private final ObjectMapper objectMapper;

    /**
     * 创建旅行计划仓储。
     *
     * @param mapper Mapper
     * @param objectMapper JSON 工具
     */
    public MyBatisTravelPlanRepository(
            TravelPlanMapper mapper,
            ObjectMapper objectMapper) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
    }

    @Override
    public List<SavedTravelPlan> findVisible(
            long userId,
            boolean allData,
            boolean selfAllowed,
            Set<Long> departmentIds) {
        return mapper.findVisible(userId, allData, selfAllowed, departmentIds).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public List<SavedTravelPlan> findByOwner(long ownerId) {
        return mapper.findByOwner(ownerId).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public Optional<SavedTravelPlan> findById(long planId) {
        return Optional.ofNullable(mapper.findById(planId)).map(this::toDomain);
    }

    @Override
    public void delete(long planId) {
        mapper.delete(planId);
    }

    private SavedTravelPlan toDomain(TravelPlanRow row) {
        try {
            return new SavedTravelPlan(
                    row.id(),
                    row.ownerId(),
                    row.departmentId(),
                    objectMapper.readValue(row.requestPayload(), TripRequest.class),
                    objectMapper.readValue(row.itineraryPayload(), Itinerary.class),
                    row.mode(),
                    row.createTime());
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("旅行计划 JSON 解析失败", exception);
        }
    }
}
