package com.travelagent.travelplanner.profile.domain;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 用户画像：由实时特征聚合出来的兴趣标签与行为分布。
 *
 * @param userId 用户主键
 * @param totalEvents 累计事件数
 * @param recent7dEvents 近 7 天事件数
 * @param tags 兴趣标签，按得分倒序
 * @param behaviors 行为分布
 * @param lastEventAt 最近一次行为时间
 * @param generatedAt 画像生成时间
 */
public record UserProfile(
        long userId,
        int totalEvents,
        int recent7dEvents,
        List<InterestTag> tags,
        List<BehaviorCount> behaviors,
        LocalDateTime lastEventAt,
        LocalDateTime generatedAt) {

    /**
     * 兴趣标签。
     *
     * @param name 标签名，通常是对象名称
     * @param targetType 对象类型
     * @param score 时间衰减后的得分
     * @param percent 相对最高分的百分比，用于前端展示
     */
    public record InterestTag(String name, String targetType, double score, int percent) {
    }

    /**
     * 行为分布。
     *
     * @param type 行为类型枚举名
     * @param label 中文名
     * @param count 次数
     */
    public record BehaviorCount(String type, String label, int count) {
    }

    /**
     * 由特征列表与计数构建画像。
     *
     * @param userId 用户主键
     * @param features 已按衰减得分倒序排好的特征
     * @param behaviors 行为分布
     * @param totalEvents 累计事件数
     * @param recent7dEvents 近 7 天事件数
     * @param lastEventAt 最近行为时间
     * @param topN 标签数量上限
     * @param now 生成时间
     * @return 画像
     */
    public static UserProfile of(
            long userId,
            List<InterestFeature> features,
            List<BehaviorCount> behaviors,
            int totalEvents,
            int recent7dEvents,
            LocalDateTime lastEventAt,
            int topN,
            LocalDateTime now) {
        double max = features.stream().mapToDouble(InterestFeature::score).max().orElse(0);
        List<InterestTag> tags = features.stream()
                .limit(Math.max(1, topN))
                .map(feature -> new InterestTag(
                        label(feature),
                        feature.targetType().name(),
                        round(feature.score()),
                        max <= 0 ? 0 : (int) Math.round(feature.score() * 100 / max)))
                .toList();
        return new UserProfile(
                userId, totalEvents, recent7dEvents, tags, behaviors, lastEventAt, now);
    }

    /**
     * 事件分布表。
     *
     * @param counts 按行为类型统计的次数
     * @return 行为分布，按次数倒序
     */
    public static List<BehaviorCount> behaviors(Map<String, Integer> counts) {
        return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .map(entry -> new BehaviorCount(
                        entry.getKey(),
                        labelOf(entry.getKey()),
                        entry.getValue()))
                .toList();
    }

    private static String labelOf(String type) {
        try {
            return UserEventType.valueOf(type).label();
        } catch (IllegalArgumentException exception) {
            return type;
        }
    }

    private static String label(InterestFeature feature) {
        String name = feature.targetName();
        if (name != null && !name.isBlank()) {
            return name;
        }
        return feature.targetType().label() + "·" + feature.targetId();
    }

    private static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }
}
