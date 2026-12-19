package com.travelagent.travelplanner.itinerary.application.engine;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.itinerary.application.TravelDataGateway;
import com.travelagent.travelplanner.itinerary.application.TravelPlanService;
import com.travelagent.travelplanner.itinerary.domain.DayPlan;
import com.travelagent.travelplanner.itinerary.domain.Itinerary;
import com.travelagent.travelplanner.itinerary.domain.SavedTravelPlan;
import com.travelagent.travelplanner.itinerary.domain.ToolEvidence;
import com.travelagent.travelplanner.itinerary.domain.TripRequest;
import com.travelagent.travelplanner.itinerary.domain.plan.AttractionCandidate;
import com.travelagent.travelplanner.itinerary.domain.plan.BudgetBreakdown;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportFile;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportFileType;
import com.travelagent.travelplanner.itinerary.domain.plan.HotelPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItem;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItemType;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportStatus;
import com.travelagent.travelplanner.itinerary.domain.plan.IntensityLevel;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryPatch;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryRequirement;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryStatus;
import com.travelagent.travelplanner.itinerary.domain.plan.ItinerarySummary;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryVersionSummary;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryWarning;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTask;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTaskStatus;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTaskType;
import com.travelagent.travelplanner.itinerary.domain.plan.SavedItinerary;
import com.travelagent.travelplanner.itinerary.domain.plan.ToolEvidenceRef;
import com.travelagent.travelplanner.itinerary.domain.plan.TripDayPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;
import com.travelagent.travelplanner.rbac.application.AuditTrail;
import com.travelagent.travelplanner.rbac.application.RbacDataScopeService;
import com.travelagent.travelplanner.rbac.domain.RbacDataScope;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 行程应用服务：串起查询、编辑、版本与导出编排。
 *
 * <p>本服务不生成自然语言、不调用模型；它只接受结构化行程与结构化编辑指令，负责校验、算预算、
 * 写库与升版本。</p>
 */
@Service
public class ItineraryApplicationService {

    private final ItineraryRepository itineraryRepository;
    private final PlanningTaskRepository planningTaskRepository;
    private final ExportFileRepository exportFileRepository;
    private final ItineraryScheduler scheduler;
    private final BudgetCalculator budgetCalculator;
    private final ConflictValidator conflictValidator;
    private final IncrementalRecomputer recomputer;
    private final ItineraryEngineSettings settings;
    private final RbacDataScopeService dataScopeService;
    private final TravelDataGateway travelDataGateway;
    private final ExportTaskDispatcher exportTaskDispatcher;
    private final ExportFileStorage exportFileStorage;
    private final TravelPlanService travelPlanService;
    private final AuditTrail auditTrail;

    /**
     * 创建行程应用服务。
     *
     * @param itineraryRepository 行程仓储
     * @param planningTaskRepository 任务仓储
     * @param exportFileRepository 导出文件仓储
     * @param scheduler 排期引擎
     * @param budgetCalculator 预算计算器
     * @param conflictValidator 冲突校验器
     * @param recomputer 增量重算器
     * @param settings 引擎配置
     * @param dataScopeService 数据范围服务
     * @param travelDataGateway 旅行事实数据端口
     * @param exportTaskDispatcher 导出任务派发端口
     * @param exportFileStorage 导出文件存储端口
     * @param travelPlanService 旅行计划服务
     * @param auditTrail 业务操作审计
     */
    public ItineraryApplicationService(
            ItineraryRepository itineraryRepository,
            PlanningTaskRepository planningTaskRepository,
            ExportFileRepository exportFileRepository,
            ItineraryScheduler scheduler,
            BudgetCalculator budgetCalculator,
            ConflictValidator conflictValidator,
            IncrementalRecomputer recomputer,
            ItineraryEngineSettings settings,
            RbacDataScopeService dataScopeService,
            TravelDataGateway travelDataGateway,
            ExportTaskDispatcher exportTaskDispatcher,
            ExportFileStorage exportFileStorage,
            TravelPlanService travelPlanService,
            AuditTrail auditTrail) {
        this.itineraryRepository = itineraryRepository;
        this.planningTaskRepository = planningTaskRepository;
        this.exportFileRepository = exportFileRepository;
        this.scheduler = scheduler;
        this.budgetCalculator = budgetCalculator;
        this.conflictValidator = conflictValidator;
        this.recomputer = recomputer;
        this.settings = settings;
        this.dataScopeService = dataScopeService;
        this.travelDataGateway = travelDataGateway;
        this.exportTaskDispatcher = exportTaskDispatcher;
        this.exportFileStorage = exportFileStorage;
        this.travelPlanService = travelPlanService;
        this.auditTrail = auditTrail;
    }

    /**
     * keyset 分页查询我的行程。
     *
     * @param userId 当前用户
     * @param keyword 关键词，可为空
     * @param cursor 游标，可为空
     * @param size 页大小，可为空
     * @return 分页结果
     */
    public ItineraryPage list(long userId, String keyword, Long cursor, Integer size) {
        int limit = normalizePageSize(size);
        RbacDataScope scope = dataScopeService.resolve(userId);
        List<ItinerarySummary> rows = itineraryRepository.search(
                userId,
                scope.allData(),
                scope.selfAllowed(),
                scope.departmentIds(),
                normalizeKeyword(keyword),
                cursor,
                limit + 1);
        boolean hasMore = rows.size() > limit;
        List<ItinerarySummary> items = hasMore ? rows.subList(0, limit) : rows;
        Long nextCursor = hasMore && !items.isEmpty() ? items.get(items.size() - 1).id() : null;
        return new ItineraryPage(items, nextCursor, hasMore);
    }

    /**
     * 查询行程详情。
     *
     * @param userId 当前用户
     * @param itineraryId 行程主键
     * @return 行程快照
     */
    public SavedItinerary detail(long userId, long itineraryId) {
        return requireAccessible(userId, itineraryId);
    }

    /**
     * 删除行程，级联清理明细行。
     *
     * @param userId 当前用户
     * @param itineraryId 行程主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void delete(long userId, long itineraryId) {
        SavedItinerary current = requireAccessible(userId, itineraryId);
        if (itineraryRepository.deleteByRequest(current.tripRequestId()) == 0) {
            throw new BusinessException(ErrorCode.ITINERARY_NOT_FOUND);
        }
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("title", current.itinerary() == null ? null : current.itinerary().title());
        before.put("ownerId", current.ownerId());
        before.put("departmentId", current.departmentId());
        before.put("version", current.version());
        auditTrail.record("ITINERARY", current.id(), "ITINERARY_DELETE", before, null);
    }

    /**
     * 手动编辑行程并生成新版本。
     *
     * @param userId 当前用户
     * @param itineraryId 行程主键
     * @param expectedVersion 客户端持有的版本号
     * @param operations 编辑操作
     * @return 新版本快照
     */
    @Transactional(rollbackFor = Exception.class)
    public SavedItinerary patch(
            long userId,
            long itineraryId,
            int expectedVersion,
            List<ItineraryPatch> operations) {
        SavedItinerary current = requireAccessible(userId, itineraryId);
        if (operations == null || operations.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "编辑操作不能为空");
        }
        ItineraryRequirement requirement = requirementOf(current);
        List<AttractionCandidate> candidates = candidatesFor(requirement);
        IncrementalRecomputer.RecomputeResult result = recomputer.apply(
                current.itinerary(), requirement, operations, candidates, List.of());
        TripItinerary validated = validateAndRecalculate(result.itinerary(), requirement);
        SavedItinerary saved = persistNewVersion(current, validated, expectedVersion);
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("version", current.version());
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("version", saved.version());
        after.put("operations", operations.size());
        auditTrail.record("ITINERARY", current.id(), "ITINERARY_EDIT", before, after);
        return saved;
    }

    /**
     * 增量重算：只重排受影响日期，未受影响的日期保持原样。
     *
     * @param userId 当前用户
     * @param itineraryId 行程主键
     * @param expectedVersion 客户端持有的版本号
     * @param operations 可选编辑操作，为空时按天修复时间轴
     * @return 新版本快照
     */
    @Transactional(rollbackFor = Exception.class)
    public SavedItinerary optimize(
            long userId,
            long itineraryId,
            int expectedVersion,
            List<ItineraryPatch> operations) {
        SavedItinerary current = requireAccessible(userId, itineraryId);
        ItineraryRequirement requirement = requirementOf(current);
        TripItinerary working = current.itinerary();
        if (operations != null && !operations.isEmpty()) {
            List<AttractionCandidate> candidates = candidatesFor(requirement);
            working = recomputer.apply(working, requirement, operations, candidates, List.of()).itinerary();
        } else {
            List<TripDayPlan> repaired = new ArrayList<>();
            for (TripDayPlan day : working.days()) {
                repaired.add(scheduler.rescheduleDay(day));
            }
            working = working.withDays(repaired);
        }
        TripItinerary validated = validateAndRecalculate(working, requirement);
        SavedItinerary saved = persistNewVersion(current, validated, expectedVersion);
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("version", current.version());
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("version", saved.version());
        after.put("operations", operations == null ? 0 : operations.size());
        auditTrail.record("ITINERARY", current.id(), "ITINERARY_OPTIMIZE", before, after);
        return saved;
    }

    /**
     * 查询历史版本列表。
     *
     * @param userId 当前用户
     * @param itineraryId 行程主键
     * @return 版本摘要
     */
    public List<ItineraryVersionSummary> versions(long userId, long itineraryId) {
        SavedItinerary current = requireAccessible(userId, itineraryId);
        return itineraryRepository.findVersions(current.id());
    }

    /**
     * 创建导出任务。
     *
     * @param userId 当前用户
     * @param itineraryId 行程主键
     * @param type 导出类型
     * @return 待处理的导出记录
     */
    @Transactional(rollbackFor = Exception.class)
    public ExportFile requestExport(long userId, long itineraryId, ExportFileType type) {
        SavedItinerary itinerary = requireAccessible(userId, itineraryId);
        String taskId = UUID.randomUUID().toString();
        PlanningTask task = planningTaskRepository.insert(new PlanningTask(
                0L, taskId, itinerary.id(), userId, PlanningTaskType.EXPORT,
                PlanningTaskStatus.PENDING, "QUEUED", 0, "导出任务已排队", null, null, null, null));
        ExportFile file = exportFileRepository.insert(new ExportFile(
                0L, taskId, itinerary.id(), itinerary.version(), userId, type,
                null, defaultFileName(itinerary, type), type.contentType(), 0L, null, null,
                ExportStatus.PENDING, null, null, null));
        planningTaskRepository.updateProgress(
                task.taskId(), "RENDER", 10, PlanningTaskStatus.RUNNING, "开始渲染", null, null);
        // 必须等事务提交后再派发：异步线程用独立连接读库，太早读不到尚未提交的任务行。
        dispatchAfterCommit(taskId);
        return file;
    }

    /** 事务提交后派发导出任务；无事务上下文时直接派发。 */
    private void dispatchAfterCommit(String taskId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    exportTaskDispatcher.dispatch(taskId);
                }
            });
        } else {
            exportTaskDispatcher.dispatch(taskId);
        }
    }

    /**
     * 查询导出任务进度。
     *
     * @param userId 当前用户
     * @param taskId 任务标识
     * @return 任务
     */
    public PlanningTask task(long userId, String taskId) {
        PlanningTask task = planningTaskRepository.findByTaskId(taskId)
                .orElseThrow(() -> new BusinessException(ErrorCode.EXPORT_TASK_NOT_FOUND));
        if (task.ownerId() != userId) {
            throw new BusinessException(ErrorCode.EXPORT_TASK_NOT_FOUND);
        }
        return task;
    }

    /**
     * 查询导出文件与临时下载地址。
     *
     * @param userId 当前用户
     * @param fileId 文件主键
     * @return 导出记录
     */
    public ExportFile file(long userId, long fileId) {
        ExportFile file = exportFileRepository.findById(fileId)
                .orElseThrow(() -> new BusinessException(ErrorCode.EXPORT_FILE_NOT_FOUND));
        if (file.ownerId() != userId) {
            throw new BusinessException(ErrorCode.EXPORT_FILE_NOT_FOUND);
        }
        return file;
    }

    /**
     * 查询任务对应的导出文件，任务尚未产出文件时返回 null。
     *
     * @param task 规划任务
     * @return 导出文件，可为 null
     */
    public ExportFile fileOfTask(PlanningTask task) {
        return exportFileRepository.findByTaskId(task.taskId()).orElse(null);
    }

    /**
     * 下载导出文件内容，校验临时下载令牌与过期时间。
     *
     * @param fileId 文件主键
     * @param token 临时下载令牌
     * @return 文件与内容
     */
    public ExportDownload download(long fileId, String token) {
        ExportFile file = exportFileRepository.findById(fileId)
                .orElseThrow(() -> new BusinessException(ErrorCode.EXPORT_FILE_NOT_FOUND));
        LocalDateTime now = LocalDateTime.now();
        if (!file.downloadable(now)) {
            throw new BusinessException(ErrorCode.EXPORT_FILE_NOT_FOUND);
        }
        if (token == null || token.isBlank() || file.downloadToken() == null
                || !MessageDigest.isEqual(
                        token.getBytes(StandardCharsets.UTF_8),
                        file.downloadToken().getBytes(StandardCharsets.UTF_8))) {
            throw new BusinessException(ErrorCode.EXPORT_FILE_NOT_FOUND);
        }
        byte[] content = exportFileStorage.load(file.storagePath());
        return new ExportDownload(file, content);
    }

    /**
     * 查询分享出去的行程。
     *
     * @param shareToken 分享令牌
     * @return 行程快照
     */
    public SavedItinerary shared(String shareToken) {
        return itineraryRepository.findByShareToken(shareToken)
                .orElseThrow(() -> new BusinessException(ErrorCode.SHARE_LINK_INVALID));
    }

    /**
     * 生成或返回分享令牌。
     *
     * @param userId 当前用户
     * @param itineraryId 行程主键
     * @return 分享令牌
     */
    @Transactional(rollbackFor = Exception.class)
    public String share(long userId, long itineraryId) {
        SavedItinerary itinerary = requireAccessible(userId, itineraryId);
        if (itinerary.shareToken() != null && !itinerary.shareToken().isBlank()) {
            return itinerary.shareToken();
        }
        String token = UUID.randomUUID().toString().replace("-", "");
        itineraryRepository.updateShareToken(itinerary.id(), token);
        // 只记"打开了分享"，不把令牌本身写进审计——审计日志不该变成一条后门。
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("shareEnabled", true);
        after.put("title", itinerary.itinerary() == null ? null : itinerary.itinerary().title());
        auditTrail.record("ITINERARY", itinerary.id(), "ITINERARY_SHARE", null, after);
        return token;
    }

    /**
     * 把一次已有的规划结果采纳为行程，用于打通"生成 -> 管理 -> 导出"链路。
     *
     * <p>同一份规划重复采纳时返回已有行程，不产生新版本。采纳时按新引擎规则重算预算与告警，
     * 旧计划的住宿金额会按天均摊进当天酒店。</p>
     *
     * @param userId 当前用户
     * @param planId 旧规划主键
     * @return 新建或已有的行程
     */
    @Transactional(rollbackFor = Exception.class)
    public SavedItinerary adopt(long userId, long planId) {
        Optional<SavedItinerary> existing = itineraryRepository.findCurrentByRequest(planId);
        if (existing.isPresent()) {
            return existing.get();
        }
        SavedTravelPlan plan = travelPlanService.requireVisible(userId, planId);
        ItineraryRequirement requirement = requirementOfPlan(plan);
        TripItinerary validated = validateAndRecalculate(convertPlan(plan, requirement), requirement);
        SavedItinerary saved = itineraryRepository.insert(new SavedItinerary(
                0L,
                planId,
                plan.ownerId(),
                plan.departmentId(),
                1,
                ItineraryStatus.READY,
                true,
                validated.budget().total(),
                validated.title(),
                validated,
                null,
                null,
                null));
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("title", validated.title());
        after.put("planId", planId);
        after.put("version", 1);
        auditTrail.record("ITINERARY", saved.id(), "ITINERARY_ADOPT", null, after);
        return saved;
    }

    private ItineraryRequirement requirementOfPlan(SavedTravelPlan plan) {
        TripRequest request = plan.request();
        return new ItineraryRequirement(
                plan.itinerary().title(),
                request.departureCity(),
                request.destinations(),
                request.startDate() == null ? null : request.startDate().toString(),
                Math.max(request.days(), 1),
                Math.max(request.travelers(), 1),
                request.budget(),
                IntensityLevel.fromStyles(request.travelStyles()),
                request.forbiddenItems(),
                request.foodPreferences());
    }

    private TripItinerary convertPlan(SavedTravelPlan plan, ItineraryRequirement requirement) {
        Itinerary source = plan.itinerary();
        int nights = Math.max(source.days().size() - 1, 0);
        int rooms = Math.max((requirement.travelers() + 1) / 2, 1);
        BigDecimal accommodation = source.budgetSummary() == null
                || source.budgetSummary().accommodationAndTransport() == null
                ? BigDecimal.ZERO
                : source.budgetSummary().accommodationAndTransport();
        BigDecimal nightly = nights > 0
                ? accommodation.divide(BigDecimal.valueOf((long) nights * rooms), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        List<TripDayPlan> days = new ArrayList<>();
        for (DayPlan day : source.days()) {
            List<ItineraryItem> items = new ArrayList<>();
            int seq = 1;
            for (com.travelagent.travelplanner.itinerary.domain.ItineraryItem raw : day.items()) {
                items.add(new ItineraryItem(
                        0L,
                        day.dayNumber(),
                        seq++,
                        itemTypeOf(raw.type()),
                        raw.title(),
                        timeText(raw.startTime()),
                        timeText(raw.endTime()),
                        raw.location(),
                        raw.estimatedCost() == null ? BigDecimal.ZERO.setScale(2) : raw.estimatedCost(),
                        false,
                        raw.notes()));
            }
            boolean lastDay = day.dayNumber() >= source.days().size();
            HotelPlan hotel = lastDay || nightly.signum() <= 0
                    ? null
                    : new HotelPlan(day.city() + "住宿（沿用规划）", null, nightly,
                    dateText(day.date()), dateText(day.date() == null ? null : day.date().plusDays(1)), null);
            days.add(new TripDayPlan(
                    day.dayNumber(),
                    dateText(day.date()),
                    day.city(),
                    hotel,
                    hotel == null ? List.of() : List.of(hotel),
                    null,
                    requirement.intensity(),
                    items,
                    day.notes() == null || day.notes().isEmpty() ? null : String.join("；", day.notes())));
        }
        List<ToolEvidenceRef> evidences = new ArrayList<>();
        if (source.evidences() != null) {
            for (ToolEvidence evidence : source.evidences()) {
                evidences.add(new ToolEvidenceRef(evidence.source(), evidence.description(), null));
            }
        }
        return new TripItinerary(
                source.title(),
                source.title(),
                requirement.startDate(),
                Math.max(days.size(), 1),
                requirement.travelers(),
                requirement.destinations() == null ? List.of() : requirement.destinations(),
                days,
                null,
                List.of(),
                evidences);
    }

    private static ItineraryItemType itemTypeOf(String type) {
        if (type == null || type.isBlank()) {
            return ItineraryItemType.ATTRACTION;
        }
        if (type.contains("餐") || type.contains("食")) {
            return ItineraryItemType.MEAL;
        }
        if (type.contains("住") || type.contains("酒店")) {
            return ItineraryItemType.HOTEL;
        }
        if (type.contains("车") || type.contains("交通") || type.contains("航")) {
            return ItineraryItemType.TRANSPORT;
        }
        if (type.contains("休")) {
            return ItineraryItemType.REST;
        }
        if (type.contains("购")) {
            return ItineraryItemType.SHOPPING;
        }
        return ItineraryItemType.ATTRACTION;
    }

    private static String timeText(LocalTime time) {
        if (time == null) {
            return null;
        }
        return String.format("%02d:%02d", time.getHour(), time.getMinute());
    }

    private static String dateText(LocalDate date) {
        return date == null ? null : date.toString();
    }

    private SavedItinerary persistNewVersion(
            SavedItinerary current,
            TripItinerary content,
            int expectedVersion) {
        if (current.version() != expectedVersion) {
            throw new BusinessException(ErrorCode.ITINERARY_VERSION_CONFLICT);
        }
        if (!itineraryRepository.closeCurrent(current.id(), expectedVersion)) {
            throw new BusinessException(ErrorCode.ITINERARY_VERSION_CONFLICT);
        }
        TripItinerary titled = content.withTitle(resolveTitle(current, content));
        SavedItinerary next = new SavedItinerary(
                0L,
                current.tripRequestId(),
                current.ownerId(),
                current.departmentId(),
                current.version() + 1,
                ItineraryStatus.READY,
                true,
                titled.budget().total(),
                titled.title(),
                titled,
                // 新版本不继承分享令牌：旧版本行仍持原令牌，两行同令牌会撞唯一索引（编辑必 500）。
                // 语义上也更合理——改了稿，旧分享链接仍指向旧版本快照。
                null,
                null,
                null);
        return itineraryRepository.insert(next);
    }

    private String resolveTitle(SavedItinerary current, TripItinerary content) {
        if (content.title() != null && !content.title().isBlank()) {
            return content.title();
        }
        if (current.title() != null && !current.title().isBlank()) {
            return current.title();
        }
        return "我的行程";
    }

    private TripItinerary validateAndRecalculate(TripItinerary content, ItineraryRequirement requirement) {
        BudgetBreakdown budget = budgetCalculator.calculate(content, requirement);
        TripItinerary withBudget = content.withBudget(budget);
        List<ItineraryWarning> warnings = conflictValidator.validate(withBudget, requirement);
        return withBudget.withWarnings(warnings);
    }

    private SavedItinerary requireAccessible(long userId, long itineraryId) {
        SavedItinerary found = itineraryRepository.findById(itineraryId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ITINERARY_NOT_FOUND));
        // 历史版本的 id 与当前版本的 id 不同：统一解析到同一条需求的当前版本，
        // 否则前端拿着列表里的旧 id 请求详情会读到过期数据，编辑也会一直撞 409。
        SavedItinerary itinerary = found.current()
                ? found
                : itineraryRepository.findCurrentByRequest(found.tripRequestId()).orElse(found);
        RbacDataScope scope = dataScopeService.resolve(userId);
        if (!dataScopeService.canAccess(userId, itinerary.ownerId(), itinerary.departmentId())) {
            throw new BusinessException(ErrorCode.ITINERARY_NOT_FOUND);
        }
        boolean owner = itinerary.ownerId() == userId;
        boolean inScope = scope.allData()
                || (owner && scope.selfAllowed())
                || (itinerary.departmentId() != null && scope.departmentIds().contains(itinerary.departmentId()));
        if (!owner && !inScope) {
            throw new BusinessException(ErrorCode.ITINERARY_NOT_FOUND);
        }
        return itinerary;
    }

    private ItineraryRequirement requirementOf(SavedItinerary saved) {
        TripItinerary itinerary = saved.itinerary();
        IntensityLevel intensity = itinerary.days().isEmpty()
                ? IntensityLevel.BALANCED
                : Optional.ofNullable(itinerary.days().get(0).intensity()).orElse(IntensityLevel.BALANCED);
        return new ItineraryRequirement(
                itinerary.title(),
                itinerary.destinations().isEmpty() ? null : itinerary.destinations().get(0),
                itinerary.destinations(),
                itinerary.startDate(),
                itinerary.totalDays(),
                itinerary.travelers(),
                itinerary.budget().budgetLimit(),
                intensity,
                List.of(),
                List.of());
    }

    private List<AttractionCandidate> candidatesFor(ItineraryRequirement requirement) {
        try {
            TravelDataGateway.TravelContext context = travelDataGateway.collect(new com.travelagent.travelplanner
                    .itinerary.domain.TripRequest(
                    requirement.departureCity(),
                    requirement.destinations(),
                    parseDate(requirement.startDate()),
                    Math.max(requirement.days(), 1),
                    Math.max(requirement.travelers(), 1),
                    requirement.budget(),
                    List.of(),
                    null,
                    List.of(),
                    requirement.forbiddenItems(),
                    List.of()));
            List<AttractionCandidate> candidates = new ArrayList<>();
            for (TravelDataGateway.AttractionFact fact : context.attractions()) {
                candidates.add(new AttractionCandidate(
                        fact.city(),
                        fact.name(),
                        fact.category(),
                        fact.address(),
                        fact.estimatedCost(),
                        null,
                        null,
                        settings.defaultVisitMinutes(),
                        false));
            }
            return candidates;
        } catch (RuntimeException exception) {
            return List.of();
        }
    }

    private String defaultFileName(SavedItinerary itinerary, ExportFileType type) {
        String base = itinerary.title() == null || itinerary.title().isBlank()
                ? "行程单"
                : itinerary.title().replaceAll("[\\\\/:*?\"<>|]", "_");
        return base + "-v" + itinerary.version() + "." + type.extension();
    }

    private LocalDate parseDate(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(text.trim());
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private int normalizePageSize(Integer size) {
        if (size == null || size <= 0) {
            return 20;
        }
        return Math.min(size, settings.maxPageSize());
    }

    private String normalizeKeyword(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        String trimmed = keyword.trim();
        return trimmed.length() > 64 ? trimmed.substring(0, 64) : trimmed;
    }

    /**
     * 返回下载地址有效期截止时间。
     *
     * @param now 当前时间
     * @return 过期时间
     */
    public LocalDateTime downloadExpiry(LocalDateTime now) {
        return now.plus(Duration.ofMinutes(settings.downloadUrlMinutes()));
    }

    /**
     * 归一化导出类型名，供接口层使用。
     *
     * @param text 类型名
     * @return 类型
     */
    public static ExportFileType parseType(String text) {
        if (text == null || text.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "导出类型不能为空");
        }
        try {
            return ExportFileType.valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "不支持的导出类型: " + text);
        }
    }

    /**
     * 导出下载结果。
     *
     * @param file 导出记录
     * @param content 文件内容
     */
    public record ExportDownload(ExportFile file, byte[] content) {
    }

    /**
     * 行程列表页结果。
     *
     * @param items 当前页
     * @param nextCursor 下一页游标
     * @param hasMore 是否还有更多
     */
    public record ItineraryPage(List<ItinerarySummary> items, Long nextCursor, boolean hasMore) {
    }

    /**
     * 供导出执行器复用的证据转换。
     *
     * @param itinerary 行程
     * @return 引用列表
     */
    public static List<ToolEvidenceRef> evidenceRefs(TripItinerary itinerary) {
        return itinerary.evidences();
    }

    /**
     * 读取预算总额，避免调用方直接依赖 BigDecimal 空值。
     *
     * @param itinerary 行程
     * @return 总额
     */
    public static BigDecimal totalCost(TripItinerary itinerary) {
        return itinerary.budget() == null ? BigDecimal.ZERO.setScale(2) : itinerary.budget().total();
    }
}
