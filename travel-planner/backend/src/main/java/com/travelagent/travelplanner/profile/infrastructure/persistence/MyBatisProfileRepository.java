package com.travelagent.travelplanner.profile.infrastructure.persistence;

import com.travelagent.travelplanner.profile.domain.InterestFeature;
import com.travelagent.travelplanner.profile.domain.ProfileRepository;
import com.travelagent.travelplanner.profile.domain.ProfileTargetType;
import com.travelagent.travelplanner.profile.domain.UserEvent;
import com.travelagent.travelplanner.profile.domain.UserEventDraft;
import com.travelagent.travelplanner.profile.domain.UserEventType;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;

/** 基于 MyBatis 的画像仓储。 */
@Repository
public class MyBatisProfileRepository implements ProfileRepository {

    private final ProfileMapper mapper;

    /**
     * 创建画像仓储。
     *
     * @param mapper 画像 Mapper
     */
    public MyBatisProfileRepository(ProfileMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public UserEvent append(UserEventDraft draft) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("userId", draft.userId());
        params.put("eventType", draft.type().name());
        params.put("targetType", draft.targetType().name());
        params.put("targetId", draft.targetId());
        params.put("targetName", draft.targetName());
        params.put("dwellMs", draft.dwellMs());
        params.put("clientTime", draft.clientTime());
        mapper.insertEvent(params);
        Object generatedId = params.get("id");
        if (!(generatedId instanceof Number id)) {
            throw new IllegalStateException("行为事件保存后未返回主键");
        }
        return new UserEvent(
                id.longValue(),
                draft.userId(),
                draft.type(),
                draft.targetType(),
                draft.targetId(),
                draft.targetName(),
                draft.dwellMs(),
                draft.clientTime(),
                LocalDateTime.now());
    }

    @Override
    public void increaseFeature(
            long userId, UserEventDraft draft, double scoreDelta, LocalDateTime now) {
        int click = draft.type() == UserEventType.CLICK ? 1 : 0;
        int like = draft.type() == UserEventType.LIKE ? 1 : 0;
        int favorite = draft.type() == UserEventType.FAVORITE ? 1 : 0;
        int share = draft.type() == UserEventType.SHARE ? 1 : 0;
        long dwell = draft.type() == UserEventType.DWELL && draft.dwellMs() != null
                ? draft.dwellMs()
                : 0L;
        String targetType = draft.targetType().name();
        int updated = mapper.incrementFeature(
                userId, targetType, draft.targetId(), draft.targetName(),
                click, like, favorite, share, dwell, scoreDelta, now);
        if (updated == 0) {
            mapper.insertFeature(
                    userId, targetType, draft.targetId(), draft.targetName(),
                    click, like, favorite, share, dwell, scoreDelta, now);
        }
    }

    @Override
    public List<InterestFeature> features(long userId, int limit) {
        return mapper.findFeatures(userId, Math.max(1, limit)).stream()
                .map(this::toFeature)
                .toList();
    }

    @Override
    public List<UserEvent> recentEvents(long userId, int limit) {
        return mapper.findRecentEvents(userId, Math.max(1, limit)).stream()
                .map(this::toEvent)
                .toList();
    }

    @Override
    public int countEvents(long userId) {
        return mapper.countEvents(userId);
    }

    @Override
    public int countEventsSince(long userId, LocalDateTime since) {
        return mapper.countEventsSince(userId, since);
    }

    @Override
    public Map<String, Integer> countByType(long userId) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        mapper.countByType(userId).forEach(row -> counts.put(row.eventType(), row.total()));
        return counts;
    }

    @Override
    public LocalDateTime lastEventAt(long userId) {
        return mapper.lastEventAt(userId);
    }

    @Override
    public void upsertSnapshot(long userId, int totalEvents, LocalDateTime lastEventAt) {
        int updated = mapper.updateSnapshot(userId, totalEvents, lastEventAt);
        if (updated == 0) {
            mapper.insertSnapshot(userId, totalEvents, lastEventAt);
        }
    }

    private InterestFeature toFeature(InterestFeatureRow row) {
        return new InterestFeature(
                row.userId(),
                ProfileTargetType.valueOf(row.targetType()),
                row.targetId(),
                row.targetName(),
                row.clickCount(),
                row.likeCount(),
                row.favoriteCount(),
                row.shareCount(),
                row.dwellMs(),
                row.score() == null ? 0 : row.score().doubleValue(),
                row.lastEventAt());
    }

    private UserEvent toEvent(UserEventRow row) {
        return new UserEvent(
                row.id(),
                row.userId(),
                UserEventType.valueOf(row.eventType()),
                ProfileTargetType.valueOf(row.targetType()),
                row.targetId(),
                row.targetName(),
                row.dwellMs(),
                row.clientTime(),
                row.createTime());
    }
}
