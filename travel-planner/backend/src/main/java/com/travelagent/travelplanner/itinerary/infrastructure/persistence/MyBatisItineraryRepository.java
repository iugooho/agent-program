package com.travelagent.travelplanner.itinerary.infrastructure.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.itinerary.application.engine.ItineraryRepository;
import com.travelagent.travelplanner.itinerary.domain.plan.HotelPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItem;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryStatus;
import com.travelagent.travelplanner.itinerary.domain.plan.ItinerarySummary;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryVersionSummary;
import com.travelagent.travelplanner.itinerary.domain.plan.SavedItinerary;
import com.travelagent.travelplanner.itinerary.domain.plan.TripDayPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Repository;

/**
 * 基于 MyBatis 的行程仓储实现。
 *
 * <p>行程内容以整份 JSON 快照写入 {@code itineraries.itinerary_json}，同时把按天与按项明细
 * 落到 {@code itinerary_days} 与 {@code itinerary_items}，保证明细可被 SQL 直接检索。</p>
 */
@Repository
public class MyBatisItineraryRepository implements ItineraryRepository {

    private static final String DESTINATION_SEPARATOR = ",";

    private final ItineraryMapper mapper;
    private final ObjectMapper objectMapper;

    /**
     * 创建行程仓储。
     *
     * @param mapper 行程 Mapper
     * @param objectMapper JSON 工具
     */
    public MyBatisItineraryRepository(ItineraryMapper mapper, ObjectMapper objectMapper) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
    }

    @Override
    public SavedItinerary insert(SavedItinerary itinerary) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("tripRequestId", itinerary.tripRequestId());
        row.put("ownerId", itinerary.ownerId());
        row.put("departmentId", itinerary.departmentId());
        row.put("version", itinerary.version());
        row.put("totalCost", itinerary.totalCost());
        row.put("status", itinerary.status().name());
        row.put("isCurrent", itinerary.current() ? 1 : 0);
        row.put("title", itinerary.title());
        row.put("destinations", joinDestinations(itinerary.itinerary()));
        row.put("startDate", itinerary.itinerary().startDate());
        row.put("totalDays", itinerary.itinerary().totalDays());
        row.put("itineraryJson", writeJson(itinerary.itinerary()));
        row.put("shareToken", itinerary.shareToken());
        mapper.insert(row);
        Object generatedId = row.get("id");
        if (!(generatedId instanceof Number id)) {
            throw new IllegalStateException("行程保存后未返回主键");
        }
        long newId = id.longValue();
        replaceDetailRows(newId, itinerary.version(), itinerary.itinerary());
        return Optional.ofNullable(mapper.findById(newId))
                .map(this::toDomain)
                .orElseThrow(() -> new IllegalStateException("行程保存后未能查询到"));
    }

    @Override
    public boolean updateWithVersion(
            long itineraryId,
            int expectedVersion,
            int newVersion,
            TripItinerary content,
            BigDecimal totalCost) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", itineraryId);
        row.put("expectedVersion", expectedVersion);
        row.put("totalCost", totalCost);
        row.put("status", ItineraryStatus.READY.name());
        row.put("itineraryJson", writeJson(content));
        int updated = mapper.updateWithVersion(row);
        if (updated > 0) {
            replaceDetailRows(itineraryId, expectedVersion + 1, content);
        }
        return updated > 0;
    }

    @Override
    public boolean closeCurrent(long itineraryId, int expectedVersion) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", itineraryId);
        row.put("expectedVersion", expectedVersion);
        return mapper.closeCurrent(row) > 0;
    }

    @Override
    public void switchCurrent(long tripRequestId, int version) {
        ItineraryRow current = mapper.findCurrentByRequest(tripRequestId);
        if (current != null && current.version() != version) {
            closeCurrent(current.id(), current.version());
        }
        Long targetId = mapper.findIdByRequestAndVersion(tripRequestId, version);
        if (targetId == null) {
            throw new IllegalStateException("目标版本不存在: " + version);
        }
        mapper.markCurrent(targetId);
    }

    @Override
    public Optional<SavedItinerary> findById(long itineraryId) {
        return Optional.ofNullable(mapper.findById(itineraryId)).map(this::toDomain);
    }

    @Override
    public Optional<SavedItinerary> findCurrentByRequest(long tripRequestId) {
        return Optional.ofNullable(mapper.findCurrentByRequest(tripRequestId)).map(this::toDomain);
    }

    @Override
    public Optional<SavedItinerary> findByShareToken(String shareToken) {
        return Optional.ofNullable(mapper.findByShareToken(shareToken)).map(this::toDomain);
    }

    @Override
    public List<ItineraryVersionSummary> findVersions(long itineraryId) {
        return mapper.findVersions(itineraryId).stream()
                .map(this::toVersionSummary)
                .toList();
    }

    @Override
    public List<ItinerarySummary> search(
            long userId,
            boolean allData,
            boolean selfAllowed,
            Set<Long> departmentIds,
            String keyword,
            Long cursor,
            int limit) {
        return mapper.search(userId, allData, selfAllowed, departmentIds, keyword, cursor, limit).stream()
                .map(this::toSummary)
                .toList();
    }

    @Override
    public boolean delete(long itineraryId) {
        ItineraryRow row = mapper.findById(itineraryId);
        if (row == null) {
            return false;
        }
        mapper.deleteAllItems(itineraryId);
        mapper.deleteAllDays(itineraryId);
        return mapper.delete(itineraryId) > 0;
    }

    @Override
    public int deleteByRequest(long tripRequestId) {
        int removed = 0;
        for (Long id : mapper.findIdsByRequest(tripRequestId)) {
            mapper.deleteAllItems(id);
            mapper.deleteAllDays(id);
            removed += mapper.delete(id);
        }
        return removed;
    }

    @Override
    public void replaceDetailRows(long itineraryId, int version, TripItinerary content) {
        mapper.deleteItems(itineraryId, version);
        mapper.deleteDays(itineraryId, version);
        for (TripDayPlan day : content.days()) {
            Map<String, Object> dayRow = new LinkedHashMap<>();
            dayRow.put("itineraryId", itineraryId);
            dayRow.put("version", version);
            dayRow.put("dayNo", day.dayNo());
            dayRow.put("tripDate", day.date());
            dayRow.put("city", day.city());
            HotelPlan hotel = day.hotel();
            dayRow.put("hotelName", hotel == null ? null : hotel.name());
            dayRow.put("hotelAddress", hotel == null ? null : hotel.address());
            dayRow.put("hotelNightlyCost", hotel == null ? null : hotel.costOrZero());
            dayRow.put("dayTips", day.dayTips());
            dayRow.put("intensity", day.intensity() == null ? "BALANCED" : day.intensity().name());
            mapper.insertDay(dayRow);
            Object dayId = dayRow.get("id");
            Long itineraryDayId = dayId instanceof Number number ? number.longValue() : null;
            for (ItineraryItem item : day.items()) {
                Map<String, Object> itemRow = new LinkedHashMap<>();
                itemRow.put("itineraryId", itineraryId);
                itemRow.put("itineraryDayId", itineraryDayId);
                itemRow.put("version", version);
                itemRow.put("dayNo", day.dayNo());
                itemRow.put("seqNo", item.seq());
                itemRow.put("itemType", item.type() == null ? "ATTRACTION" : item.type().name());
                itemRow.put("title", item.title());
                itemRow.put("startTime", item.startTime());
                itemRow.put("endTime", item.endTime());
                itemRow.put("location", item.location());
                itemRow.put("cost", item.cost() == null ? BigDecimal.ZERO.setScale(2) : item.cost());
                itemRow.put("fixed", item.fixed() ? 1 : 0);
                itemRow.put("notes", item.notes());
                mapper.insertItem(itemRow);
            }
        }
    }

    @Override
    public void updateShareToken(long itineraryId, String shareToken) {
        mapper.updateShareToken(itineraryId, shareToken);
    }

    private String joinDestinations(TripItinerary itinerary) {
        List<String> destinations = itinerary.destinations();
        if (destinations == null || destinations.isEmpty()) {
            return null;
        }
        String joined = String.join(DESTINATION_SEPARATOR, destinations);
        return joined.length() > 255 ? joined.substring(0, 255) : joined;
    }

    private List<String> splitDestinations(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> parts = new ArrayList<>();
        for (String part : text.split(DESTINATION_SEPARATOR)) {
            if (!part.isBlank()) {
                parts.add(part.trim());
            }
        }
        return parts;
    }

    private String writeJson(TripItinerary itinerary) {
        try {
            return objectMapper.writeValueAsString(itinerary);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("行程序列化失败", exception);
        }
    }

    private TripItinerary readJson(String text) {
        try {
            return objectMapper.readValue(text, TripItinerary.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("行程反序列化失败", exception);
        }
    }

    private SavedItinerary toDomain(ItineraryRow row) {
        return new SavedItinerary(
                row.id(),
                row.tripRequestId(),
                row.ownerId(),
                row.departmentId(),
                row.version(),
                parseStatus(row.status()),
                row.isCurrent(),
                row.totalCost() == null ? BigDecimal.ZERO.setScale(2) : row.totalCost(),
                row.title(),
                readJson(row.itineraryJson()),
                row.shareToken(),
                row.createTime(),
                row.updateTime());
    }

    private ItinerarySummary toSummary(ItinerarySummaryRow row) {
        return new ItinerarySummary(
                row.id(),
                row.title(),
                splitDestinations(row.destinations()),
                row.startDate(),
                row.totalDays(),
                row.totalCost() == null ? BigDecimal.ZERO.setScale(2) : row.totalCost(),
                parseStatus(row.status()),
                row.version(),
                row.shareToken(),
                row.updateTime());
    }

    private ItineraryVersionSummary toVersionSummary(ItineraryVersionRow row) {
        String editor = row.editor() == null
                ? (row.version() <= 1 ? "AI 规划" : "手动编辑")
                : row.editor();
        return new ItineraryVersionSummary(
                row.version(),
                parseStatus(row.status()),
                row.isCurrent(),
                row.totalCost() == null ? BigDecimal.ZERO.setScale(2) : row.totalCost(),
                row.title(),
                editor,
                row.createTime());
    }

    private ItineraryStatus parseStatus(String text) {
        if (text == null || text.isBlank()) {
            return ItineraryStatus.DRAFT;
        }
        try {
            return ItineraryStatus.valueOf(text);
        } catch (IllegalArgumentException exception) {
            return ItineraryStatus.DRAFT;
        }
    }
}
