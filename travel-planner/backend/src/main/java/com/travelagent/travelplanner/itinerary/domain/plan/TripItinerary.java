package com.travelagent.travelplanner.itinerary.domain.plan;

import java.util.List;
import java.util.Optional;

/**
 * 完整行程方案，是导出与版本快照的唯一数据来源。
 *
 * @param title 行程标题
 * @param summary 行程摘要
 * @param startDate 出发日期，格式 yyyy-MM-dd
 * @param totalDays 总天数
 * @param travelers 出行人数
 * @param destinations 目的地城市
 * @param days 每日行程
 * @param budget 预算拆分
 * @param warnings 冲突与提示
 * @param evidences 工具证据
 */
public record TripItinerary(
        String title,
        String summary,
        String startDate,
        int totalDays,
        int travelers,
        List<String> destinations,
        List<TripDayPlan> days,
        BudgetBreakdown budget,
        List<ItineraryWarning> warnings,
        List<ToolEvidenceRef> evidences) {

    /**
     * 紧凑构造，保证集合字段非空。
     */
    public TripItinerary {
        destinations = destinations == null ? List.of() : List.copyOf(destinations);
        days = days == null ? List.of() : List.copyOf(days);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
        evidences = evidences == null ? List.of() : List.copyOf(evidences);
        budget = budget == null ? BudgetBreakdown.empty(Math.max(travelers, 1)) : budget;
    }

    /**
     * 生成结构完整的空行程。
     *
     * @param title 标题
     * @param startDate 出发日期
     * @param totalDays 天数
     * @param travelers 人数
     * @return 空行程
     */
    public static TripItinerary empty(String title, String startDate, int totalDays, int travelers) {
        return new TripItinerary(title, null, startDate, totalDays, travelers, List.of(), List.of(),
                BudgetBreakdown.empty(travelers), List.of(), List.of());
    }

    /**
     * 按天序号查询当天行程。
     *
     * @param dayNo 天序号
     * @return 单日行程
     */
    public Optional<TripDayPlan> findDay(int dayNo) {
        return days.stream().filter(day -> day.dayNo() == dayNo).findFirst();
    }

    /**
     * 返回替换每日行程后的新行程。
     *
     * @param newDays 新每日行程
     * @return 新行程
     */
    public TripItinerary withDays(List<TripDayPlan> newDays) {
        return new TripItinerary(title, summary, startDate, newDays.size(), travelers, destinations, newDays,
                budget, warnings, evidences);
    }

    /**
     * 返回替换预算后的新行程。
     *
     * @param newBudget 新预算
     * @return 新行程
     */
    public TripItinerary withBudget(BudgetBreakdown newBudget) {
        return new TripItinerary(title, summary, startDate, totalDays, travelers, destinations, days,
                newBudget, warnings, evidences);
    }

    /**
     * 返回替换告警后的新行程。
     *
     * @param newWarnings 新告警
     * @return 新行程
     */
    public TripItinerary withWarnings(List<ItineraryWarning> newWarnings) {
        return new TripItinerary(title, summary, startDate, totalDays, travelers, destinations, days,
                budget, newWarnings, evidences);
    }

    /**
     * 返回替换标题后的新行程。
     *
     * @param newTitle 新标题
     * @return 新行程
     */
    public TripItinerary withTitle(String newTitle) {
        return new TripItinerary(newTitle, summary, startDate, totalDays, travelers, destinations, days,
                budget, warnings, evidences);
    }

    /**
     * 统计全部景点数量。
     *
     * @return 景点总数
     */
    public int attractionCount() {
        return days.stream().mapToInt(TripDayPlan::attractionCount).sum();
    }
}
