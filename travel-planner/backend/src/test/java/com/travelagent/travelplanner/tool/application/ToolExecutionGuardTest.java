package com.travelagent.travelplanner.tool.application;

import com.travelagent.travelplanner.domain.tool.ToolDegradeReason;
import com.travelagent.travelplanner.domain.tool.ToolProvenance;
import com.travelagent.travelplanner.domain.tool.ToolResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证熔断、限流与降级收敛：工具层对调用方承诺"永远有结构返回"。
 */
class ToolExecutionGuardTest {

    private static final String TOOL = "search_attractions";

    @Test
    @DisplayName("正常执行时直接返回工具结果")
    void returnsSupplierResult() {
        ToolExecutionGuard guard = new ToolExecutionGuard();
        ToolResult<String> expected = ToolResult.ok("ok", provenance());

        ToolResult<String> actual = guard.call(TOOL, "景点", () -> expected, "空");

        assertThat(actual.data()).isEqualTo("ok");
        assertThat(actual.isDegraded()).isFalse();
    }

    @Test
    @DisplayName("异常被收敛为降级结果而不是抛出")
    void convertsExceptionToDegradedResult() {
        ToolExecutionGuard guard = new ToolExecutionGuard();

        ToolResult<String> actual = guard.call(TOOL, "景点", () -> {
            throw new IllegalStateException("数据源炸了");
        }, "兜底");

        assertThat(actual.isDegraded()).isTrue();
        assertThat(actual.data()).isEqualTo("兜底");
        assertThat(actual.warnings()).anyMatch(w -> w.contains("数据源炸了"));
    }

    @Test
    @DisplayName("连续失败达到阈值后熔断，后续直接短路")
    void opensCircuitAfterFailures() {
        ToolExecutionGuard guard = new ToolExecutionGuard();
        AtomicInteger attempts = new AtomicInteger();

        for (int index = 0; index < 5; index++) {
            guard.call(TOOL, "景点", () -> {
                attempts.incrementAndGet();
                throw new IllegalStateException("失败");
            }, "兜底");
        }
        ToolResult<String> afterTrip = guard.call(TOOL, "景点", () -> {
            attempts.incrementAndGet();
            return ToolResult.ok("不该执行", provenance());
        }, "兜底");

        assertThat(attempts.get()).isEqualTo(5);
        assertThat(afterTrip.isDegraded()).isTrue();
        assertThat(afterTrip.provenance().degradeReason()).isEqualTo(ToolDegradeReason.CIRCUIT_OPEN);
        assertThat(guard.isCircuitOpen(TOOL)).isTrue();
    }

    @Test
    @DisplayName("超时异常被归类为 TIMEOUT")
    void classifiesTimeout() {
        ToolExecutionGuard guard = new ToolExecutionGuard();

        ToolResult<String> actual = guard.call(TOOL, "景点", () -> {
            throw new java.io.UncheckedIOException(new java.net.SocketTimeoutException("read timeout"));
        }, "兜底");

        assertThat(actual.provenance().degradeReason()).isEqualTo(ToolDegradeReason.TIMEOUT);
    }

    @Test
    @DisplayName("降级结果带可展示的摘要")
    void summaryContainsReason() {
        ToolExecutionGuard guard = new ToolExecutionGuard();
        ToolResult<String> degraded = guard.call(TOOL, "景点", () -> {
            throw new IllegalStateException("boom");
        }, "兜底");

        assertThat(ToolExecutionGuard.summary(TOOL, degraded)).contains("search_attractions");
    }

    @Test
    @DisplayName("未熔断的工具不报告熔断")
    void freshGuardNotOpen() {
        ToolExecutionGuard guard = new ToolExecutionGuard();
        assertThat(guard.isCircuitOpen(TOOL)).isFalse();
    }

    @Test
    @DisplayName("成功调用会重置失败计数")
    void successResetsFailures() {
        ToolExecutionGuard guard = new ToolExecutionGuard();
        for (int index = 0; index < 4; index++) {
            guard.call(TOOL, "景点", () -> {
                throw new IllegalStateException("失败");
            }, "兜底");
        }
        guard.call(TOOL, "景点", () -> ToolResult.ok("ok", provenance()), "兜底");
        for (int index = 0; index < 4; index++) {
            guard.call(TOOL, "景点", () -> {
                throw new IllegalStateException("失败");
            }, "兜底");
        }

        assertThat(guard.isCircuitOpen(TOOL)).isFalse();
    }

    @Test
    @DisplayName("降级列表不为空")
    void degradedHasWarnings() {
        ToolExecutionGuard guard = new ToolExecutionGuard();
        ToolResult<String> actual = guard.call(TOOL, "景点", () -> {
            throw new IllegalStateException("x");
        }, "兜底");
        assertThat(actual.warnings()).isNotEmpty();
    }

    @Test
    @DisplayName("兜底数据被原样返回")
    void fallbackPassedThrough() {
        ToolExecutionGuard guard = new ToolExecutionGuard();
        List<String> fallback = List.of("演示");
        ToolResult<List<String>> actual = guard.call("get_weather", "天气", () -> {
            throw new IllegalStateException("x");
        }, fallback);
        assertThat(actual.data()).isEqualTo(fallback);
    }

    private static ToolProvenance provenance() {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        return ToolProvenance.fresh("测试源", now, now.plusSeconds(600));
    }
}
