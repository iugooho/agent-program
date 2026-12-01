package com.travelagent.travelplanner.profile.infrastructure.persistence;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * user_interest_features 查询行。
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
 * @param score 累计得分
 * @param lastEventAt 最近行为时间
 */
public record InterestFeatureRow(
        long userId,
        String targetType,
        String targetId,
        String targetName,
        int clickCount,
        int likeCount,
        int favoriteCount,
        int shareCount,
        long dwellMs,
        BigDecimal score,
        LocalDateTime lastEventAt) {
}
