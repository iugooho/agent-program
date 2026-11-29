package com.travelagent.travelplanner.itinerary.application.engine;

import com.travelagent.travelplanner.itinerary.domain.plan.IntensityLevel;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItem;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItemType;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryRequirement;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryWarning;
import com.travelagent.travelplanner.itinerary.domain.plan.TripDayPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * 行程冲突校验器，输出结构化告警而不抛异常，由上层决定是否阻断。
 *
 * <p>覆盖七类规则：跨城往返、重复换乘、时间重叠、预约条件、用户禁忌、每日强度、每日时间边界。</p>
 */
@Service
public class ConflictValidator {

    private static final String CODE_ROUND_TRIP = "ROUND_TRIP_TIGHT";
    private static final String CODE_REPEATED_TRANSFER = "REPEATED_TRANSFER";
    private static final String CODE_TIME_OVERLAP = "TIME_OVERLAP";
    private static final String CODE_RESERVATION = "RESERVATION_REQUIRED";
    private static final String CODE_FORBIDDEN = "FORBIDDEN_ITEM_MATCHED";
    private static final String CODE_INTENSITY = "INTENSITY_EXCEEDED";
    private static final String CODE_DAY_BOUNDARY = "DAY_BOUNDARY";
    private static final String CODE_MEAL_MISSING = "MEAL_MISSING";
    private static final String CODE_BUDGET = "BUDGET_EXCEEDED";

    private static final int MAX_WARNINGS = 50;

    private final ItineraryEngineSettings settings;

    /**
     * 创建校验器。
     *
     * @param settings 规则参数
     */
    public ConflictValidator(ItineraryEngineSettings settings) {
        this.settings = settings;
    }

    /**
     * 校验整条行程。
     *
     * @param itinerary 行程
     * @param requirement 需求，可为 null
     * @return 去重后的告警列表
     */
    public List<ItineraryWarning> validate(TripItinerary itinerary, ItineraryRequirement requirement) {
        List<ItineraryWarning> warnings = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        checkRoundTrip(itinerary, warnings, seen);
        for (TripDayPlan day : itinerary.days()) {
            checkRepeatedTransfer(day, warnings, seen);
            checkTimeOverlap(day, warnings, seen);
            checkReservation(day, warnings, seen);
            checkForbidden(day, requirement, warnings, seen);
            checkIntensity(day, warnings, seen);
            checkDayBoundary(day, warnings, seen);
            checkMeals(day, warnings, seen);
        }
        if (itinerary.budget() != null && itinerary.budget().overBudget()) {
            add(warnings, seen, ItineraryWarning.warn(CODE_BUDGET, null,
                    "合计费用超出预算 " + itinerary.budget().total().subtract(itinerary.budget().budgetLimit()) + " 元"));
        }
        if (warnings.size() > MAX_WARNINGS) {
            return List.copyOf(warnings.subList(0, MAX_WARNINGS));
        }
        return List.copyOf(warnings);
    }

    private void checkRoundTrip(TripItinerary itinerary, List<ItineraryWarning> warnings, Set<String> seen) {
        List<String> cities = itinerary.destinations();
        if (cities.size() < 2) {
            return;
        }
        if (cities.get(0).equals(cities.get(cities.size() - 1)) && itinerary.totalDays() < 3) {
            add(warnings, seen, ItineraryWarning.warn(CODE_ROUND_TRIP, null,
                    "行程在 " + cities.get(0) + " 往返，天数不足 3 天，跨城安排偏紧"));
        }
    }

    private void checkRepeatedTransfer(TripDayPlan day, List<ItineraryWarning> warnings, Set<String> seen) {
        long transfers = day.items().stream().filter(item -> item.type() == ItineraryItemType.TRANSPORT).count();
        if (transfers >= 2) {
            add(warnings, seen, ItineraryWarning.warn(CODE_REPEATED_TRANSFER, day.dayNo(),
                    "第 " + day.dayNo() + " 天有 " + transfers + " 段交通，换乘次数偏多"));
        }
    }

    private void checkTimeOverlap(TripDayPlan day, List<ItineraryWarning> warnings, Set<String> seen) {
        List<ItineraryItem> items = day.items();
        for (int i = 0; i < items.size(); i++) {
            for (int j = i + 1; j < items.size(); j++) {
                if (items.get(i).overlaps(items.get(j))) {
                    add(warnings, seen, ItineraryWarning.error(CODE_TIME_OVERLAP, day.dayNo(),
                            "第 " + day.dayNo() + " 天「" + items.get(i).title() + "」与「"
                                    + items.get(j).title() + "」时间重叠"));
                }
            }
        }
    }

    private void checkReservation(TripDayPlan day, List<ItineraryWarning> warnings, Set<String> seen) {
        for (ItineraryItem item : day.items()) {
            String text = (item.title() == null ? "" : item.title())
                    + (item.notes() == null ? "" : item.notes());
            if (text.contains("预约") || text.contains("限流") || text.contains("实名")) {
                add(warnings, seen, ItineraryWarning.warn(CODE_RESERVATION, day.dayNo(),
                        "「" + item.title() + "」需要提前预约或实名验证"));
            }
        }
    }

    private void checkForbidden(
            TripDayPlan day,
            ItineraryRequirement requirement,
            List<ItineraryWarning> warnings,
            Set<String> seen) {
        if (requirement == null) {
            return;
        }
        List<String> forbidden = normalize(requirement.forbiddenItems());
        if (forbidden.isEmpty()) {
            return;
        }
        for (ItineraryItem item : day.items()) {
            String text = ((item.title() == null ? "" : item.title())
                    + (item.notes() == null ? "" : item.notes())
                    + (item.location() == null ? "" : item.location())).toLowerCase(Locale.ROOT);
            for (String token : forbidden) {
                if (text.contains(token.toLowerCase(Locale.ROOT))) {
                    add(warnings, seen, ItineraryWarning.warn(CODE_FORBIDDEN, day.dayNo(),
                            "第 " + day.dayNo() + " 天「" + item.title() + "」命中用户禁忌「" + token + "」"));
                }
            }
        }
    }

    private void checkIntensity(TripDayPlan day, List<ItineraryWarning> warnings, Set<String> seen) {
        IntensityLevel intensity = day.intensity() == null ? IntensityLevel.BALANCED : day.intensity();
        if (day.attractionCount() > intensity.maxAttractions()) {
            add(warnings, seen, ItineraryWarning.warn(CODE_INTENSITY, day.dayNo(),
                    "第 " + day.dayNo() + " 天安排了 " + day.attractionCount() + " 个景点，超过"
                            + intensity.maxAttractions() + " 个的强度上限"));
        }
        if (day.activeMinutes() > intensity.maxActiveMinutes()) {
            add(warnings, seen, ItineraryWarning.warn(CODE_INTENSITY, day.dayNo(),
                    "第 " + day.dayNo() + " 天活动时长 " + day.activeMinutes() + " 分钟，超过强度上限"));
        }
    }

    private void checkDayBoundary(TripDayPlan day, List<ItineraryWarning> warnings, Set<String> seen) {
        for (ItineraryItem item : day.items()) {
            int end = item.endMinutes();
            int start = item.startMinutes();
            if (end > settings.dayEndMinutes()) {
                add(warnings, seen, ItineraryWarning.error(CODE_DAY_BOUNDARY, day.dayNo(),
                        "「" + item.title() + "」结束时间晚于 " + ItineraryItem.formatMinutes(settings.dayEndMinutes())
                                + "，可能赶不上末班车"));
            }
            if (start >= 0 && start < 8 * 60) {
                add(warnings, seen, ItineraryWarning.warn(CODE_DAY_BOUNDARY, day.dayNo(),
                        "「" + item.title() + "」开始时间早于 08:00，休息不足"));
            }
        }
    }

    private void checkMeals(TripDayPlan day, List<ItineraryWarning> warnings, Set<String> seen) {
        long meals = day.items().stream().filter(item -> item.type() == ItineraryItemType.MEAL).count();
        if (meals < 2) {
            add(warnings, seen, ItineraryWarning.warn(CODE_MEAL_MISSING, day.dayNo(),
                    "第 " + day.dayNo() + " 天用餐安排不足两餐，建议补充"));
        }
    }

    private List<String> normalize(List<String> forbiddenItems) {
        List<String> result = new ArrayList<>();
        for (String item : forbiddenItems) {
            if (item == null || item.isBlank()) {
                continue;
            }
            String normalized = item.trim()
                    .replace("不要", "")
                    .replace("不想", "")
                    .replace("避免", "")
                    .replace("别去", "")
                    .replace("别", "")
                    .trim();
            if (!normalized.isBlank()) {
                result.add(normalized);
            }
        }
        return result;
    }

    private void add(List<ItineraryWarning> warnings, Set<String> seen, ItineraryWarning warning) {
        String key = warning.code() + "|" + warning.dayNo() + "|" + warning.message();
        if (seen.add(key)) {
            warnings.add(warning);
        }
    }
}
