package com.travelagent.travelplanner.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.runtime.application.RuntimeEventService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * 统一运行事件接口集成测试：真实 MySQL 跑 V36 建表与 Mapper 动态 SQL，
 * 覆盖权限、写入幂等、分页筛选、分组聚合、最近运行、时间线与详情。
 */
@SpringBootTest(properties = "app.auth.rate-limit.enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class RuntimeEventControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RuntimeEventService runtimeEventService;

    @BeforeEach
    void seedEvents() {
        // run-test-1：一个 Agent 步骤 + 一次天气降级 + 一次成功的酒店工具
        runtimeEventService.recordAgentStep("trip-1", "run-test-1", Map.of(
                "agent", "research", "status", "ok", "seq", 1, "user_id", 9001L), null);
        seedTool("run-test-1", "trip-1", 9001L, "get_city_weather", "degraded",
                "EMPTY_RESULT", "高德天气返回空 casts", 2L, "empty_casts");
        seedTool("run-test-1", "trip-1", 9001L, "search_hotels", "ok",
                "", "", 3L, "");
        // run-test-2：一次超时失败
        seedTool("run-test-2", "trip-2", 9002L, "search_attractions", "timeout",
                "TIMEOUT", "高德景点检索超时", 1L, "");
        // run-idem：同一 event_id（runId+seq）重复投递两次，只能落一行
        seedTool("run-idem", "trip-idem", 9001L, "get_city_weather", "degraded",
                "EMPTY_RESULT", "空结果", 1L, "empty_casts");
        // run-mask：原因中包含凭据和个人信息，落库前必须脱敏
        seedTool("run-mask", "trip-mask", 9001L, "search_hotels", "failed",
                "TOOL_ERROR", "password=PlainPassword email=traveler@example.com", 1L, "");
        // run-order：按 seq 逆序写入，时间线仍必须按 seq 升序返回
        seedTool("run-order", "trip-order", 9001L, "search_attractions", "ok",
                "", "", 3L, "");
        seedTool("run-order", "trip-order", 9001L, "search_attractions", "ok",
                "", "", 1L, "");
        seedTool("run-order", "trip-order", 9001L, "search_attractions", "ok",
                "", "", 2L, "");
        seedTool("run-idem", "trip-idem", 9001L, "get_city_weather", "degraded",
                "EMPTY_RESULT", "空结果", 1L, "empty_casts");
    }

    private void seedTool(String runId, String tripId, long userId, String tool, String status,
                          String reasonCode, String reason, long seq, String fallbackAction) {
        Map<String, Object> event = new HashMap<>();
        event.put("agent", tool);
        event.put("status", status);
        event.put("ms", 120);
        event.put("round", 1);
        event.put("seq", seq);
        event.put("user_id", userId);
        event.put("reason_code", reasonCode);
        event.put("reason", reason);
        event.put("source", "amap");
        if (fallbackAction != null && !fallbackAction.isBlank()) {
            event.put("fallback_action", fallbackAction);
        }
        runtimeEventService.recordToolCall(tripId, runId, event, null);
    }

    @Test
    @DisplayName("普通用户不能读取运行日志")
    void standardUserCannotReadRuntimeEvents() throws Exception {
        mockMvc.perform(get("/api/v1/admin/runtime-events")
                        .header(HttpHeaders.AUTHORIZATION, loginBearer("demo", "Demo123456")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.code()));
    }

    @Test
    @DisplayName("管理员可按 runId 分页查询，且重复 event_id 幂等")
    void adminCanListByRunIdAndDedupe() throws Exception {
        String admin = adminBearer();

        mockMvc.perform(get("/api/v1/admin/runtime-events")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .param("runId", "run-test-1")
                        .param("size", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.items.length()").value(3));

        // 同一 event_id 重复投递只保留一行
        mockMvc.perform(get("/api/v1/admin/runtime-events")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .param("runId", "run-idem"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
    }

    @Test
    @DisplayName("degraded 筛选只返回降级事件，且结构化原因落库")
    void degradedFilterAndReasonPersisted() throws Exception {
        mockMvc.perform(get("/api/v1/admin/runtime-events")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer())
                        .param("runId", "run-test-1")
                        .param("degraded", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].toolName").value("get_city_weather"))
                .andExpect(jsonPath("$.data.items[0].reasonCode").value("EMPTY_RESULT"))
                .andExpect(jsonPath("$.data.items[0].sourceName").value("amap"))
                .andExpect(jsonPath("$.data.items[0].fallbackAction").value("empty_casts"));
    }

    @Test
    @DisplayName("分组统计按工具聚合，降级/失败计数正确")
    void groupsAggregateByTool() throws Exception {
        mockMvc.perform(get("/api/v1/admin/runtime-events/groups")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer())
                        .param("groupBy", "toolName")
                        .param("runId", "run-test-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.groupKey == 'get_city_weather')].totalCount")
                        .value(hasItem(1)))
                .andExpect(jsonPath("$.data[?(@.groupKey == 'get_city_weather')].degradedCount")
                        .value(hasItem(1)))
                .andExpect(jsonPath("$.data[?(@.groupKey == 'search_hotels')].totalCount")
                        .value(hasItem(1)));
    }

    @Test
    @DisplayName("最近运行列表按 runId 聚合事件数与降级数")
    void recentRunsAggregate() throws Exception {
        mockMvc.perform(get("/api/v1/admin/runtime-events/recent-runs")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer())
                        .param("keyword", "run-test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.runId == 'run-test-1')].eventCount")
                        .value(hasItem(3)))
                .andExpect(jsonPath("$.data[?(@.runId == 'run-test-1')].degradedCount")
                        .value(hasItem(1)))
                .andExpect(jsonPath("$.data[?(@.runId == 'run-test-2')].failedCount")
                        .value(hasItem(1)));
    }

    @Test
    @DisplayName("同一 run 的时间线按写入顺序返回，详情含关联标识")
    void timelineAndDetail() throws Exception {
        String admin = adminBearer();

        MvcResult listResult = mockMvc.perform(get("/api/v1/admin/runtime-events")
                        .header(HttpHeaders.AUTHORIZATION, admin)
                        .param("runId", "run-test-1")
                        .param("size", "50"))
                .andExpect(status().isOk())
                .andReturn();
        long id = objectMapper.readTree(listResult.getResponse().getContentAsString())
                .path("data").path("items").get(0).path("id").asLong();

        mockMvc.perform(get("/api/v1/admin/runtime-events/runs/run-test-1/timeline")
                        .header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(3));

        mockMvc.perform(get("/api/v1/admin/runtime-events/" + id)
                        .header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(id))
                .andExpect(jsonPath("$.data.runId").value("run-test-1"))
                .andExpect(jsonPath("$.data.eventId").isNotEmpty());
    }

    @Test
    @DisplayName("同 run 时间线按 seq 排序")
    void timelineOrdersBySeq() throws Exception {
        mockMvc.perform(get("/api/v1/admin/runtime-events/runs/run-order/timeline")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].seq").value(contains(1, 2, 3)));
    }

    @Test
    @DisplayName("运行事件详情落库前脱敏密码和邮箱")
    void detailMasksSensitiveData() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/admin/runtime-events")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer())
                        .param("runId", "run-mask"))
                .andExpect(status().isOk())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(body)
                .doesNotContain("PlainPassword")
                .doesNotContain("traveler@example.com")
                .contains("password=***")
                .contains("t***@example.com");
    }

    @Test
    @DisplayName("短时间重复异常会形成运行告警")
    void repeatedFailuresProduceAlerts() throws Exception {
        mockMvc.perform(get("/api/v1/admin/runtime-events/alerts")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer())
                        .param("windowMinutes", "60")
                        .param("threshold", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.toolName == 'get_city_weather')].abnormalCount")
                        .value(hasItem(2)));
    }

    private String adminBearer() throws Exception {
        return loginBearer("admin", "Admin123456");
    }

    private String loginBearer(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "loginType", "PASSWORD",
                                "username", username,
                                "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        String token = objectMapper.readTree(result.getResponse().getContentAsString())
                .path("data")
                .path("accessToken")
                .asText();
        return "Bearer " + token;
    }
}
