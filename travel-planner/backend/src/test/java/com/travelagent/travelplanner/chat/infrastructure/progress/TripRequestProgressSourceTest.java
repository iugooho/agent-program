package com.travelagent.travelplanner.chat.infrastructure.progress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.travelagent.travelplanner.chat.domain.PlanningStage;
import com.travelagent.travelplanner.chat.domain.PlanningStatus;
import com.travelagent.travelplanner.chat.domain.TripRequest;
import com.travelagent.travelplanner.chat.domain.TripRequestRepository;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 进度占位实现只根据真实字段推导阶段，不伪造后续进度。 */
class TripRequestProgressSourceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 10, 0);

    private final TripRequestRepository repository = mock(TripRequestRepository.class);
    private final TripRequestProgressSource source = new TripRequestProgressSource(repository);

    @Test
    @DisplayName("未解析的请求停在解析需求阶段")
    void unparsedRequestReportsParsingStage() {
        when(repository.findById(7L)).thenReturn(Optional.of(
                new TripRequest(7L, 9L, "{\"message\":\"去云南\"}", null, NOW)));

        var progress = source.progress(7L).orElseThrow();

        assertThat(progress.currentStage()).isEqualTo(PlanningStage.REQUEST_PARSING);
        assertThat(progress.status()).isEqualTo(PlanningStatus.RUNNING);
        assertThat(progress.percent()).isEqualTo(7);
        assertThat(progress.message()).contains("模块 C");
    }

    @Test
    @DisplayName("解析完成后停在交通阶段并等待行程编排")
    void parsedRequestWaitsForItinerary() {
        when(repository.findById(7L)).thenReturn(Optional.of(
                new TripRequest(7L, 9L, "{\"message\":\"去云南\"}", NOW, NOW)));

        var progress = source.progress(7L).orElseThrow();

        assertThat(progress.currentStage()).isEqualTo(PlanningStage.TRANSPORT);
        assertThat(progress.status()).isEqualTo(PlanningStatus.WAITING);
        assertThat(progress.percent()).isEqualTo(14);
        assertThat(progress.message()).contains("等待行程编排");
    }

    @Test
    @DisplayName("请求不存在时返回空，由上层转成 404")
    void missingRequestReturnsEmpty() {
        when(repository.findById(7L)).thenReturn(Optional.empty());

        assertThat(source.progress(7L)).isEmpty();
    }
}
