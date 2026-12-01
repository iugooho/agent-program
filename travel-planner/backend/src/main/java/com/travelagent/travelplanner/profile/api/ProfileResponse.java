package com.travelagent.travelplanner.profile.api;

import com.travelagent.travelplanner.profile.domain.UserProfile;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户画像响应。
 *
 * @param userId 用户主键
 * @param totalEvents 累计事件数
 * @param recent7dEvents 近 7 天事件数
 * @param tags 兴趣标签，按得分倒序
 * @param behaviors 行为分布
 * @param lastEventAt 最近一次行为时间
 * @param generatedAt 生成时间
 */
@Schema(description = "用户画像")
public record ProfileResponse(
        long userId,
        int totalEvents,
        int recent7dEvents,
        List<TagView> tags,
        List<BehaviorView> behaviors,
        LocalDateTime lastEventAt,
        LocalDateTime generatedAt) {

    /**
     * 兴趣标签。
     *
     * @param name 标签名
     * @param targetType 对象类型
     * @param score 衰减后的得分
     * @param percent 相对最高分的百分比
     */
    @Schema(description = "兴趣标签")
    public record TagView(String name, String targetType, double score, int percent) {
    }

    /**
     * 行为分布。
     *
     * @param type 行为类型
     * @param label 中文名
     * @param count 次数
     */
    @Schema(description = "行为分布")
    public record BehaviorView(String type, String label, int count) {
    }

    /**
     * 由领域画像转换。
     *
     * @param profile 领域画像
     * @return 响应
     */
    public static ProfileResponse from(UserProfile profile) {
        return new ProfileResponse(
                profile.userId(),
                profile.totalEvents(),
                profile.recent7dEvents(),
                profile.tags().stream()
                        .map(tag -> new TagView(
                                tag.name(), tag.targetType(), tag.score(), tag.percent()))
                        .toList(),
                profile.behaviors().stream()
                        .map(item -> new BehaviorView(item.type(), item.label(), item.count()))
                        .toList(),
                profile.lastEventAt(),
                profile.generatedAt());
    }
}
