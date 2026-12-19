package com.travelagent.travelplanner.itinerary.application.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.itinerary.application.TravelDataGateway;
import com.travelagent.travelplanner.itinerary.application.TravelPlanService;
import com.travelagent.travelplanner.rbac.application.AuditTrail;
import com.travelagent.travelplanner.itinerary.domain.DayPlan;
import com.travelagent.travelplanner.itinerary.domain.Itinerary;
import com.travelagent.travelplanner.itinerary.domain.SavedTravelPlan;
import com.travelagent.travelplanner.itinerary.domain.TripRequest;
import com.travelagent.travelplanner.itinerary.domain.plan.BudgetBreakdown;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportFile;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportFileType;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportStatus;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryPatch;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryPatchOperation;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryStatus;
import com.travelagent.travelplanner.itinerary.domain.plan.ItinerarySummary;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryVersionSummary;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTask;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTaskStatus;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTaskType;
import com.travelagent.travelplanner.itinerary.domain.plan.SavedItinerary;
import com.travelagent.travelplanner.itinerary.domain.plan.TripDayPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;
import com.travelagent.travelplanner.rbac.application.RbacDataScopeService;
import com.travelagent.travelplanner.rbac.domain.RbacDataScope;
import com.travelagent.travelplanner.itinerary.domain.BudgetSummary;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItemType;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 行程应用服务编排测试：游标分页、越权判定、版本推进、导出任务与分享令牌。
 *
 * <p>引擎组件（排期、预算、校验、增量重算）用真实实例，仓储与外部端口用 Mockito 替身，
 * 因此这里验证的是"编排顺序与失败边界"，不是重算算法本身。</p>
 */
@ExtendWith(MockitoExtension.class)
class ItineraryApplicationServiceTest {

    private static final long USER = 7L;
    private static final long OTHER_USER = 99L;
    private static final long ITINERARY_ID = 5L;
    private static final long TRIP_REQUEST_ID = 100L;

    @Mock
    private ItineraryRepository itineraryRepository;
    @Mock
    private PlanningTaskRepository planningTaskRepository;
    @Mock
    private ExportFileRepository exportFileRepository;
    @Mock
    private RbacDataScopeService dataScopeService;
    @Mock
    private TravelDataGateway travelDataGateway;
    @Mock
    private ExportTaskDispatcher exportTaskDispatcher;
    @Mock
    private ExportFileStorage exportFileStorage;
    @Mock
    private TravelPlanService travelPlanService;
    @Mock
    private AuditTrail auditTrail;

    private ItineraryEngineSettings settings;
    private ItineraryScheduler scheduler;
    private BudgetCalculator budgetCalculator;
    private ItineraryApplicationService service;

    @BeforeEach
    void setUp() {
        settings = ItineraryEngineSettings.defaults();
        scheduler = new ItineraryScheduler(settings);
        budgetCalculator = new BudgetCalculator(settings);
        ConflictValidator conflictValidator = new ConflictValidator(settings);
        IncrementalRecomputer recomputer = new IncrementalRecomputer(scheduler, budgetCalculator);
        service = new ItineraryApplicationService(
                itineraryRepository,
                planningTaskRepository,
                exportFileRepository,
                scheduler,
                budgetCalculator,
                conflictValidator,
                recomputer,
                settings,
                dataScopeService,
                travelDataGateway,
                exportTaskDispatcher,
                exportFileStorage,
                travelPlanService,
                auditTrail);
    }

    @Test
    @DisplayName("采纳旧规划：首字母版本为 1，预算按新规则重算")
    void adoptsExistingPlan() {
        when(itineraryRepository.findCurrentByRequest(TRIP_REQUEST_ID)).thenReturn(Optional.empty());
        when(travelPlanService.requireVisible(USER, TRIP_REQUEST_ID)).thenReturn(legacyPlan());
        when(itineraryRepository.insert(any(SavedItinerary.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        SavedItinerary adopted = service.adopt(USER, TRIP_REQUEST_ID);

        assertEquals(1, adopted.version());
        assertTrue(adopted.current());
        assertEquals(ItineraryStatus.READY, adopted.status());
        assertEquals(TRIP_REQUEST_ID, adopted.tripRequestId());
        assertEquals(2, adopted.itinerary().days().size());
        assertEquals(2, adopted.itinerary().days().get(0).items().size());
        assertNotNull(adopted.itinerary().budget());
        assertTrue(adopted.itinerary().budget().total().signum() > 0);
        assertNotNull(adopted.itinerary().days().get(0).hotel());
        assertEquals(ItineraryItemType.MEAL, adopted.itinerary().days().get(0).items().get(1).type());
    }

    @Test
    @DisplayName("采纳旧规划：重复采纳返回已有行程，不再插入")
    void adoptIsIdempotent() {
        SavedItinerary existing = saved(ITINERARY_ID, USER);
        when(itineraryRepository.findCurrentByRequest(TRIP_REQUEST_ID)).thenReturn(Optional.of(existing));

        assertEquals(existing, service.adopt(USER, TRIP_REQUEST_ID));
        verify(itineraryRepository, never()).insert(any(SavedItinerary.class));
        verify(travelPlanService, never()).requireVisible(anyLong(), anyLong());
    }

    @Test
    @DisplayName("列表按游标翻页，多取一条用于判断 hasMore")
    void listsWithCursor() {
        stubScope(true, true, Set.of());
        when(itineraryRepository.search(eq(USER), anyBoolean(), anyBoolean(), anySet(), any(), any(), anyInt()))
                .thenReturn(List.of(summary(30L), summary(20L), summary(10L)));

        ItineraryApplicationService.ItineraryPage page = service.list(USER, null, null, 2);

        assertTrue(page.hasMore());
        assertEquals(2, page.items().size());
        assertEquals(Long.valueOf(20L), page.nextCursor());
        assertEquals(30L, page.items().get(0).id());
    }

    @Test
    @DisplayName("结果不足一页时 hasMore=false 且没有下一页游标")
    void lastPageHasNoCursor() {
        stubScope(true, true, Set.of());
        when(itineraryRepository.search(eq(USER), anyBoolean(), anyBoolean(), anySet(), any(), any(), anyInt()))
                .thenReturn(List.of(summary(9L)));

        ItineraryApplicationService.ItineraryPage page = service.list(USER, "杭州", 42L, null);

        assertFalse(page.hasMore());
        assertEquals(null, page.nextCursor());
        assertEquals(1, page.items().size());
    }

    @Test
    @DisplayName("别人且不在数据范围内的行程一律按 2000 处理，不泄露存在性")
    void rejectsInaccessibleItinerary() {
        when(itineraryRepository.findById(ITINERARY_ID)).thenReturn(Optional.of(saved(ITINERARY_ID, OTHER_USER)));
        stubScope(false, false, Set.of());
        when(dataScopeService.canAccess(USER, OTHER_USER, null)).thenReturn(false);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.detail(USER, ITINERARY_ID));

        assertEquals(ErrorCode.ITINERARY_NOT_FOUND, exception.errorCode());
    }

    @Test
    @DisplayName("同部门同事可读，取决于数据范围")
    void allowsDepartmentPeer() {
        SavedItinerary peer = saved(ITINERARY_ID, OTHER_USER, null, 3L);
        when(itineraryRepository.findById(ITINERARY_ID)).thenReturn(Optional.of(peer));
        stubScope(false, true, Set.of(3L));
        when(dataScopeService.canAccess(USER, OTHER_USER, 3L)).thenReturn(true);

        assertEquals(peer, service.detail(USER, ITINERARY_ID));
    }

    @Test
    @DisplayName("删除走仓储，返回 false 时按 2000 处理")
    void deletesItinerary() {
        when(itineraryRepository.findById(ITINERARY_ID)).thenReturn(Optional.of(saved(ITINERARY_ID, USER)));
        stubScope(true, true, Set.of());
        when(dataScopeService.canAccess(USER, USER, null)).thenReturn(true);
        when(itineraryRepository.deleteByRequest(TRIP_REQUEST_ID)).thenReturn(1);

        service.delete(USER, ITINERARY_ID);

        verify(itineraryRepository).deleteByRequest(TRIP_REQUEST_ID);
    }

    @Test
    @DisplayName("删除时仓储返回 false 抛 2000")
    void deleteFailsWhenRowGone() {
        when(itineraryRepository.findById(ITINERARY_ID)).thenReturn(Optional.of(saved(ITINERARY_ID, USER)));
        stubScope(true, true, Set.of());
        when(dataScopeService.canAccess(USER, USER, null)).thenReturn(true);
        when(itineraryRepository.deleteByRequest(TRIP_REQUEST_ID)).thenReturn(0);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.delete(USER, ITINERARY_ID));

        assertEquals(ErrorCode.ITINERARY_NOT_FOUND, exception.errorCode());
    }

    @Test
    @DisplayName("用历史版本 id 访问时解析到当前版本，不返回过期数据")
    void resolvesHistoricalIdToCurrentVersion() {
        LocalDateTime now = LocalDateTime.of(2026, 3, 20, 9, 0);
        SavedItinerary old = new SavedItinerary(ITINERARY_ID, TRIP_REQUEST_ID, USER, null, 1,
                ItineraryStatus.READY, false, new BigDecimal("1000.00"), "杭州两日行程",
                sampleItinerary(), null, now, now);
        SavedItinerary current = new SavedItinerary(ITINERARY_ID + 1, TRIP_REQUEST_ID, USER, null, 2,
                ItineraryStatus.READY, true, new BigDecimal("1600.00"), "杭州三日行程",
                sampleItinerary(), null, now, now);
        when(itineraryRepository.findById(ITINERARY_ID)).thenReturn(Optional.of(old));
        when(itineraryRepository.findCurrentByRequest(TRIP_REQUEST_ID)).thenReturn(Optional.of(current));
        stubScope(true, true, Set.of());
        when(dataScopeService.canAccess(USER, USER, null)).thenReturn(true);

        SavedItinerary detail = service.detail(USER, ITINERARY_ID);

        assertEquals(2, detail.version());
        assertEquals("杭州三日行程", detail.title());
    }

    @Test
    @DisplayName("编辑后版本号 +1 并关闭旧当前版本")
    void patchCreatesNextVersion() {
        SavedItinerary current = saved(ITINERARY_ID, USER);
        when(itineraryRepository.findById(ITINERARY_ID)).thenReturn(Optional.of(current));
        stubScope(true, true, Set.of());
        when(dataScopeService.canAccess(USER, USER, null)).thenReturn(true);
        when(itineraryRepository.closeCurrent(ITINERARY_ID, 1)).thenReturn(true);
        when(itineraryRepository.insert(any(SavedItinerary.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ItineraryPatch changeDays = new ItineraryPatch(
                ItineraryPatchOperation.CHANGE_DAYS, null, null, null, null, Map.of("days", 2));
        SavedItinerary next = service.patch(USER, ITINERARY_ID, 1, List.of(changeDays));

        assertEquals(2, next.version());
        assertTrue(next.current());
        assertEquals(ItineraryStatus.READY, next.status());
        assertEquals(TRIP_REQUEST_ID, next.tripRequestId());
        assertEquals(2, next.itinerary().days().size());
        verify(itineraryRepository).closeCurrent(ITINERARY_ID, 1);
    }

    @Test
    @DisplayName("客户端版本落后时返回 2002，且不写库")
    void patchRejectsStaleVersion() {
        when(itineraryRepository.findById(ITINERARY_ID)).thenReturn(Optional.of(saved(ITINERARY_ID, USER)));
        stubScope(true, true, Set.of());
        when(dataScopeService.canAccess(USER, USER, null)).thenReturn(true);

        ItineraryPatch changeDays = new ItineraryPatch(
                ItineraryPatchOperation.CHANGE_DAYS, null, null, null, null, Map.of("days", 2));
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.patch(USER, ITINERARY_ID, 9, List.of(changeDays)));

        assertEquals(ErrorCode.ITINERARY_VERSION_CONFLICT, exception.errorCode());
        verify(itineraryRepository, never()).closeCurrent(anyLong(), anyInt());
        verify(itineraryRepository, never()).insert(any(SavedItinerary.class));
    }

    @Test
    @DisplayName("CAS 关闭旧版本失败同样返回 2002")
    void patchRejectsWhenCasLoses() {
        when(itineraryRepository.findById(ITINERARY_ID)).thenReturn(Optional.of(saved(ITINERARY_ID, USER)));
        stubScope(true, true, Set.of());
        when(dataScopeService.canAccess(USER, USER, null)).thenReturn(true);
        when(itineraryRepository.closeCurrent(ITINERARY_ID, 1)).thenReturn(false);

        ItineraryPatch changeDays = new ItineraryPatch(
                ItineraryPatchOperation.CHANGE_DAYS, null, null, null, null, Map.of("days", 2));
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.patch(USER, ITINERARY_ID, 1, List.of(changeDays)));

        assertEquals(ErrorCode.ITINERARY_VERSION_CONFLICT, exception.errorCode());
    }

    @Test
    @DisplayName("编辑操作为空按 1000 处理")
    void patchRejectsEmptyOperations() {
        when(itineraryRepository.findById(ITINERARY_ID)).thenReturn(Optional.of(saved(ITINERARY_ID, USER)));
        stubScope(true, true, Set.of());
        when(dataScopeService.canAccess(USER, USER, null)).thenReturn(true);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.patch(USER, ITINERARY_ID, 1, List.of()));

        assertEquals(ErrorCode.PARAM_INVALID, exception.errorCode());
    }

    @Test
    @DisplayName("不带操作的重算只修复时间轴，不新增版本之外的语义变化")
    void optimizeRepairsTimeline() {
        SavedItinerary current = saved(ITINERARY_ID, USER);
        when(itineraryRepository.findById(ITINERARY_ID)).thenReturn(Optional.of(current));
        stubScope(true, true, Set.of());
        when(dataScopeService.canAccess(USER, USER, null)).thenReturn(true);
        when(itineraryRepository.closeCurrent(ITINERARY_ID, 1)).thenReturn(true);
        when(itineraryRepository.insert(any(SavedItinerary.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        SavedItinerary next = service.optimize(USER, ITINERARY_ID, 1, null);

        assertEquals(2, next.version());
        assertNotNull(next.itinerary().budget());
        assertEquals(1, next.itinerary().days().size());
    }

    @Test
    @DisplayName("版本列表委托仓储")
    void versionsDelegatesToRepository() {
        when(itineraryRepository.findById(ITINERARY_ID)).thenReturn(Optional.of(saved(ITINERARY_ID, USER)));
        stubScope(true, true, Set.of());
        when(dataScopeService.canAccess(USER, USER, null)).thenReturn(true);
        when(itineraryRepository.findVersions(ITINERARY_ID)).thenReturn(List.of(
                new ItineraryVersionSummary(2, ItineraryStatus.READY, true, new BigDecimal("1000.00"),
                        "杭州两日行程", "手动编辑", LocalDateTime.now()),
                new ItineraryVersionSummary(1, ItineraryStatus.READY, false, new BigDecimal("900.00"),
                        "杭州两日行程", "AI 规划", LocalDateTime.now())));

        List<ItineraryVersionSummary> versions = service.versions(USER, ITINERARY_ID);

        assertEquals(2, versions.size());
        assertTrue(versions.get(0).current());
        assertEquals("AI 规划", versions.get(1).editor());
    }

    @Test
    @DisplayName("导出：先建任务再建文件，最后派发异步执行")
    void requestExportQueuesTask() {
        SavedItinerary itinerary = saved(ITINERARY_ID, USER);
        when(itineraryRepository.findById(ITINERARY_ID)).thenReturn(Optional.of(itinerary));
        stubScope(true, true, Set.of());
        when(dataScopeService.canAccess(USER, USER, null)).thenReturn(true);
        when(planningTaskRepository.insert(any(PlanningTask.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(exportFileRepository.insert(any(ExportFile.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ExportFile file = service.requestExport(USER, ITINERARY_ID, ExportFileType.WORD);

        assertEquals(ExportFileType.WORD, file.type());
        assertEquals(ExportStatus.PENDING, file.status());
        assertEquals(ITINERARY_ID, file.itineraryId());
        assertEquals(1, file.itineraryVersion());
        assertEquals("杭州两日行程-v1.docx", file.fileName());
        verify(planningTaskRepository).updateProgress(anyString(), eq("RENDER"), eq(10),
                eq(PlanningTaskStatus.RUNNING), anyString(), eq(null), eq(null));
        verify(exportTaskDispatcher).dispatch(anyString());
    }

    @Test
    @DisplayName("查询任务时别人拿不到，按 2003 处理")
    void taskRejectsForeignOwner() {
        when(planningTaskRepository.findByTaskId("task-1")).thenReturn(Optional.of(new PlanningTask(
                1L, "task-1", ITINERARY_ID, OTHER_USER, PlanningTaskType.EXPORT, PlanningTaskStatus.RUNNING,
                "RENDER", 30, "渲染中", null, null, null, null)));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.task(USER, "task-1"));

        assertEquals(ErrorCode.EXPORT_TASK_NOT_FOUND, exception.errorCode());
    }

    @Test
    @DisplayName("查询导出文件时别人拿不到，按 2004 处理")
    void fileRejectsForeignOwner() {
        when(exportFileRepository.findById(9L)).thenReturn(Optional.of(exportFile(OTHER_USER, "tok",
                ExportStatus.SUCCEEDED, LocalDateTime.now().plusHours(1))));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.file(USER, 9L));

        assertEquals(ErrorCode.EXPORT_FILE_NOT_FOUND, exception.errorCode());
    }

    @Test
    @DisplayName("下载：令牌正确且未过期才返回内容")
    void downloadReturnsContent() {
        byte[] content = new byte[] {1, 2, 3};
        ExportFile file = exportFile(USER, "tok", ExportStatus.SUCCEEDED, LocalDateTime.now().plusHours(1));
        when(exportFileRepository.findById(9L)).thenReturn(Optional.of(file));
        when(exportFileStorage.load("export/7/task-1/x.pdf")).thenReturn(content);

        ItineraryApplicationService.ExportDownload download = service.download(9L, "tok");

        assertEquals(3, download.content().length);
        assertEquals(file, download.file());
    }

    @Test
    @DisplayName("下载：过期文件按 2004 处理")
    void downloadRejectsExpiredFile() {
        ExportFile file = exportFile(USER, "tok", ExportStatus.SUCCEEDED, LocalDateTime.now().minusHours(1));
        when(exportFileRepository.findById(9L)).thenReturn(Optional.of(file));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.download(9L, "tok"));

        assertEquals(ErrorCode.EXPORT_FILE_NOT_FOUND, exception.errorCode());
    }

    @Test
    @DisplayName("下载：令牌不匹配按 2004 处理")
    void downloadRejectsWrongToken() {
        ExportFile file = exportFile(USER, "tok", ExportStatus.SUCCEEDED, LocalDateTime.now().plusHours(1));
        when(exportFileRepository.findById(9L)).thenReturn(Optional.of(file));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.download(9L, "other"));

        assertEquals(ErrorCode.EXPORT_FILE_NOT_FOUND, exception.errorCode());
    }

    @Test
    @DisplayName("下载：缺少令牌或空令牌一律拒绝，不能只靠文件 ID 下载")
    void downloadRejectsMissingOrBlankToken() {
        ExportFile file = exportFile(USER, "tok", ExportStatus.SUCCEEDED, LocalDateTime.now().plusHours(1));
        when(exportFileRepository.findById(9L)).thenReturn(Optional.of(file));

        assertThrows(BusinessException.class, () -> service.download(9L, null));
        assertThrows(BusinessException.class, () -> service.download(9L, ""));
        assertThrows(BusinessException.class, () -> service.download(9L, "   "));
    }

    @Test
    @DisplayName("分享：未知令牌按 2006 处理")
    void sharedRejectsUnknownToken() {
        when(itineraryRepository.findByShareToken("bad")).thenReturn(Optional.empty());

        BusinessException exception = assertThrows(BusinessException.class, () -> service.shared("bad"));

        assertEquals(ErrorCode.SHARE_LINK_INVALID, exception.errorCode());
    }

    @Test
    @DisplayName("分享：已有令牌直接复用")
    void shareReusesExistingToken() {
        SavedItinerary shared = saved(ITINERARY_ID, USER, "keep-me");
        when(itineraryRepository.findById(ITINERARY_ID)).thenReturn(Optional.of(shared));
        stubScope(true, true, Set.of());
        when(dataScopeService.canAccess(USER, USER, null)).thenReturn(true);

        assertEquals("keep-me", service.share(USER, ITINERARY_ID));
        verify(itineraryRepository, never()).updateShareToken(anyLong(), anyString());
    }

    @Test
    @DisplayName("分享：没有令牌时生成并落库")
    void shareGeneratesNewToken() {
        when(itineraryRepository.findById(ITINERARY_ID)).thenReturn(Optional.of(saved(ITINERARY_ID, USER)));
        stubScope(true, true, Set.of());
        when(dataScopeService.canAccess(USER, USER, null)).thenReturn(true);

        String token = service.share(USER, ITINERARY_ID);

        assertEquals(32, token.length());
        assertFalse(token.contains("-"));
        verify(itineraryRepository).updateShareToken(ITINERARY_ID, token);
    }

    @Test
    @DisplayName("导出类型解析大小写不敏感，未知值按 1000 处理")
    void parseTypeNormalizesInput() {
        assertEquals(ExportFileType.PDF, ItineraryApplicationService.parseType("Pdf"));
        assertEquals(ExportFileType.LONGTEXT, ItineraryApplicationService.parseType("longtext"));
        BusinessException exception = assertThrows(BusinessException.class,
                () -> ItineraryApplicationService.parseType("excel"));
        assertEquals(ErrorCode.PARAM_INVALID, exception.errorCode());
    }

    @Test
    @DisplayName("下载地址有效期与配置一致")
    void downloadExpiryFollowsSettings() {
        LocalDateTime now = LocalDateTime.of(2026, 4, 1, 10, 0);
        assertEquals(now.plusMinutes(settings.downloadUrlMinutes()), service.downloadExpiry(now));
    }

    private SavedTravelPlan legacyPlan() {
        LocalDate start = LocalDate.of(2026, 4, 1);
        DayPlan first = new DayPlan(1, start, "杭州", List.of(
                new com.travelagent.travelplanner.itinerary.domain.ItineraryItem("西湖", "园林",
                        LocalTime.of(9, 0), LocalTime.of(11, 30), "西湖区", new BigDecimal("0.00"), null),
                new com.travelagent.travelplanner.itinerary.domain.ItineraryItem("当地特色午餐", "餐饮",
                        LocalTime.of(12, 0), LocalTime.of(13, 30), null, new BigDecimal("80.00"), null)),
                List.of("穿舒适的鞋"));
        DayPlan second = new DayPlan(2, start.plusDays(1), "杭州", List.of(
                new com.travelagent.travelplanner.itinerary.domain.ItineraryItem("灵隐寺", "寺庙",
                        LocalTime.of(9, 0), LocalTime.of(11, 30), "西湖区", new BigDecimal("75.00"), null)),
                List.of());
        Itinerary itinerary = new Itinerary("杭州两日行程", new BigDecimal("1200.00"),
                new BudgetSummary(new BigDecimal("75.00"), new BigDecimal("80.00"), new BigDecimal("640.00"),
                        new BigDecimal("795.00")),
                List.of(first, second), List.of(), List.of());
        TripRequest request = new TripRequest("上海", List.of("杭州"), start, 2, 2,
                new BigDecimal("3000.00"), List.of("休闲"), "高铁", List.of(), List.of("购物"), List.of());
        return new SavedTravelPlan(TRIP_REQUEST_ID, USER, null, request, itinerary, "RULE",
                LocalDateTime.of(2026, 3, 20, 9, 0));
    }

    private void stubScope(boolean allData, boolean selfAllowed, Set<Long> departmentIds) {
        when(dataScopeService.resolve(USER)).thenReturn(new RbacDataScope(allData, selfAllowed, departmentIds));
    }

    private SavedItinerary saved(long id, long ownerId) {
        return saved(id, ownerId, null, null);
    }

    private SavedItinerary saved(long id, long ownerId, String shareToken) {
        return saved(id, ownerId, shareToken, null);
    }

    private SavedItinerary saved(long id, long ownerId, String shareToken, Long departmentId) {
        LocalDateTime now = LocalDateTime.of(2026, 3, 20, 9, 0);
        return new SavedItinerary(id, TRIP_REQUEST_ID, ownerId, departmentId, 1, ItineraryStatus.READY, true,
                new BigDecimal("1000.00"), "杭州两日行程", sampleItinerary(), shareToken, now, now);
    }

    private TripItinerary sampleItinerary() {
        TripDayPlan day = TripDayPlan.empty(1, "2026-04-01", "杭州");
        return new TripItinerary("杭州两日行程", "西湖与灵隐寺", "2026-04-01", 1, 2, List.of("杭州"),
                List.of(day), BudgetBreakdown.empty(2), List.of(), List.of());
    }

    private ItinerarySummary summary(long id) {
        return new ItinerarySummary(id, "杭州两日行程", List.of("杭州"), "2026-04-01", 1,
                new BigDecimal("1000.00"), ItineraryStatus.READY, 1, null, LocalDateTime.now());
    }

    private ExportFile exportFile(long ownerId, String token, ExportStatus status, LocalDateTime expiresAt) {
        return new ExportFile(9L, "task-1", ITINERARY_ID, 1, ownerId, ExportFileType.PDF,
                "export/7/task-1/x.pdf", "x.pdf", "application/pdf", 12L, "abc", token, status, null,
                expiresAt, LocalDateTime.now());
    }
}
