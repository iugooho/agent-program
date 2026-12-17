package com.travelagent.travelplanner.agent.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * 成稿落库的端到端验证：真实表结构 + 真实 SQL，不用 mock。
 *
 * <p>单测能证明"编排对不对"，证明不了"SQL 写得对不对"——{@code itinerary_runs} 的列名、
 * {@code itinerary_agent_payload} 的主键、{@code itineraries} 的 NOT NULL 约束，
 * 这些只有真库跑一遍才知道。</p>
 *
 * <p>这里直接调 handler 而不是打 HTTP：HTTP 那一层由
 * {@code InternalAgentCallbackControllerTest} 负责，而落库是异步提交到线程池的，
 * 走 HTTP 断言就得轮询等结果，测试会变脆。</p>
 */
@SpringBootTest(properties = {
        "app.auth.redis.enabled=false",
        "app.email.mode=disabled",
        "app.bootstrap-admin.enabled=false"
})
@Transactional
class AgentRunItineraryPersistenceTest {

    private static final String SNAKE_CASE = """
            {
              "title": "厦门 3 天 2 晚·海边慢游",
              "destination": "厦门",
              "days_count": 2,
              "people": 2,
              "estimated_total": 7390,
              "days": [
                {"day": 1, "date": "2026-10-01", "label": "到厦门", "city": "厦门",
                 "segments": [
                   {"type": "transport", "name": "高铁 上海→厦门", "start": "08:00", "end": "13:30",
                    "cost": 780, "address": "厦门北站"},
                   {"type": "attraction", "name": "曾厝垵", "start": "15:00", "end": "18:00", "cost": 0}
                 ]}
              ]
            }
            """;

    @Autowired
    private AgentRunItineraryHandler handler;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long userId;
    private long conversationId;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("""
                INSERT INTO users (username, email, password_hash, nickname)
                VALUES (?, ?, '$2a$10$placeholder', ?)
                """, "itinerary-callback", "itinerary-callback@example.com", "回调");
        userId = jdbcTemplate.queryForObject(
                "SELECT id FROM users WHERE username = ?", Long.class, "itinerary-callback");

        jdbcTemplate.update("""
                INSERT INTO conversations (user_id, title, thread_id, trip_id, latest_run_id, status,
                                           last_message_time, update_time)
                VALUES (?, ?, ?, ?, ?, 'ACTIVE', CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
                """, userId, "国庆从上海出发去厦门", "thread-callback", "trip-callback", "run-callback");
        conversationId = jdbcTemplate.queryForObject(
                "SELECT id FROM conversations WHERE thread_id = ?", Long.class, "thread-callback");
    }

    @Test
    @DisplayName("回调落库：主表 camelCase、原文表 snake_case、run 绑定齐全")
    void persistsAcrossAllThreeTables() throws Exception {
        JsonNode source = objectMapper.readTree(SNAKE_CASE);

        handler.handle(new AgentRunCompletion("run-callback", "trip-callback", "completed", source,
                null, null));

        Map<String, Object> itinerary = jdbcTemplate.queryForMap(
                "SELECT id, trip_request_id, owner_id, version, is_current, title, total_days, "
                        + "itinerary_json FROM itineraries WHERE is_current = 1 ORDER BY id DESC LIMIT 1");
        long itineraryId = ((Number) itinerary.get("id")).longValue();
        assertThat(((Number) itinerary.get("owner_id")).longValue()).isEqualTo(userId);
        assertThat(itinerary.get("title")).isEqualTo("厦门 3 天 2 晚·海边慢游");
        assertThat(((Number) itinerary.get("version")).intValue()).isEqualTo(1);
        assertThat(((Number) itinerary.get("total_days")).intValue()).isEqualTo(2);

        // 主表必须是 camelCase：导出与"我的行程"详情都按 TripItinerary 反序列化
        String storedJson = String.valueOf(itinerary.get("itinerary_json"));
        assertThat(storedJson).contains("\"totalDays\"");
        assertThat(storedJson).contains("\"dayNo\"");
        assertThat(storedJson).doesNotContain("days_count");

        // 需求记录由落库方补建，会话一一对应
        Long tripRequestId = jdbcTemplate.queryForObject(
                "SELECT id FROM trip_requests WHERE conversation_id = ?", Long.class, conversationId);
        assertThat(((Number) itinerary.get("trip_request_id")).longValue()).isEqualTo(tripRequestId);

        String payload = jdbcTemplate.queryForObject(
                "SELECT payload_json FROM itinerary_agent_payload WHERE itinerary_id = ?",
                String.class, itineraryId);
        // 原文表保留 agent 结构：规划页历史恢复靠它按 snake_case 渲染
        assertThat(payload).contains("days_count");
        assertThat(payload).contains("segments");

        Long boundItinerary = jdbcTemplate.queryForObject(
                "SELECT itinerary_id FROM itinerary_runs WHERE run_id = ?", Long.class, "run-callback");
        assertThat(boundItinerary).isEqualTo(itineraryId);
    }

    @Test
    @DisplayName("同一 run 再回调一次不会写出第二个版本")
    void secondCallbackIsIdempotent() throws Exception {
        JsonNode source = objectMapper.readTree(SNAKE_CASE);

        handler.handle(new AgentRunCompletion("run-callback", "trip-callback", "completed", source,
                null, null));
        handler.handle(new AgentRunCompletion("run-callback", "trip-callback", "completed", source,
                null, null));

        Integer rows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM itineraries", Integer.class);
        assertThat(rows).isEqualTo(1);
    }
}
