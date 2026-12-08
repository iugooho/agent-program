package com.travelagent.travelplanner.profile.domain;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * 实时兴趣特征：一个用户对一个对象的行为累计。
 *
 * @param userId 用户主键
 * @param targetType 对象类型
 * @param targetId 对象标识
 * @param targetName 对象名称
 * @param clickCount 点击次数
 * @param likeCount 点赞次数
 * @param favoriteCount 收藏次数
 * @param shareCount 分享次数
 * @param dwellMs 累计停留毫秒
 * @param score 累计兴趣得分
 * @param lastEventAt 最近一次行为时间
 */
public record InterestFeature(
        long userId,
        ProfileTargetType targetType,
        String targetId,
        String targetName,
        int clickCount,
        int likeCount,
        int favoriteCount,
        int shareCount,
        long dwellMs,
        double score,
        LocalDateTime lastEventAt) {

    /** 一天有多少分钟，衰减换算用。 */
    private static final double MINUTES_PER_DAY = 1440.0;

    /**
     * 按半衰期做时间衰减，返回一条新的特征。
     *
     * <p>衰减公式放在域模型里而不是某个 Service 里：个人画像页与后台的
     * 用户画像列表必须用同一套算法，否则同一个用户在两处会显示不同的分数。</p>
     *
     * @param halfLifeDays 半衰期（天），小于 0.1 时按 0.1 处理，避免除零
     * @param now 计算时间
     * @return 衰减后的特征
     */
    public InterestFeature decayedBy(double halfLifeDays, LocalDateTime now) {
        double safeHalfLife = Math.max(0.1, halfLifeDays);
        LocalDateTime base = lastEventAt == null ? now : lastEventAt;
        long minutes = Math.max(0L, ChronoUnit.MINUTES.between(base, now));
        double decayed = score * Math.pow(0.5, minutes / MINUTES_PER_DAY / safeHalfLife);
        return new InterestFeature(
                userId,
                targetType,
                targetId,
                targetName,
                clickCount,
                likeCount,
                favoriteCount,
                shareCount,
                dwellMs,
                decayed,
                lastEventAt);
    }
}
