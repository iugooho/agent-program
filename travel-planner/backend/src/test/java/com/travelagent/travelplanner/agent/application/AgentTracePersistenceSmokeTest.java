package com.travelagent.travelplanner.agent.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.TravelPlannerApplication;
import com.travelagent.travelplanner.agent.infrastructure.persistence.AgentTraceMapper;
import com.travelagent.travelplanner.agent.infrastructure.persistence.AgentTraceRecord;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 轨迹落库的联调验证：真 Python 服务 + 真实 MySQL 库，从事件流一路写到 {@code agent_traces}。
 *
 * <p>同样只在 {@code AGENT_SERVICE_SMOKE=true} 且本地起了 8100 时才跑。它负责证明三件
 * 单测证明不了的事：Mapper 的驼峰/下划线映射对不对、Flyway 建的表在 MySQL 兼容模式下能写、
 * 唯一键真的能挡住重复行。</p>
 */
@SpringBootTest(classes = TravelPlannerApplication.class)
@EnabledIfEnvironmentVariable(named = "AGENT_SERVICE_SMOKE", matches = "true")
class AgentTracePersistenceSmokeTest {

    private static final String BASE_URL = "http://127.0.0.1:8100";

    private static final String TOKEN = "dev-internal-token";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired
    private AgentRunEventService agentRunEventService;

    @Autowired
    private AgentTraceService agentTraceService;

    @Autowired
    private AgentTraceMapper agentTraceMapper;

    @Test
    @DisplayName("一个真 run 跑完，轨迹表里有一整套 Agent 记录")
    void writesTracesFromRealRun() throws Exception {
        String runId = startRun();
        String tripId = "trip-trace";

        agentRunEventService.track(tripId, runId);
        List<AgentTraceRecord> traces = awaitTraces(runId);

        assertThat(traces).isNotEmpty();
        // 节点名取自 agent_core/app/graph.py（intake/research/planner/critic/adjust/qa/finalize）
        assertThat(traces).extracting(AgentTraceRecord::getAgentName)
                .contains("intake", "research", "planner", "critic");
        assertThat(traces).allSatisfy(trace -> {
            assertThat(trace.getTripId()).isEqualTo(tripId);
            assertThat(trace.getRound()).isPositive();
            assertThat(trace.getStatus()).isNotBlank();
            assertThat(trace.getOutputText()).isNotBlank();
        });

        // 同一帧（相同 event_id，即相同 runId+seq）重复投递，event_id 唯一索引应把它挡回来；
        // 注意：同一轮里不同 seq 的多次工具调用不再被吞，那是 V36 修复的核心。
        AgentTraceRecord first = traces.get(0);
        Map<String, Object> repeat = new HashMap<>();
        repeat.put("agent", first.getAgentName());
        repeat.put("round", first.getRound());
        repeat.put("status", first.getStatus());
        repeat.put("digest", first.getOutputDigest());
        repeat.put("ms", first.getDurationMs());
        repeat.put("seq", first.getSeq());
        assertThat(agentTraceService.recordAgentResult(tripId, runId, repeat)).isNull();
    }

    /**
     * 轮询到轨迹稳定下来：事件流是异步写的，不能睡固定秒数。
     *
     * @param runId run 标识
     * @return 该 run 的轨迹行
     * @throws InterruptedException 等待被中断
     */
    private List<AgentTraceRecord> awaitTraces(String runId) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 20_000L;
        List<AgentTraceRecord> traces = query(runId);
        while (System.currentTimeMillis() < deadline) {
            if (traces.size() >= 10) {
                // 再等一轮，确认最后几个 Agent 也落了库
                Thread.sleep(500);
                List<AgentTraceRecord> settled = query(runId);
                if (settled.size() == traces.size()) {
                    return settled;
                }
                traces = settled;
            } else {
                Thread.sleep(300);
                traces = query(runId);
            }
        }
        return traces;
    }

    /**
     * 按 run 查轨迹。
     *
     * @param runId run 标识
     * @return 轨迹行
     */
    private List<AgentTraceRecord> query(String runId) {
        return agentTraceMapper.selectList(new QueryWrapper<AgentTraceRecord>().eq("run_id", runId));
    }

    /**
     * 起一个字段齐全的 run。
     *
     * @return runId
     * @throws IOException 请求失败
     * @throws InterruptedException 请求被中断
     */
    private String startRun() throws IOException, InterruptedException {
        String body = MAPPER.writeValueAsString(Map.of(
                "trip_id", "trip-trace",
                "thread_id", "thread-trace-" + System.nanoTime(),
                "query", "从成都去西安玩4天，两个人，预算5000，想看兵马俑",
                "user_id", "smoke"));
        HttpRequest request = HttpRequest.newBuilder(URI.create(BASE_URL + "/internal/runs"))
                .header("X-Internal-Token", TOKEN)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return MAPPER.readTree(response.body()).get("run_id").asText();
    }
}
