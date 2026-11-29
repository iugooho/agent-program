package com.travelagent.travelplanner.agent.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;

import com.travelagent.travelplanner.agent.infrastructure.persistence.AgentTraceMapper;
import com.travelagent.travelplanner.agent.infrastructure.persistence.AgentTraceRecord;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

/**
 * 轨迹落库的三条底线：字段映射对、重复事件不炸、脏事件不写半行。
 */
@ExtendWith(MockitoExtension.class)
class AgentTraceServiceTest {

    @Mock
    private AgentTraceMapper agentTraceMapper;

    @InjectMocks
    private AgentTraceService agentTraceService;

    @Test
    @DisplayName("agent.result 的字段照表结构落下来")
    void mapsAgentResultFields() {
        agentTraceService.recordAgentResult("trip-1", "run-1", event("risk", 2, "degraded", 0.123, 88, "天气源超时"));

        ArgumentCaptor<AgentTraceRecord> captor = ArgumentCaptor.forClass(AgentTraceRecord.class);
        verify(agentTraceMapper).insert(captor.capture());
        AgentTraceRecord record = captor.getValue();
        assertThat(record.getTripId()).isEqualTo("trip-1");
        assertThat(record.getRunId()).isEqualTo("run-1");
        assertThat(record.getAgentName()).isEqualTo("risk");
        assertThat(record.getRound()).isEqualTo(2);
        assertThat(record.getStatus()).isEqualTo("degraded");
        assertThat(record.getDurationMs()).isEqualTo(88);
        assertThat(record.getOutputDigest()).isEqualTo("0.123");
        assertThat(record.getErrorMsg()).isEqualTo("天气源超时");
    }

    @Test
    @DisplayName("唯一键冲突当作重复事件吞掉，不让整条事件流挂")
    void duplicateIsSwallowed() {
        when(agentTraceMapper.insert(any(AgentTraceRecord.class))).thenThrow(new DuplicateKeyException("uk_trace_run_agent"));

        boolean written = agentTraceService.recordAgentResult("trip-1", "run-1", event("route", 1, "ok", 0.5, 10, ""));

        assertThat(written).isFalse();
    }

    @Test
    @DisplayName("缺 agent 的事件直接跳过，不写脏行")
    void skipsEventWithoutAgent() {
        Map<String, Object> broken = new HashMap<>();
        broken.put("ms", 5);

        boolean written = agentTraceService.recordAgentResult("trip-1", "run-1", broken);

        assertThat(written).isFalse();
        verify(agentTraceMapper, never()).insert(any(AgentTraceRecord.class));
    }

    @Test
    @DisplayName("超长 reason 被截到列宽，不让 insert 报错")
    void truncatesLongReason() {
        String longReason = "x".repeat(600);

        agentTraceService.recordAgentResult("trip-1", "run-1", event("join", 1, "failed", 0.9, 3, longReason));

        ArgumentCaptor<AgentTraceRecord> captor = ArgumentCaptor.forClass(AgentTraceRecord.class);
        verify(agentTraceMapper).insert(captor.capture());
        assertThat(captor.getValue().getErrorMsg()).hasSize(512);
    }

    private Map<String, Object> event(String agent, int round, String status, double digest, int ms, String reason) {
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
}
