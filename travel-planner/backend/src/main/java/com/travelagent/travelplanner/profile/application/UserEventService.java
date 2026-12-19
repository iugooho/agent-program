package com.travelagent.travelplanner.profile.application;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.profile.config.ProfileProperties;
import com.travelagent.travelplanner.profile.domain.ProfileRepository;
import com.travelagent.travelplanner.profile.domain.ProfileTargetType;
import com.travelagent.travelplanner.profile.domain.UserEvent;
import com.travelagent.travelplanner.profile.domain.UserEventCommand;
import com.travelagent.travelplanner.profile.domain.UserEventDraft;
import com.travelagent.travelplanner.profile.domain.UserEventType;
import com.travelagent.travelplanner.stats.application.StatsEventRecorder;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 埋点采集用例：校验上报、写事件流水、实时累加兴趣特征。
 *
 * <p>特征累加与事件写入在同一个事务里，读完一条事件对应的特征就是最新的，
 * 因此画像不需要等定时任务，属于写时计算。</p>
 */
@Service
public class UserEventService {

    private static final Logger log = LoggerFactory.getLogger(UserEventService.class);

    private final ProfileRepository repository;
    private final ProfileProperties properties;
    private final UserPortraitService profileService;
    private final StatsEventRecorder statsEventRecorder;

    /**
     * 创建采集服务。
     *
     * @param repository 画像仓储
     * @param properties 画像配置
     * @param profileService 画像读服务，用于写后失效缓存
     * @param statsEventRecorder 大屏统计埋点
     */
    public UserEventService(
            ProfileRepository repository,
            ProfileProperties properties,
            UserPortraitService profileService,
            StatsEventRecorder statsEventRecorder) {
        this.repository = repository;
        this.properties = properties;
        this.profileService = profileService;
        this.statsEventRecorder = statsEventRecorder;
    }

    /**
     * 批量接收行为事件。
     *
     * @param userId 用户主键
     * @param commands 事件命令
     * @return 接收条数
     */
    @Transactional(rollbackFor = Exception.class)
    public int record(long userId, List<UserEventCommand> commands) {
        validate(commands);
        int todayCount = repository.countEventsSince(userId, LocalDate.now().atStartOfDay());
        if (todayCount + commands.size() > properties.maxEventsPerDay()) {
            throw new BusinessException(ErrorCode.RATE_LIMITED, "今日埋点数量已达上限，请明天再试");
        }
        LocalDateTime now = LocalDateTime.now();
        for (UserEventCommand command : commands) {
            recordOne(userId, command, now);
        }
        repository.upsertSnapshot(userId, repository.countEvents(userId), repository.lastEventAt(userId));
        profileService.invalidate(userId);
        return commands.size();
    }

    /**
     * 查询最近的行为事件。
     *
     * @param userId 用户主键
     * @param limit 条数，最多 50
     * @return 事件列表
     */
    public List<UserEvent> recent(long userId, int limit) {
        int safeLimit = Math.min(Math.max(1, limit), 50);
        return repository.recentEvents(userId, safeLimit);
    }

    private void recordOne(long userId, UserEventCommand command, LocalDateTime now) {
        UserEventType type = parseType(command.type());
        ProfileTargetType targetType = parseTargetType(command.targetType());
        String targetId = trimToNull(command.targetId());
        if (targetId == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "targetId 不能为空");
        }
        if (targetId.length() > 64) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "targetId 不能超过 64 个字符");
        }
        String targetName = trimToNull(command.targetName());
        if (targetName != null && targetName.length() > 200) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "targetName 不能超过 200 个字符");
        }
        Integer dwellMs = normalizeDwell(type, command.dwellMs());
        UserEventDraft draft = new UserEventDraft(
                userId, type, targetType, targetId, targetName, dwellMs, command.clientTime());
        repository.append(draft);
        repository.increaseFeature(userId, draft, scoreOf(type, dwellMs), now);
        if (type == UserEventType.EXPORT) {
            recordExport(userId, targetId);
        }
    }

    /** 导出统计失败不能回滚用户行为流水。 */
    private void recordExport(long userId, String format) {
        try {
            statsEventRecorder.recordExportCompleted(format, userId);
        } catch (RuntimeException exception) {
            log.warn("导出统计埋点失败：{}", exception.getMessage());
        }
    }

    private void validate(List<UserEventCommand> commands) {
        if (commands == null || commands.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "至少上报一条事件");
        }
        int batchLimit = Math.max(1, properties.batchLimit());
        if (commands.size() > batchLimit) {
            throw new BusinessException(
                    ErrorCode.PARAM_INVALID, "单次最多上报 " + batchLimit + " 条事件");
        }
    }

    private Integer normalizeDwell(UserEventType type, Integer dwellMs) {
        if (type != UserEventType.DWELL) {
            return null;
        }
        int value = dwellMs == null ? 0 : dwellMs;
        if (value < 0 || value > 86_400_000) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "停留时长必须在 0 到 24 小时之间");
        }
        return value;
    }

    private double scoreOf(UserEventType type, Integer dwellMs) {
        if (type != UserEventType.DWELL) {
            return type.weight();
        }
        double minutes = Math.min(
                (dwellMs == null ? 0 : dwellMs) / 60_000.0,
                Math.max(0, properties.dwellMaxMinutes()));
        return minutes * properties.dwellScorePerMinute();
    }

    private UserEventType parseType(String value) {
        try {
            return UserEventType.valueOf(value == null ? "" : value.trim().toUpperCase());
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "不支持的行为类型: " + value);
        }
    }

    private ProfileTargetType parseTargetType(String value) {
        try {
            return ProfileTargetType.valueOf(value == null ? "" : value.trim().toUpperCase());
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "不支持的对象类型: " + value);
        }
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
