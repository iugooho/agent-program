package com.travelagent.travelplanner.profile.application;

import com.travelagent.travelplanner.profile.config.ProfileProperties;
import com.travelagent.travelplanner.profile.domain.InterestFeature;
import com.travelagent.travelplanner.profile.domain.ProfileRepository;
import com.travelagent.travelplanner.profile.domain.UserProfile;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

/**
 * 用户画像读服务：把实时特征聚合为兴趣标签。
 *
 * <p>得分按半衰期做时间衰减，越久之前的行为权重越低；画像有很短的本地缓存，
 * 新事件写入时主动失效，保证「刚点完就能看到画像变化」。</p>
 */
@Service
public class UserPortraitService {

    private static final Duration DEFAULT_CACHE_TTL = Duration.ofSeconds(10);

    private final ProfileRepository repository;
    private final ProfileProperties properties;
    private final Map<Long, CachedProfile> cache = new ConcurrentHashMap<>();

    /**
     * 创建画像读服务。
     *
     * @param repository 画像仓储
     * @param properties 画像配置
     */
    public UserPortraitService(ProfileRepository repository, ProfileProperties properties) {
        this.repository = repository;
        this.properties = properties;
    }

    /**
     * 查询用户画像。
     *
     * @param userId 用户主键
     * @return 画像，没有行为时返回空画像
     */
    public UserProfile profile(long userId) {
        CachedProfile cached = cache.get(userId);
        if (cached != null && cached.expiresAt().isAfter(Instant.now())) {
            return cached.profile();
        }
        UserProfile fresh = compute(userId);
        cache.put(userId, new CachedProfile(fresh, Instant.now().plus(cacheTtl())));
        return fresh;
    }

    /**
     * 失效画像缓存，行为写入后调用。
     *
     * @param userId 用户主键
     */
    public void invalidate(long userId) {
        cache.remove(userId);
    }

    private UserProfile compute(long userId) {
        LocalDateTime now = LocalDateTime.now();
        List<InterestFeature> features = repository.features(userId, properties.featureLimit())
                .stream()
                .map(feature -> decay(feature, now))
                .sorted(Comparator.comparingDouble(InterestFeature::score).reversed())
                .toList();
        int total = repository.countEvents(userId);
        int recent = repository.countEventsSince(userId, now.minusDays(7));
        LocalDateTime lastEventAt = repository.lastEventAt(userId);
        return UserProfile.of(
                userId,
                features,
                UserProfile.behaviors(repository.countByType(userId)),
                total,
                recent,
                lastEventAt,
                properties.topTags(),
                now);
    }

    private InterestFeature decay(InterestFeature feature, LocalDateTime now) {
        double halfLifeDays = Math.max(0.1, properties.halfLifeDays());
        LocalDateTime base = feature.lastEventAt() == null ? now : feature.lastEventAt();
        long minutes = Math.max(0L, ChronoUnit.MINUTES.between(base, now));
        double decayed = feature.score() * Math.pow(0.5, minutes / 1440.0 / halfLifeDays);
        return new InterestFeature(
                feature.userId(),
                feature.targetType(),
                feature.targetId(),
                feature.targetName(),
                feature.clickCount(),
                feature.likeCount(),
                feature.favoriteCount(),
                feature.shareCount(),
                feature.dwellMs(),
                decayed,
                feature.lastEventAt());
    }

    private Duration cacheTtl() {
        return properties.cacheTtl() == null ? DEFAULT_CACHE_TTL : properties.cacheTtl();
    }

    /** 带过期时间的画像缓存项。 */
    private record CachedProfile(UserProfile profile, Instant expiresAt) {
    }
}
