package com.travelagent.travelplanner.profile.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 用户画像配置。
 *
 * @param batchLimit 单次上报的最多事件数
 * @param maxEventsPerDay 单用户每天最多接收的事件数，防止刷接口
 * @param dwellScorePerMinute 停留每分钟折算的得分
 * @param dwellMaxMinutes 单次停留折算得分的分钟上限
 * @param halfLifeDays 兴趣得分半衰期（天）
 * @param topTags 画像返回的标签数量
 * @param featureLimit 参与画像计算的特征条数
 * @param recentEventLimit 默认返回的最近事件条数
 * @param cacheTtl 画像缓存时间
 */
@ConfigurationProperties(prefix = "app.portrait")
public record ProfileProperties(
        int batchLimit,
        int maxEventsPerDay,
        double dwellScorePerMinute,
        double dwellMaxMinutes,
        double halfLifeDays,
        int topTags,
        int featureLimit,
        int recentEventLimit,
        Duration cacheTtl) {
}
