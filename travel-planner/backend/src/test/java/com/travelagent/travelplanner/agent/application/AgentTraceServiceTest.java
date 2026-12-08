package com.travelagent.travelplanner.agent.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.travelagent.travelplanner.agent.application.AgentTraceService.AgentReplayView;
import com.travelagent.travelplanner.agent.application.AgentTraceService.AgentTraceView;
import com.travelagent.travelplanner.agent.infrastructure.persistence.AgentTraceMapper;
import com.travelagent.travelplanner.agent.infrastructure.persistence.AgentTraceRecord;
import com.travelagent.travelplanner.common.error.BusinessException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

/**
 * 轨迹落库与查询的底线：字段映射对、重复事件不炸、脏事件不写半行、
 * 按行程能查、按 traceId 能回放（含 404）。
 */
@ExtendWith(MockitoExtension.class)
class AgentTraceServiceTest {

    @Mock
    private AgentTraceMapper agentTraceMapper;

    @InjectMocks
    private AgentTraceService agentTraceService;

    @Test
    @DisplayName("agent.result 的字段照表结构落下来（含输出正文）")
    void mapsAgentResultFields() {
        Map<String, Object> payload = event("critic", 2, "degraded", "abc123", 88, "天气源超时");
        payload.put("output", "{\"score\":58}");

        agentTraceService.recordAgentResult("trip-1", "run-1", payload);

        ArgumentCaptor<AgentTraceRecord> captor = ArgumentCaptor.forClass(AgentTraceRecord.class);
        verify(agentTraceMapper).insert(captor.capture());
        AgentTraceRecord record = captor.getValue();
        assertThat(record.getTripId()).isEqualTo("trip-1");
        assertThat(record.getRunId()).isEqualTo("run-1");
        assertThat(record.getAgentName()).isEqualTo("critic");
        assertThat(record.getKind()).isEqualTo("agent");
        assertThat(record.getRound()).isEqualTo(2);
        assertThat(record.getStatus()).isEqualTo("degraded");
        assertThat(record.getDurationMs()).isEqualTo(88);
        assertThat(record.getOutputDigest()).isEqualTo("abc123");
        assertThat(record.getOutputText()).isEqualTo("{\"score\":58}");
        assertThat(record.getErrorMsg()).isEqualTo("天气源超时");
    }

    @Test
    @DisplayName("event_id 唯一键冲突当作重复事件吞掉，不让整条事件流挂")
    void duplicateIsSwallowed() {
        when(agentTraceMapper.insert(any(AgentTraceRecord.class)))
                .thenThrow(new DuplicateKeyException("uk_trace_event_id"));

        Long id = agentTraceService.recordAgentResult(
                "trip-1", "run-1", event("route", 1, "ok", "aaa111", 10, ""));

        assertThat(id).isNull();
    }

    @Test
    @DisplayName("同一轮连续两次工具调用靠不同 seq 各自留痕，不再被旧唯一键吞掉")
    void repeatedToolCallsInSameRoundBothPersist() {
        Map<String, Object> first = toolEvent("get_city_weather", 1, 1, "degraded", "第一次降级");
        Map<String, Object> second = toolEvent("get_city_weather", 1, 2, "ok", "第二次成功");

        agentTraceService.recordToolResult("trip-1", "run-1", first);
        agentTraceService.recordToolResult("trip-1", "run-1", second);

        ArgumentCaptor<AgentTraceRecord> captor = ArgumentCaptor.forClass(AgentTraceRecord.class);
        verify(agentTraceMapper, org.mockito.Mockito.times(2)).insert(captor.capture());
        assertThat(captor.getAllValues()).extracting(AgentTraceRecord::getEventId)
                .containsExactly("run-1:1", "run-1:2");
        assertThat(captor.getAllValues()).extracting(AgentTraceRecord::getSeq)
                .containsExactly(1L, 2L);
    }

    @Test
    @DisplayName("缺 agent 的事件直接跳过，不写脏行")
    void skipsEventWithoutAgent() {
        Map<String, Object> broken = new HashMap<>();
        broken.put("ms", 5);

        Long id = agentTraceService.recordAgentResult("trip-1", "run-1", broken);

        assertThat(id).isNull();
        verify(agentTraceMapper, never()).insert(any(AgentTraceRecord.class));
    }

    @Test
    @DisplayName("超长 reason 与 output 都被截到列宽，不让 insert 报错")
    void truncatesLongFields() {
        Map<String, Object> payload = event("join", 1, "failed", "bbb222", 3, "x".repeat(600));
        payload.put("output", "y".repeat(1500));

        agentTraceService.recordAgentResult("trip-1", "run-1", payload);

        ArgumentCaptor<AgentTraceRecord> captor = ArgumentCaptor.forClass(AgentTraceRecord.class);
        verify(agentTraceMapper).insert(captor.capture());
        assertThat(captor.getValue().getErrorMsg()).hasSize(512);
        assertThat(captor.getValue().getOutputText()).hasSize(1000);
    }

    @Test
    @DisplayName("工具轨迹单独落一行：kind=tool，入参与结果拼成正文")
    void mapsToolResultFields() {
        Map<String, Object> payload = new HashMap<>();
        payload.put("type", "tool.result");
        payload.put("agent", "get_city_weather");
        payload.put("round", 2);
        payload.put("status", "ok");
        payload.put("ms", 37);
        payload.put("digest", "c0ffee1234567890");
        payload.put("args", "{\"city\":\"成都\"}");
        payload.put("output", "{\"temp\":18}");
        payload.put("reason", "");

        agentTraceService.recordToolResult("trip-1", "run-1", payload);

        ArgumentCaptor<AgentTraceRecord> captor = ArgumentCaptor.forClass(AgentTraceRecord.class);
        verify(agentTraceMapper).insert(captor.capture());
        AgentTraceRecord record = captor.getValue();
        assertThat(record.getKind()).isEqualTo("tool");
        assertThat(record.getAgentName()).isEqualTo("get_city_weather");
        assertThat(record.getRound()).isEqualTo(2);
        assertThat(record.getDurationMs()).isEqualTo(37);
        assertThat(record.getOutputText()).isEqualTo("{\"city\":\"成都\"} → {\"temp\":18}");
    }

    @Test
    @DisplayName("工具轨迹缺 runId 直接跳过，不写脏行")
    void skipsToolEventWithoutRun() {
        Map<String, Object> payload = new HashMap<>();
        payload.put("agent", "geocode_place");

        assertThat(agentTraceService.recordToolResult("trip-1", " ", payload)).isNull();
        verify(agentTraceMapper, never()).insert(any(AgentTraceRecord.class));
    }

    @Test
    @DisplayName("视图带 kind，调试台据此区分节点与工具")
    void viewExposesKind() {
        AgentTraceRecord toolRecord = record(3L, "trip-9", "run-a", "get_city_weather", 1, "ok", "{}");
        toolRecord.setKind("tool");
        when(agentTraceMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(toolRecord));

        List<AgentTraceView> views = agentTraceService.listByTrip("trip-9");

        assertThat(views.get(0).kind()).isEqualTo("tool");
    }

    @Test
    @DisplayName("按行程查轨迹：同一行程跨 run 的轨迹都返回，顺序与写入一致")
    void listsTracesByTrip() {
        when(agentTraceMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(
                record(1L, "trip-9", "run-a", "intake", 1, "ok", "{}"),
                record(2L, "trip-9", "run-b", "intake", 1, "ok", "{}")));

        List<AgentTraceView> views = agentTraceService.listByTrip("trip-9");

        assertThat(views).extracting(AgentTraceView::id).containsExactly(1L, 2L);
        assertThat(views).extracting(AgentTraceView::runId).containsExactly("run-a", "run-b");
        assertThat(views).allSatisfy(view -> assertThat(view.tripId()).isEqualTo("trip-9"));
    }

    @Test
    @DisplayName("回放：目标轨迹 + 同 run 完整时间线")
    void replayReturnsTargetAndTimeline() {
        when(agentTraceMapper.selectById(7L))
                .thenReturn(record(7L, "trip-9", "run-a", "planner", 1, "ok", "{\"draft\":1}"));
        when(agentTraceMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(
                record(6L, "trip-9", "run-a", "intake", 1, "ok", "{}"),
                record(7L, "trip-9", "run-a", "planner", 1, "ok", "{\"draft\":1}")));

        AgentReplayView replay = agentTraceService.replay(7L);

        assertThat(replay.trace().id()).isEqualTo(7L);
        assertThat(replay.trace().outputText()).isEqualTo("{\"draft\":1}");
        assertThat(replay.timeline()).extracting(AgentTraceView::agentName)
                .containsExactly("intake", "planner");
        assertThat(replay.tripId()).isEqualTo("trip-9");
        assertThat(replay.runId()).isEqualTo("run-a");
    }

    @Test
    @DisplayName("回放不存在的轨迹返回 404 业务异常，而不是空对象")
    void replayMissingTraceThrows() {
        when(agentTraceMapper.selectById(404L)).thenReturn(null);

        assertThatThrownBy(() -> agentTraceService.replay(404L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("轨迹不存在");
    }

    @Test
    @DisplayName("空 tripId 直接拒绝，不发起全表查询")
    void rejectsBlankTripId() {
        assertThatThrownBy(() -> agentTraceService.listByTrip(" "))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("tripId");
    }

    private Map<String, Object> event(String agent, int round, String status, String digest, int ms, String reason) {
        Map<String, Object> event = new HashMap<>();
        event.put("type", "agent.result");
        event.put("agent", agent);
        event.put("round", round);
        event.put("status", status);
        event.put("digest", digest);
        event.put("ms", ms);
        event.put("reason", reason);
        return event;
    }

    private Map<String, Object> toolEvent(String tool, int round, long seq, String status, String reason) {
        Map<String, Object> event = new HashMap<>();
        event.put("type", "tool.result");
        event.put("agent", tool);
        event.put("round", round);
        event.put("seq", seq);
        event.put("status", status);
        event.put("ms", 30);
        event.put("reason", reason);
        return event;
    }

    private AgentTraceRecord record(Long id, String tripId, String runId, String agent,
                                    int round, String status, String output) {
        AgentTraceRecord record = new AgentTraceRecord();
        record.setId(id);
        record.setTripId(tripId);
        record.setRunId(runId);
        record.setAgentName(agent);
        record.setRound(round);
        record.setStatus(status);
        record.setDurationMs(10);
        record.setOutputDigest("digest");
        record.setOutputText(output);
        return record;
    }
}
