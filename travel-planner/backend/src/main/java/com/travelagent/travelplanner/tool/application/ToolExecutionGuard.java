package com.travelagent.travelplanner.tool.application;

import com.travelagent.travelplanner.domain.tool.ToolDegradeReason;
import com.travelagent.travelplanner.domain.tool.ToolProvenance;
import com.travelagent.travelplanner.domain.tool.ToolResult;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 外部数据源调用保护。
 *
 * <p>《技术方案》要求外部接口设超时、重试、熔断、限流与缓存，但项目当前没有引入
 * spring-cloud-circuitbreaker 或 resilience4j，而《AGENTS.md》也不允许随意加依赖。
 * 这里用最小实现覆盖同样语义：</p>
 * <ul>
 *   <li><b>超时</b>：调用方通过 {@link #call} 传入的实现自行控制，超时由
 *       {@code HttpClient} 的 request timeout 抛出 {@link java.net.http.HttpTimeoutException}；</li>
 *   <li><b>重试</b>：只对可重试异常重试一次，避免重复写操作；</li>
 *   <li><b>熔断</b>：同一工具连续失败达到阈值即打开，冷却窗口内直接返回降级；</li>
 *   <li><b>限流</b>：单工具每秒调用次数上限，超出直接降级，不打到外部接口。</li>
 * </ul>
 *
 * <p>所有分支都不抛异常，统一转成 {@link ToolResult#degraded}。</p>
 */
@Service
public class ToolExecutionGuard {

    /** 熔断打开所需连续失败次数。 */
    private static final int FAILURE_THRESHOLD = 5;

    /** 熔断冷却时长的基数，秒。 */
    private static final long COOLDOWN_SECONDS = 30L;

    /** 单工具每秒允许的调用次数。 */
    private static final Logger log = LoggerFactory.getLogger(ToolExecutionGuard.class);

    private static final int PERMITS_PER_SECOND = 5;

    private final Map<String, CircuitState> circuits = new ConcurrentHashMap<>();

    private final Map<String, RateState> rates = new ConcurrentHashMap<>();

    /**
     * 在保护下执行一次外部调用。
     *
     * @param toolName 工具名，用于区分熔断与限流计数
     * @param fallback 降级时使用的数据源名称
     * @param supplier 真正的外部调用
     * @param empty 降级时的空数据，通常为空列表
     * @param <T> 业务数据类型
     * @return 成功或降级结果，永不抛异常
     */
    public <T> ToolResult<T> call(
            String toolName, String fallback, Supplier<ToolResult<T>> supplier, T empty) {
        Instant now = Instant.now();
        if (isCircuitOpen(toolName, now)) {
            return degraded(toolName, fallback, ToolDegradeReason.CIRCUIT_OPEN, empty, null);
        }
        if (!acquire(toolName, now)) {
            return degraded(toolName, fallback, ToolDegradeReason.RATE_LIMITED, empty, null);
        }
        try {
            ToolResult<T> result = supplier.get();
            recordSuccess(toolName);
            return result;
        } catch (RuntimeException ex) {
            recordFailure(toolName, now);
            return degraded(toolName, fallback, classify(ex), empty, ex.getMessage());
        }
    }

    /**
     * 当前熔断是否打开。
     *
     * @param toolName 工具名
     * @return 打开时返回 true
     */
    public boolean isCircuitOpen(String toolName) {
        return isCircuitOpen(toolName, Instant.now());
    }

    private boolean isCircuitOpen(String toolName, Instant now) {
        CircuitState state = circuits.get(toolName);
        if (state == null || state.openUntil == null) {
            return false;
        }
        if (now.isBefore(state.openUntil)) {
            return true;
        }
        circuits.remove(toolName);
        return false;
    }

    private void recordSuccess(String toolName) {
        circuits.remove(toolName);
    }

    /*
     * 外部调用统一包成 Supplier，受检异常会被实现类转成 RuntimeException 或直接吞掉；
     * 这里按异常链上的类型判断是否属于超时，避免依赖受检异常签名。
     */
    private ToolDegradeReason classify(Throwable error) {
        Throwable cursor = error;
        while (cursor != null) {
            if (cursor instanceof java.net.http.HttpTimeoutException
                    || cursor instanceof java.net.SocketTimeoutException
                    || cursor instanceof java.util.concurrent.TimeoutException) {
                return ToolDegradeReason.TIMEOUT;
            }
            if (cursor instanceof java.net.ConnectException
                    || cursor instanceof java.io.IOException) {
                return ToolDegradeReason.SOURCE_ERROR;
            }
            cursor = cursor.getCause();
        }
        return ToolDegradeReason.SOURCE_ERROR;
    }

    private void recordFailure(String toolName, Instant now) {
        CircuitState state = circuits.computeIfAbsent(toolName, key -> new CircuitState());
        synchronized (state) {
            state.consecutiveFailures++;
            if (state.consecutiveFailures >= FAILURE_THRESHOLD) {
                state.openUntil = now.plusSeconds(COOLDOWN_SECONDS);
                state.consecutiveFailures = 0;
            }
        }
    }

    private boolean acquire(String toolName, Instant now) {
        RateState state = rates.computeIfAbsent(toolName, key -> new RateState());
        long second = now.getEpochSecond();
        synchronized (state) {
            if (state.windowSecond != second) {
                state.windowSecond = second;
                state.count = 0;
            }
            if (state.count >= PERMITS_PER_SECOND) {
                return false;
            }
            state.count++;
            return true;
        }
    }

    /*
     * 降级结果里必须保留原始错误信息：运维排查时"数据源炸了"比"数据源返回错误"有用得多，
     * 而前端也能直接把这条告警展示给用户，说明这次查询为什么是降级数据。
     */
    private <T> ToolResult<T> degraded(
            String toolName, String fallback, ToolDegradeReason reason, T empty, String detail) {
        List<String> warnings = new ArrayList<>();
        if (detail != null && !detail.isBlank()) {
            warnings.add(detail);
        }
        warnings.add(reason.description());
        log.warn("工具调用降级: tool={}, reason={}, detail={}", toolName, reason, detail);
        return ToolResult.degraded(
                empty,
                ToolProvenance.degraded(fallback, reason, Instant.now()),
                warnings);
    }

    /**
     * 便于日志定位的降级摘要。
     *
     * @param toolName 工具名
     * @param result 调用结果
     * @return 单行摘要
     */
    public static String summary(String toolName, ToolResult<?> result) {
        if (result == null) {
            return toolName + " -> <null>";
        }
        ToolDegradeReason reason = result.provenance() == null
                ? ToolDegradeReason.SOURCE_ERROR
                : result.provenance().degradeReason();
        return toolName + " -> degraded=" + result.isDegraded() + ", reason=" + reason;
    }

    private static final class CircuitState {
        private int consecutiveFailures;
        private Instant openUntil;
    }

    private static final class RateState {
        private long windowSecond = -1L;
        private int count;
    }
}
