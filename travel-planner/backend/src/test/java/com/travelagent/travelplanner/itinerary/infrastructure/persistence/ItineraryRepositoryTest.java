package com.travelagent.travelplanner.itinerary.infrastructure.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.travelagent.travelplanner.itinerary.domain.plan.BudgetBreakdown;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportFile;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportFileType;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportStatus;
import com.travelagent.travelplanner.itinerary.domain.plan.HotelPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItem;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItemType;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryStatus;
import com.travelagent.travelplanner.itinerary.domain.plan.ItinerarySummary;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTask;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTaskStatus;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTaskType;
import com.travelagent.travelplanner.itinerary.domain.plan.SavedItinerary;
import com.travelagent.travelplanner.itinerary.domain.plan.TripDayPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 行程引擎持久层集成测试：验证 V13 表结构、乐观锁、游标分页与分批清理。 */
@SpringBootTest(properties = {
        "app.auth.redis.enabled=false",
        "app.email.mode=disabled",
        "app.bootstrap-admin.enabled=false"
})
@Transactional
class ItineraryRepositoryTest {

    @Autowired
    private MyBatisItineraryRepository itineraryRepository;

    @Autowired
    private MyBatisPlanningTaskRepository planningTaskRepository;

    @Autowired
    private MyBatisExportFileRepository exportFileRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long ownerId;
    private long otherOwnerId;
    private long techDepartmentId;

    @BeforeEach
    void setUp() {
        ownerId = insertUser("itinerary-owner");
        otherOwnerId = insertUser("itinerary-other");
        techDepartmentId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_department WHERE code = ?", Long.class, "TECH");
    }

    @Test
    @DisplayName("插入行程同时写入分日与明细，读回保留结构与日期文本")
    void insertsAndReadsBackStructure() {
        SavedItinerary inserted = itineraryRepository.insert(saved(1001L, ownerId, 1, true, "杭州两日行程"));

        assertTrue(inserted.id() > 0);
        assertEquals(1, inserted.version());
        assertTrue(inserted.current());
        assertEquals("杭州两日行程", inserted.title());

        SavedItinerary loaded = itineraryRepository.findById(inserted.id()).orElseThrow();
        assertEquals(1, loaded.itinerary().days().size());
        assertEquals(2, loaded.itinerary().days().get(0).items().size());
        assertEquals("2026-04-01", loaded.itinerary().startDate());
        assertEquals("西湖边精品酒店", loaded.itinerary().days().get(0).hotel().name());
        assertEquals(0, new BigDecimal("520").compareTo(loaded.itinerary().budget().accommodation()));
        assertEquals(1, countRows("itinerary_days", inserted.id()));
        assertEquals(2, countRows("itinerary_items", inserted.id()));
    }

    @Test
    @DisplayName("乐观锁更新只匹配当前版本，版本号递增")
    void updatesOnlyOnExpectedVersion() {
        SavedItinerary inserted = itineraryRepository.insert(saved(1002L, ownerId, 1, true, "版本测试"));
        TripItinerary next = itinerary(inserted.itinerary().title(), 3);

        boolean updated = itineraryRepository.updateWithVersion(
                inserted.id(), 1, 2, next, new BigDecimal("1600"));
        boolean stale = itineraryRepository.updateWithVersion(
                inserted.id(), 1, 2, next, new BigDecimal("1600"));

        assertTrue(updated);
        assertFalse(stale);
        assertEquals(2, itineraryRepository.findById(inserted.id()).orElseThrow().version());
    }

    @Test
    @DisplayName("CAS 关闭当前版本后该行程不再是当前版本")
    void closesCurrentVersionWithCas() {
        SavedItinerary inserted = itineraryRepository.insert(saved(1003L, ownerId, 1, true, "关闭当前"));

        assertTrue(itineraryRepository.closeCurrent(inserted.id(), 1));
        assertFalse(itineraryRepository.closeCurrent(inserted.id(), 1));

        SavedItinerary loaded = itineraryRepository.findById(inserted.id()).orElseThrow();
        assertFalse(loaded.current());
        assertTrue(itineraryRepository.findCurrentByRequest(1003L).isEmpty());
    }

    @Test
    @DisplayName("同一需求只允许一个当前版本，生成列唯一约束拦截第二条")
    void enforcesSingleCurrentVersion() {
        itineraryRepository.insert(saved(1004L, ownerId, 1, true, "当前版本"));

        assertThrows(DataAccessException.class,
                () -> itineraryRepository.insert(saved(1004L, ownerId, 2, true, "重复当前")));

        SavedItinerary history = itineraryRepository.insert(saved(1004L, ownerId, 2, false, "历史版本"));
        assertFalse(history.current());
        assertEquals(2, itineraryRepository.findVersions(history.id()).size());
    }

    @Test
    @DisplayName("列表按 id 倒序游标分页并支持关键词过滤")
    void pagesByCursorAndKeyword() {
        long first = itineraryRepository.insert(saved(2001L, ownerId, 1, true, "绍兴古城")).id();
        long second = itineraryRepository.insert(saved(2002L, ownerId, 1, true, "宁波海边")).id();
        itineraryRepository.insert(saved(2003L, otherOwnerId, 1, true, "杭州西湖"));

        List<ItinerarySummary> page = itineraryRepository.search(
                ownerId, false, true, Set.of(), null, null, 2);
        assertEquals(List.of(second, first), page.stream().map(ItinerarySummary::id).toList());

        List<ItinerarySummary> older = itineraryRepository.search(
                ownerId, false, true, Set.of(), null, second, 2);
        assertEquals(List.of(first), older.stream().map(ItinerarySummary::id).toList());

        List<ItinerarySummary> filtered = itineraryRepository.search(
                ownerId, false, true, Set.of(), "宁波", null, 10);
        assertEquals(List.of(second), filtered.stream().map(ItinerarySummary::id).toList());
    }

    @Test
    @DisplayName("部门范围能看到同部门成员的行程，全部数据能看到所有行程")
    void appliesDataScope() {
        SavedItinerary mine = itineraryRepository.insert(
                saved(3001L, ownerId, 1, true, "我的行程", techDepartmentId));
        SavedItinerary colleague = itineraryRepository.insert(
                saved(3002L, otherOwnerId, 1, true, "同事行程", techDepartmentId));

        List<ItinerarySummary> department = itineraryRepository.search(
                ownerId, false, false, Set.of(techDepartmentId), null, null, 10);
        List<ItinerarySummary> all = itineraryRepository.search(
                ownerId, true, false, Set.of(), null, null, 10);

        assertEquals(2, department.size());
        assertTrue(department.stream().anyMatch(row -> row.id() == mine.id()));
        assertTrue(department.stream().anyMatch(row -> row.id() == colleague.id()));
        assertEquals(2, all.size());

        List<ItinerarySummary> selfOnly = itineraryRepository.search(
                ownerId, false, true, Set.of(), null, null, 10);
        assertEquals(List.of(mine.id()), selfOnly.stream().map(ItinerarySummary::id).toList());
    }

    @Test
    @DisplayName("分享令牌可反查行程，删除后分日与明细一并清理")
    void sharesAndCascadesDelete() {
        SavedItinerary inserted = itineraryRepository.insert(saved(4001L, ownerId, 1, true, "分享行程"));
        itineraryRepository.updateShareToken(inserted.id(), "share-token-1");

        SavedItinerary shared = itineraryRepository.findByShareToken("share-token-1").orElseThrow();
        assertEquals(inserted.id(), shared.id());

        itineraryRepository.delete(inserted.id());

        assertTrue(itineraryRepository.findById(inserted.id()).isEmpty());
        assertEquals(0, countRows("itinerary_days", inserted.id()));
        assertEquals(0, countRows("itinerary_items", inserted.id()));
    }

    @Test
    @DisplayName("分批清理只删除已过期的导出文件")
    void deletesExpiredExportFilesInBatches() {
        SavedItinerary inserted = itineraryRepository.insert(saved(5001L, ownerId, 1, true, "导出清理"));
        ExportFile expired = exportFileRepository.insert(pending(inserted.id(), ownerId, "task-expired"));
        ExportFile fresh = exportFileRepository.insert(pending(inserted.id(), ownerId, "task-fresh"));

        LocalDateTime past = LocalDateTime.now().minusDays(2);
        LocalDateTime future = LocalDateTime.now().plusDays(2);
        exportFileRepository.updateResult(expired.id(), ExportStatus.SUCCEEDED, "export/1/a.pdf", "a.pdf",
                "application/pdf", 128L, "checksum", "token-a", null, past);
        exportFileRepository.updateResult(fresh.id(), ExportStatus.SUCCEEDED, "export/1/b.pdf", "b.pdf",
                "application/pdf", 256L, "checksum", "token-b", null, future);

        List<ExportFile> expiredRows = exportFileRepository.findExpired(LocalDateTime.now(), 100);
        assertEquals(List.of(expired.id()), expiredRows.stream().map(ExportFile::id).toList());

        int deleted = exportFileRepository.deleteExpired(LocalDateTime.now(), 100);
        assertEquals(1, deleted);
        assertTrue(exportFileRepository.findById(expired.id()).isEmpty());
        assertTrue(exportFileRepository.findById(fresh.id()).isPresent());
    }

    @Test
    @DisplayName("导出任务落库后可查询与推进进度")
    void tracksPlanningTask() {
        SavedItinerary inserted = itineraryRepository.insert(saved(6001L, ownerId, 1, true, "任务行程"));
        PlanningTask task = planningTaskRepository.insert(new PlanningTask(0L, "task-6001", inserted.id(),
                ownerId, PlanningTaskType.EXPORT, PlanningTaskStatus.PENDING, "QUEUED", 0, "排队中",
                null, null, null, null));

        assertEquals(0, task.progress());
        PlanningTask loaded = planningTaskRepository.findByTaskId("task-6001").orElseThrow();
        assertEquals(PlanningTaskStatus.PENDING, loaded.status());

        planningTaskRepository.updateProgress("task-6001", "STORE", 80, PlanningTaskStatus.RUNNING,
                "写入存储", null, null);
        PlanningTask advanced = planningTaskRepository.findByTaskId("task-6001").orElseThrow();
        assertEquals("STORE", advanced.step());
        assertEquals(80, advanced.progress());
        assertEquals(PlanningTaskStatus.RUNNING, advanced.status());
        assertNull(advanced.failureReason());
    }

    private SavedItinerary saved(long tripRequestId, long tripOwnerId, int version, boolean current,
            String title) {
        return saved(tripRequestId, tripOwnerId, version, current, title, null);
    }

    private SavedItinerary saved(long tripRequestId, long tripOwnerId, int version, boolean current,
            String title, Long departmentId) {
        TripItinerary itinerary = itinerary(title, 2);
        return new SavedItinerary(0L, tripRequestId, tripOwnerId, departmentId, version,
                ItineraryStatus.READY, current, itinerary.budget().total(), title, itinerary, null,
                null, null);
    }

    private TripItinerary itinerary(String title, int totalDays) {
        HotelPlan hotel = new HotelPlan("西湖边精品酒店", "北山街 1 号", new BigDecimal("520"),
                "2026-04-01", "2026-04-03", null);
        List<ItineraryItem> items = List.of(
                new ItineraryItem(0L, 1, 1, ItineraryItemType.ATTRACTION, "西湖", "13:30", "16:00",
                        "西湖区", new BigDecimal("60"), false, "需要预约"),
                new ItineraryItem(0L, 1, 2, ItineraryItemType.MEAL, "楼外楼", "18:00", "19:00",
                        "孤山路", new BigDecimal("120"), false, null));
        TripDayPlan day = TripDayPlan.empty(1, "2026-04-01", "杭州")
                .withHotel(hotel)
                .withItems(items);
        BudgetBreakdown budget = new BudgetBreakdown(new BigDecimal("638"), new BigDecimal("520"),
                new BigDecimal("60"), new BigDecimal("120"), new BigDecimal("50"),
                new BigDecimal("1388"), new BigDecimal("694"), new BigDecimal("3000"), false, List.of());
        return new TripItinerary(title, "摘要", "2026-04-01", totalDays, 2, List.of("杭州"),
                List.of(day), budget, List.of(), List.of());
    }

    private ExportFile pending(long itineraryId, long fileOwnerId, String taskId) {
        return new ExportFile(0L, taskId, itineraryId, 1, fileOwnerId, ExportFileType.PDF, null,
                "行程.pdf", "application/pdf", 0L, null, null, ExportStatus.PENDING, null, null, null);
    }

    private long countRows(String table, long itineraryId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + table + " WHERE itinerary_id = ?", Long.class, itineraryId);
        assertNotNull(count);
        return count;
    }

    private long insertUser(String username) {
        jdbcTemplate.update("""
                INSERT INTO users (username, email, password_hash, nickname)
                VALUES (?, ?, '$2a$10$placeholder', ?)
                """, username, username + "@example.com", username);
        return jdbcTemplate.queryForObject(
                "SELECT id FROM users WHERE username = ?", Long.class, username);
    }
}
