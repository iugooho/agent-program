package com.travelagent.travelplanner.profile.api;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.travelagent.travelplanner.profile.domain.PortraitUser;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 后台用户画像响应。
 *
 * @param userId 用户主键
 * @param username 登录账号
 * @param nickname 昵称
 * @param avatarUrl 头像地址
 * @param totalEvents 累计行为数
 * @param recent7dEvents 近 7 天行为数
 * @param lastEventAt 最近一次行为时间
 * @param tags 兴趣标签
 */
@Schema(description = "后台用户画像")
public record PortraitUserResponse(
        long userId,
        String username,
        String nickname,
        String avatarUrl,
        int totalEvents,
        int recent7dEvents,
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss") LocalDateTime lastEventAt,
        List<ProfileResponse.TagView> tags) {

    /**
     * 由领域模型转换。
     *
     * @param user 领域模型
     * @return 响应
     */
    public static PortraitUserResponse from(PortraitUser user) {
        return new PortraitUserResponse(
                user.userId(),
                user.username(),
                user.nickname(),
                user.avatarUrl(),
                user.totalEvents(),
                user.recent7dEvents(),
                user.lastEventAt(),
                user.tags().stream()
                        .map(tag -> new ProfileResponse.TagView(
                                tag.name(), tag.targetType(), tag.score(), tag.percent()))
                        .toList());
    }

    /**
     * 画像详情响应。
     *
     * @param user 基础信息与兴趣标签
     * @param behaviors 行为分布
     * @param events 最近行为
     * @param generatedAt 画像生成时间
     */
    @Schema(description = "后台用户画像详情")
    public record DetailResponse(
            PortraitUserResponse user,
            List<ProfileResponse.BehaviorView> behaviors,
            List<EventView> events,
            @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss") LocalDateTime generatedAt) {

        /**
         * 由领域模型转换。
         *
         * @param detail 领域详情
         * @return 响应
         */
        public static DetailResponse from(PortraitUser.Detail detail) {
            return new DetailResponse(
                    PortraitUserResponse.from(detail.user()),
                    detail.behaviors().stream()
                            .map(item -> new ProfileResponse.BehaviorView(
                                    item.type(), item.label(), item.count()))
                            .toList(),
                    detail.events().stream().map(EventView::from).toList(),
                    detail.generatedAt());
        }
    }
}
