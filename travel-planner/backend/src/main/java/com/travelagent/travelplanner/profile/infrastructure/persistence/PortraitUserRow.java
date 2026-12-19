package com.travelagent.travelplanner.profile.infrastructure.persistence;

import java.time.LocalDateTime;

/**
 * 后台用户画像列表行：账号信息 + 行为计数。
 *
 * <p>计数直接从 user_events 现算，不用 user_profiles.total_events 快照：
 * 快照是写入后异步维护的，管理员看到的人数一旦对不上，很难解释是延迟还是丢数据。</p>
 *
 * @param userId 用户主键
 * @param username 登录账号
 * @param nickname 昵称
 * @param avatarUrl 头像地址
 * @param eventCount 累计行为数
 * @param recent7dCount 近 7 天行为数
 * @param lastEventAt 最近一次行为时间
 */
public record PortraitUserRow(
        long userId,
        String username,
        String nickname,
        String avatarUrl,
        int eventCount,
        int recent7dCount,
        LocalDateTime lastEventAt) {
}
