package com.travelagent.travelplanner.profile.application;

import com.travelagent.travelplanner.admin.domain.AdminModels.PageResult;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.common.security.SensitiveFieldCipher;
import com.travelagent.travelplanner.profile.config.ProfileProperties;
import com.travelagent.travelplanner.profile.domain.InterestFeature;
import com.travelagent.travelplanner.profile.domain.PortraitUser;
import com.travelagent.travelplanner.profile.domain.ProfileRepository;
import com.travelagent.travelplanner.profile.domain.UserEvent;
import com.travelagent.travelplanner.profile.domain.UserProfile;
import com.travelagent.travelplanner.profile.infrastructure.persistence.AdminPortraitMapper;
import com.travelagent.travelplanner.profile.infrastructure.persistence.PortraitUserRow;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 后台用户画像查询。
 *
 * <p>两个层次刻意不同：列表页每个用户只取前 3 条兴趣，省掉整表聚合；
 * 详情页才走完整的 {@link UserPortraitService}，拿到和「我自己的画像」完全一致的分数。
 * 衰减公式都在 {@link InterestFeature#decayedBy} 里，两处不会算出不同结果。</p>
 */
@Service
public class AdminPortraitService {

    /** 单页最大条数。 */
    private static final int MAX_PAGE_SIZE = 100;
    /** 列表里每个用户展示几条兴趣。 */
    private static final int LIST_TAG_LIMIT = 3;
    /** 详情里最多回多少条最近行为。 */
    private static final int DETAIL_EVENT_LIMIT = 20;

    private final AdminPortraitMapper mapper;
    private final ProfileRepository repository;
    private final UserPortraitService portraitService;
    private final ProfileProperties properties;
    private final SensitiveFieldCipher cipher;

    /**
     * 创建后台画像查询服务。
     *
     * @param mapper 后台画像 Mapper
     * @param repository 画像仓储
     * @param portraitService 画像读服务，详情页复用
     * @param properties 画像配置
     */
    public AdminPortraitService(
            AdminPortraitMapper mapper,
            ProfileRepository repository,
            UserPortraitService portraitService,
            ProfileProperties properties) {
        this(mapper, repository, portraitService, properties, SensitiveFieldCipher.disabled());
    }

    /**
     * 创建后台画像查询服务（带敏感字段查找指纹）。
     *
     * @param mapper 后台画像 Mapper
     * @param repository 画像仓储
     * @param portraitService 画像读服务，详情页复用
     * @param properties 画像配置
     * @param cipher 敏感字段加解密器
     */
    @Autowired
    public AdminPortraitService(
            AdminPortraitMapper mapper,
            ProfileRepository repository,
            UserPortraitService portraitService,
            ProfileProperties properties,
            SensitiveFieldCipher cipher) {
        this.mapper = mapper;
        this.repository = repository;
        this.portraitService = portraitService;
        this.properties = properties;
        this.cipher = cipher;
    }

    /**
     * 分页查询用户画像概览。
     *
     * @param keyword 账号 / 昵称 / 邮箱关键字，可为空
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 分页结果，按累计行为数倒序
     */
    public PageResult<PortraitUser> page(String keyword, int page, int size) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        String safeKeyword = trimToNull(keyword);
        LocalDateTime since = LocalDateTime.now().minusDays(7);
        String emailHash = emailHash(safeKeyword);
        List<PortraitUserRow> rows = mapper.pageUsers(
                safeKeyword, since, emailHash, safeSize, (safePage - 1) * safeSize);
        long total = mapper.countUsers(safeKeyword, emailHash);
        return new PageResult<>(
                rows.stream().map(this::toSummary).toList(), total, safePage, safeSize);
    }

    /** 关键字看起来是完整邮箱时计算查找指纹；加密未开启时指纹为 null，仍旧走明文 LIKE。 */
    private String emailHash(String keyword) {
        if (keyword == null || keyword.indexOf('@') < 0) {
            return null;
        }
        return cipher.hash(keyword);
    }

    /**
     * 查询单个用户的完整画像。
     *
     * @param userId 用户主键
     * @return 画像详情
     */
    public PortraitUser.Detail detail(long userId) {
        PortraitUserRow row = mapper.findUser(userId, LocalDateTime.now().minusDays(7));
        if (row == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "用户不存在或已注销");
        }
        UserProfile profile = portraitService.profile(userId);
        List<UserEvent> events = repository.recentEvents(userId, DETAIL_EVENT_LIMIT);
        PortraitUser user = new PortraitUser(
                row.userId(),
                row.username(),
                row.nickname(),
                row.avatarUrl(),
                profile.totalEvents(),
                profile.recent7dEvents(),
                profile.lastEventAt(),
                profile.tags());
        return new PortraitUser.Detail(user, profile.behaviors(), events, profile.generatedAt());
    }

    /** 列表行 → 概览：只保留前几条兴趣，百分比相对该用户自己的最高分。 */
    private PortraitUser toSummary(PortraitUserRow row) {
        LocalDateTime now = LocalDateTime.now();
        List<InterestFeature> features = repository.features(row.userId(), LIST_TAG_LIMIT)
                .stream()
                .map(feature -> feature.decayedBy(properties.halfLifeDays(), now))
                .sorted(Comparator.comparingDouble(InterestFeature::score).reversed())
                .toList();
        double max = features.stream().mapToDouble(InterestFeature::score).max().orElse(0);
        List<UserProfile.InterestTag> tags = features.stream()
                .map(feature -> new UserProfile.InterestTag(
                        label(feature),
                        feature.targetType().name(),
                        Math.round(feature.score() * 100) / 100.0,
                        max <= 0 ? 0 : (int) Math.round(feature.score() * 100 / max)))
                .toList();
        return new PortraitUser(
                row.userId(),
                row.username(),
                row.nickname(),
                row.avatarUrl(),
                row.eventCount(),
                row.recent7dCount(),
                row.lastEventAt(),
                tags);
    }

    private String label(InterestFeature feature) {
        String name = feature.targetName();
        if (name != null && !name.isBlank()) {
            return name;
        }
        return feature.targetType().label() + "·" + feature.targetId();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
