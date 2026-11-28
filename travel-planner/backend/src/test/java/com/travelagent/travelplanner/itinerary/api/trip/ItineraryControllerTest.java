package com.travelagent.travelplanner.itinerary.api.trip;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUser;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUserProvider;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.itinerary.application.engine.ItineraryApplicationService;
import com.travelagent.travelplanner.itinerary.domain.plan.BudgetBreakdown;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportFile;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportFileType;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportStatus;
import com.travelagent.travelplanner.itinerary.domain.plan.HotelPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItem;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItemType;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryStatus;
import com.travelagent.travelplanner.itinerary.domain.plan.ItinerarySummary;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryVersionSummary;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTask;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTaskStatus;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTaskType;
import com.travelagent.travelplanner.itinerary.domain.plan.SavedItinerary;
import com.travelagent.travelplanner.itinerary.domain.plan.TripDayPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;
import com.travelagent.travelplanner.support.WebMvcSecurityTestSupport;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** 行程引擎与导出接口的 MockMvc 测试。 */
@WebMvcTest({ItineraryController.class, ExportController.class, ShareController.class})
@AutoConfigureMockMvc(addFilters = false)
@Import(AuthenticatedUserProvider.class)
class ItineraryControllerTest extends WebMvcSecurityTestSupport {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ItineraryApplicationService itineraryService;

    @Test
    @DisplayName("GET /api/v1/itineraries 返回游标分页列表")
    void listsItineraries() throws Exception {
        when(itineraryService.list(eq(7L), any(), any(), any()))
                .thenReturn(new ItineraryApplicationService.ItineraryPage(List.of(summary()), 42L, true));

        mockMvc.perform(get("/api/v1/itineraries").param("size", "10").with(authentication()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.items[0].title").value("杭州两日行程"))
                .andExpect(jsonPath("$.data.nextCursor").value(42))
                .andExpect(jsonPath("$.data.hasMore").value(true));
    }

    @Test
    @DisplayName("GET /api/v1/itineraries/{id} 返回按天排期")
    void returnsDetail() throws Exception {
        when(itineraryService.detail(7L, 1L)).thenReturn(saved());

        mockMvc.perform(get("/api/v1/itineraries/1").with(authentication()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.days[0].items[0].title").value("西湖"))
                .andExpect(jsonPath("$.data.budget.total").value(1368))
                .andExpect(jsonPath("$.data.shareToken").value("token"));
    }

    @Test
    @DisplayName("GET /api/v1/itineraries/{id} 越权时返回 404")
    void hidesForeignItinerary() throws Exception {
        when(itineraryService.detail(7L, 2L))
                .thenThrow(new BusinessException(ErrorCode.ITINERARY_NOT_FOUND));

        mockMvc.perform(get("/api/v1/itineraries/2").with(authentication()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(2000));
    }

    @Test
    @DisplayName("DELETE /api/v1/itineraries/{id} 返回成功")
    void deletesItinerary() throws Exception {
        mockMvc.perform(delete("/api/v1/itineraries/1").with(authentication()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    @DisplayName("PATCH 提交编辑时版本冲突返回 409")
    void rejectsStaleVersion() throws Exception {
        when(itineraryService.patch(eq(7L), eq(1L), eq(1), anyList()))
                .thenThrow(new BusinessException(ErrorCode.ITINERARY_VERSION_CONFLICT));

        mockMvc.perform(patch("/api/v1/itineraries/1/itinerary")
                        .with(authentication())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":1,\"operations\":[{\"operation\":\"CHANGE_DAYS\"}]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(2002));
    }

    @Test
    @DisplayName("PATCH 提交未知操作时返回参数错误")
    void rejectsUnknownOperation() throws Exception {
        mockMvc.perform(patch("/api/v1/itineraries/1/itinerary")
                        .with(authentication())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":1,\"operations\":[{\"operation\":\"UNKNOWN\"}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1000));
    }

    @Test
    @DisplayName("POST 导出返回任务标识")
    void submitsExport() throws Exception {
        when(itineraryService.requestExport(7L, 1L, ExportFileType.WORD)).thenReturn(pendingFile());

        mockMvc.perform(post("/api/v1/itineraries/1/export/word").with(authentication()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.taskId").value("task-1"))
                .andExpect(jsonPath("$.data.fileId").value(5))
                .andExpect(jsonPath("$.data.status").value("PENDING"));
    }

    @Test
    @DisplayName("GET 导出任务进度包含文件信息")
    void returnsExportTask() throws Exception {
        when(itineraryService.task(7L, "task-1")).thenReturn(task());
        when(itineraryService.fileOfTask(any())).thenReturn(pendingFile());

        mockMvc.perform(get("/api/v1/export-tasks/task-1").with(authentication()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.taskId").value("task-1"))
                .andExpect(jsonPath("$.data.progress").value(30))
                .andExpect(jsonPath("$.data.file.type").value("WORD"));
    }

    @Test
    @DisplayName("GET 分享链接返回只读行程")
    void returnsSharedItinerary() throws Exception {
        when(itineraryService.shared("token")).thenReturn(saved());

        mockMvc.perform(get("/api/v1/share/token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("杭州两日行程"));
    }

    @Test
    @DisplayName("GET 无效分享链接返回 404")
    void rejectsInvalidShare() throws Exception {
        when(itineraryService.shared("bad")).thenThrow(new BusinessException(ErrorCode.SHARE_LINK_INVALID));

        mockMvc.perform(get("/api/v1/share/bad"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(2006));
    }

    private ItinerarySummary summary() {
        return new ItinerarySummary(1L, "杭州两日行程", List.of("杭州"), "2026-04-01", 2,
                BigDecimal.valueOf(1368), ItineraryStatus.READY, 1, "token", LocalDateTime.now());
    }

    private SavedItinerary saved() {
        ItineraryItem attraction = new ItineraryItem(0L, 1, 1, ItineraryItemType.ATTRACTION, "西湖",
                "13:30", "16:00", "西湖区", BigDecimal.valueOf(60), false, "需提前预约");
        HotelPlan hotel = new HotelPlan("西湖边精品酒店", "西湖区北山街", BigDecimal.valueOf(520),
                "2026-04-01", "2026-04-03", null);
        TripDayPlan day = TripDayPlan.empty(1, "2026-04-01", "杭州")
                .withHotel(hotel)
                .withItems(List.of(attraction));
        BudgetBreakdown budget = new BudgetBreakdown(BigDecimal.valueOf(638), BigDecimal.valueOf(520),
                BigDecimal.valueOf(60), BigDecimal.valueOf(100), BigDecimal.valueOf(50), BigDecimal.valueOf(1368),
                BigDecimal.valueOf(684), BigDecimal.valueOf(3000), false, List.of());
        TripItinerary itinerary = new TripItinerary("杭州两日行程", "西湖", "2026-04-01", 2, 2, List.of("杭州"),
                List.of(day), budget, List.of(), List.of());
        return new SavedItinerary(1L, 10L, 7L, null, 1, ItineraryStatus.READY, true,
                BigDecimal.valueOf(1368), "杭州两日行程", itinerary, "token", LocalDateTime.now(),
                LocalDateTime.now());
    }

    private ExportFile pendingFile() {
        return new ExportFile(5L, "task-1", 1L, 1, 7L, ExportFileType.WORD, null, "杭州两日行程-v1.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", 0L, null, null,
                ExportStatus.PENDING, null, LocalDateTime.now().plusHours(1), LocalDateTime.now());
    }

    private PlanningTask task() {
        return new PlanningTask(1L, "task-1", 1L, 7L, PlanningTaskType.EXPORT, PlanningTaskStatus.RUNNING,
                "RENDER", 30, "正在渲染", null, null, LocalDateTime.now(), LocalDateTime.now());
    }

    private ItineraryVersionSummary version() {
        return new ItineraryVersionSummary(1, ItineraryStatus.READY, true, BigDecimal.valueOf(1368),
                "杭州两日行程", "AI 规划", LocalDateTime.now());
    }

    private RequestPostProcessor authentication() {
        AuthenticatedUser user = new AuthenticatedUser(7, "demo", "USER", "session", List.of("USER"),
                List.of("trip.create", "trip.read", "trip.delete"));
        return request -> {
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(user, null, List.of()));
            return request;
        };
    }
}
