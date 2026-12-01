package com.travelagent.travelplanner.stats.infrastructure.aspect;

import com.travelagent.travelplanner.stats.application.StatsEventRecorder;
import java.util.Map;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 智能体环节耗时埋点切面。
 *
 * <p>行程生成由需求解析、数据查询、行程编排、结果校验四段组成，四段由不同的协作组件完成。
 * 这里对这几个组件的方法环绕计时，不改 TravelAgentService 的构造参数，也不往业务类里塞统计代码。</p>
 */
@Aspect
@Component
public class AgentStepMetricsAspect {

    private static final Logger log = LoggerFactory.getLogger(AgentStepMetricsAspect.class);

    private static final Map<String, String> STEP_NAMES = Map.of(
            "extract", "需求解析",
            "parse", "规则解析",
            "collect", "数据查询",
            "compose", "行程编排",
            "validateRequest", "请求校验",
            "validateItinerary", "结果校验");

    private final StatsEventRecorder statsEventRecorder;

    /**
     * 创建切面。
     *
     * @param statsEventRecorder 埋点记录器
     */
    public AgentStepMetricsAspect(StatsEventRecorder statsEventRecorder) {
        this.statsEventRecorder = statsEventRecorder;
    }

    /**
     * 环绕四段协作方法计时，成功后记一条环节耗时事件。
     *
     * @param joinPoint 切点
     * @return 原方法返回值
     * @throws Throwable 原方法抛出的异常
     */
    @Around("execution(* com.travelagent.travelplanner.itinerary.application.RequirementModel.extract(..))"
            + " || execution(* com.travelagent.travelplanner.itinerary.application.RuleBasedRequirementParser.parse(..))"
            + " || execution(* com.travelagent.travelplanner.itinerary.application.TravelDataGateway.collect(..))"
            + " || execution(* com.travelagent.travelplanner.itinerary.application.ItineraryComposer.compose(..))"
            + " || execution(* com.travelagent.travelplanner.itinerary.application.ItineraryValidator.validateRequest(..))"
            + " || execution(* com.travelagent.travelplanner.itinerary.application.ItineraryValidator.validateItinerary(..))")
    public Object recordStepMetrics(ProceedingJoinPoint joinPoint) throws Throwable {
        String stepName = stepName(joinPoint);
        long startedAt = System.nanoTime();
        boolean success = false;
        try {
            Object result = joinPoint.proceed();
            success = true;
            return result;
        } finally {
            record(stepName, elapsedDecims(startedAt), success);
        }
    }

    /**
     * 把纳秒差值换成「十分之一毫秒」的整数。
     *
     * <p>这几个环节都是本地内存计算（规则解析、本地数据、模板编排），单次常常只有零点几毫秒。
     * 以前按整数毫秒存，{@code (int) (millis)} 一截断全部变成 0，大屏「环节平均耗时」就成了一排
     * 柱长为 0 的空图。这里统一用 0.1ms 作单位存（0.3ms 记 3），对外返回时再除以 10，
     * 既不用改列类型，也能让六个环节的柱子真正拉开差距。</p>
     *
     * @param startedAt 起始纳秒
     * @return 耗时（单位 0.1 毫秒，最小 1）
     */
    private static int elapsedDecims(long startedAt) {
        long nanos = System.nanoTime() - startedAt;
        return Math.max((int) Math.round(nanos / 100_000.0), 1);
    }

    private void record(String stepName, int durationMs, boolean success) {
        try {
            statsEventRecorder.recordAgentStep(stepName, durationMs, success);
        } catch (RuntimeException exception) {
            log.warn("环节埋点失败，不影响主流程：{}", exception.getMessage());
        }
    }

    private static String stepName(ProceedingJoinPoint joinPoint) {
        String method = joinPoint.getSignature().getName();
        return STEP_NAMES.getOrDefault(method, method);
    }
}
