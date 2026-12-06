package com.travelagent.travelplanner.stats.infrastructure.aspect;

import com.travelagent.travelplanner.common.error.BusinessException;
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
 * 成功记一条 TRIP_GENERATED 和一条 TOOL_CALLED（成功），失败记一条 TOOL_CALLED（失败、非降级）。
 * 降级与否取自 {@code PlanningResult.mode()}：走规则解析（rule+java）说明模型没接上，算一次降级。</p>
 */
@Aspect
@Component
@SuppressWarnings("deprecation")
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
            // 参数不合法（例如出发地和目的地写成同一个城市）属于 4xx 客户端错误，
            // 规划根本没跑起来，不该算成「工具调用失败」去拉低大屏的成功率
            if (!(throwable instanceof BusinessException)) {
                record(null, (int) (System.currentTimeMillis() - startedAt), false);
            }
            throw throwable;
        }
    }

    private void record(Object result, int durationMs, boolean success) {
        try {
            // 「会话」在这套系统里等于「一次有效的规划会话」：用户提交一次行程规划就是开一次会话。
            // 项目里没有独立的会话实体（没有 Conversation 表），所以挂在这里；失败但不算 4xx 的那次
            // 也记会话，这样「会话数 → 行程数」的漏斗能真实反映「进来的人有多少跑出了行程」。
            statsEventRecorder.recordConversationCreated(null);
            if (success && result instanceof TravelAgentService.PlanningResult planning) {
                List<String> destinations = planning.request().destinations();
                String destination = destinations == null || destinations.isEmpty() ? null : destinations.get(0);
                statsEventRecorder.recordTripGenerated(destination, durationMs, null);
                // 成功路径也必须记一次工具调用：不然「工具成功率」的分母恒为 0，大屏只能显示 0.00%
                boolean degraded = "rule+java".equals(planning.mode());
                statsEventRecorder.recordToolCalled("travel-agent.plan", true, degraded, durationMs);
            } else {
                // 规划失败记「失败但不降级」：降级是「模型没接上、走了规则解析」，失败是「根本没出结果」，
                // 早期把这两件事记成同一条事件，会让降级次数虚高、成功率口径失真
                statsEventRecorder.recordToolCalled("travel-agent.plan", false, false, durationMs);
            }
        } catch (RuntimeException exception) {
            log.warn("行程埋点失败，不影响主流程：{}", exception.getMessage());
        }
    }
}
