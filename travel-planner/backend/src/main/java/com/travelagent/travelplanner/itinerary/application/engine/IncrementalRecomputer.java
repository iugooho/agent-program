package com.travelagent.travelplanner.itinerary.application.engine;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.itinerary.domain.plan.AttractionCandidate;
import com.travelagent.travelplanner.itinerary.domain.plan.HotelPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItem;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItemType;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryPatch;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryRequirement;
import com.travelagent.travelplanner.itinerary.domain.plan.TripDayPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * 六类编辑的增量重算器。
 *
 * <p>每类操作只重排受影响日期：新增/删除景点、顺序调整只重算目标日期；替换酒店只换住宿快照；
 * 调整天数只处理新增或删除的日期；调整预算只做降档与删减，不重排时间轴。</p>
 */
@Service
public class IncrementalRecomputer {

    private final ItineraryScheduler scheduler;
    private final BudgetCalculator budgetCalculator;

    /**
     * 创建增量重算器。
     *
     * @param scheduler 排期引擎
     * @param budgetCalculator 预算计算器
     */
    public IncrementalRecomputer(ItineraryScheduler scheduler, BudgetCalculator budgetCalculator) {
        this.scheduler = scheduler;
        this.budgetCalculator = budgetCalculator;
    }

    /**
     * 执行编辑操作。
     *
     * @param itinerary 原行程
     * @param requirement 需求，可为 null
     * @param patches 操作列表
     * @param candidates 景点候选，可为空
     * @param hotels 住宿候选，可为空
     * @return 重算结果，包含受影响天序号
     */
    public RecomputeResult apply(
            TripItinerary itinerary,
            ItineraryRequirement requirement,
            List<ItineraryPatch> patches,
            List<AttractionCandidate> candidates,
            List<HotelPlan> hotels) {
        TripItinerary current = itinerary;
        Set<Integer> affected = new LinkedHashSet<>();
        ItineraryRequirement[] effective = {requirement};
        List<AttractionCandidate> attractionPool = candidates == null ? List.of() : candidates;
        List<HotelPlan> hotelPool = hotels == null ? List.of() : hotels;
        for (ItineraryPatch patch : patches) {
            if (patch.operation() == null) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "行程编辑操作不能为空");
            }
            switch (patch.operation()) {
                case ADD_ATTRACTION -> current = addAttraction(current, patch, attractionPool, affected);
                case REMOVE_ATTRACTION -> current = removeAttraction(current, patch, affected);
                case REPLACE_HOTEL -> current = replaceHotel(current, patch, hotelPool, affected);
                case CHANGE_DAYS -> current = changeDays(current, patch, affected);
                case CHANGE_BUDGET -> {
                    BudgetChange changed = changeBudget(current, patch, effective[0], hotelPool, affected);
                    current = changed.itinerary();
                    if (changed.requirement() != null) {
                        effective[0] = changed.requirement();
                    }
                }
                case REORDER_ITEMS -> current = reorderItems(current, patch, affected);
                default -> throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "不支持的行程编辑操作: " + patch.operation());
            }
        }
        TripItinerary budgeted = current.withBudget(budgetCalculator.calculate(current, effective[0]));
        return new RecomputeResult(budgeted, Set.copyOf(affected));
    }

    private TripItinerary addAttraction(
            TripItinerary itinerary,
            ItineraryPatch patch,
            List<AttractionCandidate> candidates,
            Set<Integer> affected) {
        int dayNo = resolveDayNo(itinerary, patch.dayNo());
        TripDayPlan day = itinerary.findDay(dayNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.PARAM_INVALID, "目标日期不存在"));
        String title = patch.target() == null || patch.target().isBlank() ? "待定景点" : patch.target().trim();
        AttractionCandidate candidate = candidates.stream()
                .filter(item -> item.name() != null && item.name().equals(title))
                .findFirst()
                .orElse(null);
        ItineraryItem item = new ItineraryItem(0L, dayNo, day.items().size() + 1, ItineraryItemType.ATTRACTION,
                title,
                ItineraryItem.formatMinutes(9 * 60),
                ItineraryItem.formatMinutes(9 * 60 + 90),
                candidate == null ? null : candidate.address(),
                candidate == null ? BigDecimal.ZERO.setScale(2) : candidate.costOrZero(),
                false,
                candidate == null ? null : candidate.category());
        List<ItineraryItem> items = new ArrayList<>(day.items());
        items.add(item);
        items.sort(Comparator.comparingInt(ItineraryItem::startMinutes));
        TripDayPlan updated = scheduler.rescheduleDay(day.withItems(items));
        affected.add(dayNo);
        return replaceDay(itinerary, updated);
    }

    private TripItinerary removeAttraction(
            TripItinerary itinerary,
            ItineraryPatch patch,
            Set<Integer> affected) {
        int dayNo = resolveDayNo(itinerary, patch.dayNo());
        TripDayPlan day = itinerary.findDay(dayNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.PARAM_INVALID, "目标日期不存在"));
        List<ItineraryItem> remaining = day.items().stream()
                .filter(item -> !matches(item, patch))
                .toList();
        if (remaining.size() == day.items().size()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "未找到要删除的行程项");
        }
        TripDayPlan updated = scheduler.rescheduleDay(day.withItems(remaining));
        affected.add(dayNo);
        return replaceDay(itinerary, updated);
    }

    private TripItinerary replaceHotel(
            TripItinerary itinerary,
            ItineraryPatch patch,
            List<HotelPlan> hotels,
            Set<Integer> affected) {
        int dayNo = resolveDayNo(itinerary, patch.dayNo());
        TripDayPlan day = itinerary.findDay(dayNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.PARAM_INVALID, "目标日期不存在"));
        String target = patch.target();
        HotelPlan chosen = hotels.stream()
                .filter(hotel -> hotel.name() != null && hotel.name().equals(target))
                .findFirst()
                .orElseGet(() -> new HotelPlan(
                        target == null || target.isBlank() ? "自定义酒店" : target,
                        day.hotel() == null ? null : day.hotel().address(),
                        day.hotel() == null ? new BigDecimal("380.00") : day.hotel().costOrZero(),
                        day.date(), null, "用户替换"));
        affected.add(dayNo);
        return replaceDay(itinerary, day.withHotel(chosen).withTips(day.dayTips()));
    }

    private TripItinerary changeDays(TripItinerary itinerary, ItineraryPatch patch, Set<Integer> affected) {
        Integer requested = patch.intPayload("days");
        if (requested == null) {
            requested = patch.targetPosition();
        }
        if (requested == null || requested < 1 || requested > 30) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "天数需在 1 到 30 之间");
        }
        int target = requested;
        List<TripDayPlan> days = new ArrayList<>(itinerary.days());
        if (target < days.size()) {
            List<TripDayPlan> kept = new ArrayList<>(days.subList(0, target));
            for (int dayNo = target + 1; dayNo <= days.size(); dayNo++) {
                affected.add(dayNo);
            }
            days = kept;
        } else if (target > days.size()) {
            String city = days.isEmpty() ? "目的地" : days.get(days.size() - 1).city();
            for (int dayNo = days.size() + 1; dayNo <= target; dayNo++) {
                LocalDate date = parseDate(itinerary.startDate());
                String dayDate = date == null ? null : date.plusDays(dayNo - 1L).toString();
                TripDayPlan appended = scheduler.rescheduleDay(TripDayPlan.empty(dayNo, dayDate, city));
                days.add(appended);
                affected.add(dayNo);
            }
        }
        return itinerary.withDays(days);
    }

    private BudgetChange changeBudget(
            TripItinerary itinerary,
            ItineraryPatch patch,
            ItineraryRequirement requirement,
            List<HotelPlan> hotels,
            Set<Integer> affected) {
        BigDecimal amount = patch.decimalPayload("amount");
        if (amount == null) {
            amount = patch.decimalPayload("budget");
        }
        if (amount == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "预算金额不能为空");
        }
        ItineraryRequirement narrowed = requirement == null
                ? null
                : new ItineraryRequirement(requirement.title(), requirement.departureCity(),
                        requirement.destinations(), requirement.startDate(), requirement.days(),
                        requirement.travelers(), amount, requirement.intensity(),
                        requirement.forbiddenItems(), requirement.preferences());
        TripItinerary current = itinerary;
        int guard = 0;
        while (guard < 20) {
            guard++;
            BigDecimal total = budgetCalculator.calculate(current, narrowed).total();
            if (total.compareTo(amount) <= 0) {
                break;
            }
            Optional<TripItinerary> downgraded = downgradeHotel(current, hotels, affected);
            if (downgraded.isEmpty()) {
                Optional<TripItinerary> trimmed = dropPriciestAttraction(current, affected);
                if (trimmed.isEmpty()) {
                    break;
                }
                current = trimmed.get();
            } else {
                current = downgraded.get();
            }
        }
        return new BudgetChange(current, narrowed);
    }

    /**
     * 预算调整结果，携带新的需求上限。
     *
     * @param itinerary 调整后的行程
     * @param requirement 采用新预算上限的需求
     */
    private record BudgetChange(TripItinerary itinerary, ItineraryRequirement requirement) {
    }

    private Optional<TripItinerary> downgradeHotel(
            TripItinerary itinerary,
            List<HotelPlan> hotels,
            Set<Integer> affected) {
        List<TripDayPlan> days = new ArrayList<>(itinerary.days());
        for (int index = 0; index < days.size(); index++) {
            TripDayPlan day = days.get(index);
            HotelPlan hotel = day.hotel();
            if (hotel == null || hotel.isEmpty() || hotel.costOrZero().compareTo(new BigDecimal("260.00")) <= 0) {
                continue;
            }
            Optional<HotelPlan> cheaper = hotels.stream()
                    .filter(candidate -> candidate.address() == null || candidate.address().contains(day.city())
                            || (candidate.name() != null && candidate.name().contains(day.city())))
                    .filter(candidate -> candidate.costOrZero().compareTo(hotel.costOrZero()) < 0)
                    .min(Comparator.comparing(HotelPlan::costOrZero));
            HotelPlan replacement = cheaper.orElseGet(() -> new HotelPlan(
                    day.city() + "经济型酒店", day.city() + "交通枢纽",
                    hotel.costOrZero().subtract(new BigDecimal("100.00")), day.date(), null, "预算降档"));
            days.set(index, day.withHotel(replacement));
            affected.add(day.dayNo());
            return Optional.of(itinerary.withDays(days));
        }
        return Optional.empty();
    }

    private Optional<TripItinerary> dropPriciestAttraction(TripItinerary itinerary, Set<Integer> affected) {
        TripDayPlan targetDay = null;
        ItineraryItem targetItem = null;
        for (TripDayPlan day : itinerary.days()) {
            for (ItineraryItem item : day.items()) {
                if (item.type() != ItineraryItemType.ATTRACTION || item.fixed()) {
                    continue;
                }
                if (targetItem == null || item.cost().compareTo(targetItem.cost()) > 0) {
                    targetItem = item;
                    targetDay = day;
                }
            }
        }
        if (targetItem == null || targetDay == null || targetItem.cost().signum() <= 0) {
            return Optional.empty();
        }
        ItineraryItem removing = targetItem;
        List<ItineraryItem> remaining = targetDay.items().stream()
                .filter(item -> item != removing)
                .toList();
        TripDayPlan updated = scheduler.rescheduleDay(targetDay.withItems(remaining));
        affected.add(targetDay.dayNo());
        return Optional.of(replaceDay(itinerary, updated));
    }

    private TripItinerary reorderItems(
            TripItinerary itinerary,
            ItineraryPatch patch,
            Set<Integer> affected) {
        int dayNo = resolveDayNo(itinerary, patch.dayNo());
        TripDayPlan day = itinerary.findDay(dayNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.PARAM_INVALID, "目标日期不存在"));
        List<ItineraryItem> items = new ArrayList<>(day.items());
        int from = -1;
        for (int index = 0; index < items.size(); index++) {
            ItineraryItem item = items.get(index);
            if (item.fixed()) {
                continue;
            }
            boolean matched = patch.itemId() != null && patch.itemId() > 0
                    ? item.id() == patch.itemId() || item.seq() == patch.itemId().intValue()
                    : patch.target() != null && patch.target().equals(item.title());
            if (matched) {
                from = index;
                break;
            }
        }
        if (from < 0) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "未找到要移动的行程项");
        }
        int to = patch.targetPosition() == null ? 1 : patch.targetPosition();
        if (to < 1 || to > items.size()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "目标位置超出当天范围");
        }
        ItineraryItem moving = items.remove(from);
        items.add(Math.min(to - 1, items.size()), moving);
        TripDayPlan updated = scheduler.rescheduleDay(day.withItems(items));
        affected.add(dayNo);
        return replaceDay(itinerary, updated);
    }

    private boolean matches(ItineraryItem item, ItineraryPatch patch) {
        if (patch.itemId() != null && patch.itemId() > 0) {
            return item.id() == patch.itemId() || item.seq() == patch.itemId().intValue();
        }
        return patch.target() != null && patch.target().equals(item.title());
    }

    private int resolveDayNo(TripItinerary itinerary, Integer requested) {
        if (requested == null || requested < 1) {
            return Math.max(itinerary.days().size(), 1);
        }
        return Math.min(requested, Math.max(itinerary.days().size(), 1));
    }

    private TripItinerary replaceDay(TripItinerary itinerary, TripDayPlan updated) {
        List<TripDayPlan> days = itinerary.days().stream()
                .map(day -> day.dayNo() == updated.dayNo() ? updated : day)
                .toList();
        return itinerary.withDays(days);
    }

    private LocalDate parseDate(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(text.trim());
        } catch (RuntimeException exception) {
            return null;
        }
    }

    /**
     * 增量重算结果。
     *
     * @param itinerary 重算后的行程
     * @param affectedDays 受影响的天序号
     */
    public record RecomputeResult(TripItinerary itinerary, Set<Integer> affectedDays) {
    }
}
