package com.travelagent.travelplanner.stats.infrastructure.aspect;

import com.travelagent.travelplanner.itinerary.application.TravelAgentService;
import com.travelagent.travelplanner.stats.application.StatsEventRecorder;
import java.util.List;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 行程生成埋点切面。
 *
 * <p>不改 TravelAgentService 的构造参数，避免影响已有的单元测试；用切面在旁边计时，
 * 成功记一条 TRIP_GENERATED，失败也记一条（success=false），这样大屏能看到失败率。</p>
 */
@Aspect
@Component
public class TripPlanMetricsAspect {

    private static final Logger log = LoggerFactory.getLogger(TripPlanMetricsAspect.class);

    private final StatsEventRecorder statsEventRecorder;

    /**
     * 创建切面。
     *
     * @param statsEventRecorder 埋点记录器
     */
    public TripPlanMetricsAspect(StatsEventRecorder statsEventRecorder) {
        this.statsEventRecorder = statsEventRecorder;
    }

    /**
     * 环绕规划方法计时并埋点。
     *
     * @param joinPoint 切点
     * @return 原方法返回值
     * @throws Throwable 原方法抛出的异常
     */
    @Around("execution(* com.travelagent.travelplanner.itinerary.application.TravelAgentService.plan(..))")
    public Object recordPlanMetrics(ProceedingJoinPoint joinPoint) throws Throwable {
        long startedAt = System.currentTimeMillis();
        try {
            Object result = joinPoint.proceed();
            record(result, (int) (System.currentTimeMillis() - startedAt), true);
            return result;
        } catch (Throwable throwable) {
            record(null, (int) (System.currentTimeMillis() - startedAt), false);
            throw throwable;
        }
    }

    private void record(Object result, int durationMs, boolean success) {
        try {
            if (success && result instanceof TravelAgentService.PlanningResult planning) {
                List<String> destinations = planning.request().destinations();
                String destination = destinations == null || destinations.isEmpty() ? null : destinations.get(0);
                statsEventRecorder.recordTripGenerated(destination, durationMs, null);
            } else {
                statsEventRecorder.recordToolCalled("travel-agent.plan", false, true, durationMs);
            }
        } catch (RuntimeException exception) {
            log.warn("行程埋点失败，不影响主流程：{}", exception.getMessage());
        }
    }
}
