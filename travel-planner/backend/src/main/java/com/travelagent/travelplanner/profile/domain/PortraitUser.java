package com.travelagent.travelplanner.profile.domain;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 后台看到的「一个用户的画像」。
 *
 * <p>和 {@link UserProfile} 的区别：那个是"我自己的画像"，只有兴趣与行为；
 * 这个是管理员视角，必须带上账号身份（谁），否则一屏画像分不清是谁的。</p>
 *
 * @param userId 用户主键
 * @param username 登录账号
 * @param nickname 昵称
 * @param avatarUrl 头像地址
 * @param totalEvents 累计行为数
 * @param recent7dEvents 近 7 天行为数
 * @param lastEventAt 最近一次行为时间
 * @param tags 兴趣标签（列表页只给前几条）
 */
public record PortraitUser(
        long userId,
        String username,
        String nickname,
        String avatarUrl,
        int totalEvents,
        int recent7dEvents,
        LocalDateTime lastEventAt,
        List<UserProfile.InterestTag> tags) {

    /**
     * 画像完整详情：基础信息 + 兴趣行为 + 最近流水。
     *
     * @param user 基础信息与兴趣标签
     * @param behaviors 行为分布
     * @param events 最近行为，按时间倒序
     * @param generatedAt 画像生成时间
     */
    public record Detail(
            PortraitUser user,
            List<UserProfile.BehaviorCount> behaviors,
            List<UserEvent> events,
            LocalDateTime generatedAt) {
    }
}
