package com.travelagent.travelplanner.agent.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.config.AgentServiceProperties;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * 与真 agent-service 的联调用例：只在本地起了 8100 时才跑。
 *
 * <p>设置 {@code AGENT_SERVICE_SMOKE=true} 后执行单测即可；CI 不设这个变量，
 * 所以不会因为"Python 没起"而红。</p>
 *
 * <p>它验的是最容易出问题的一环：Java 的 SSE 读取能不能真的把 Python 的帧拆出来。
 * 这一环断了，前端看到的是"永远转圈"，而单测全绿也发现不了。</p>
 */
@EnabledIfEnvironmentVariable(named = "AGENT_SERVICE_SMOKE", matches = "true")
class AgentEventStreamClientSmokeTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    @DisplayName("起一个真 run，把事件流完整读完")
    void readsRealEventStream() throws Exception {
        AgentServiceProperties properties = new AgentServiceProperties("http://127.0.0.1:8100", "dev-internal-token", 2000, 12000);
        String runId = startRun(properties);

        List<String> frames = new ArrayList<>();
        AgentEventStreamClient client = new AgentEventStreamClient(properties, true);
        try (AgentEventStreamClient.SseSource source = client.open(runId)) {
            String data;
            while ((data = source.nextData()) != null) {
                frames.add(data);
            }
        }

        assertThat(frames).isNotEmpty();
        List<String> types = new ArrayList<>();
        for (String frame : frames) {
            types.add(MAPPER.readTree(frame).path("type").asText());
        }
        assertThat(types).contains("run.start", "step.start", "step.end", "agent.result", "run.end");
        assertThat(types).doesNotContain("unknown");
    }

    /**
     * 起一个 run，字段给齐，免得停在追问等回答。
     *
     * @param properties 连接参数
     * @return runId
     */
    private String startRun(AgentServiceProperties properties) throws IOException, InterruptedException {
        String body = MAPPER.writeValueAsString(java.util.Map.of(
                "trip_id", "trip-smoke",
                "thread_id", "thread-smoke-" + System.nanoTime(),
                "query", "从成都去西安玩4天，两个人，预算5000，想看兵马俑",
                "user_id", "smoke"));
        HttpRequest request = HttpRequest.newBuilder(URI.create(properties.baseUrl() + "/internal/runs"))
                .header("X-Internal-Token", properties.internalToken())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return MAPPER.readTree(response.body()).get("run_id").asText();
    }
}
