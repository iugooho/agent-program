package com.travelagent.travelplanner.profile.domain;

import java.time.LocalDateTime;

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
}
