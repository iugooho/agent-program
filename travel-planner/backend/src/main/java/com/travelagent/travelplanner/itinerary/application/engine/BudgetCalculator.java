package com.travelagent.travelplanner.itinerary.application.engine;

import com.travelagent.travelplanner.itinerary.domain.plan.BudgetBreakdown;
import com.travelagent.travelplanner.itinerary.domain.plan.HotelPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItem;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItemType;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryRequirement;
import com.travelagent.travelplanner.itinerary.domain.plan.TripDayPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;

/** 预算计算器：把行程明细折算为交通、住宿、门票、餐饮、其他五类费用。 */
@Service
public class BudgetCalculator {

    private final ItineraryEngineSettings settings;

    /**
     * 创建预算计算器。
     *
     * @param settings 规则参数
     */
    public BudgetCalculator(ItineraryEngineSettings settings) {
        this.settings = settings;
    }

    /**
     * 按行程与需求计算预算。
     *
     * @param itinerary 行程
     * @param requirement 需求，可为 null
     * @return 预算拆分
     */
    public BudgetBreakdown calculate(TripItinerary itinerary, ItineraryRequirement requirement) {
        int travelers = Math.max(itinerary.travelers(), 1);
        int days = Math.max(itinerary.totalDays(), 1);
        int rooms = (travelers + 1) / 2;
        BigDecimal perTraveler = BigDecimal.valueOf(travelers);
        BigDecimal transport = BigDecimal.ZERO;
        BigDecimal accommodation = BigDecimal.ZERO;
        BigDecimal tickets = BigDecimal.ZERO;
        BigDecimal meals = BigDecimal.ZERO;
        BigDecimal others = settings.dailyOtherCost().multiply(BigDecimal.valueOf(days)).multiply(perTraveler);
        for (TripDayPlan day : itinerary.days()) {
            for (ItineraryItem item : day.items()) {
                if (item.type() == ItineraryItemType.TRANSPORT) {
                    transport = transport.add(item.cost().multiply(perTraveler));
                } else if (item.type() == ItineraryItemType.ATTRACTION) {
                    tickets = tickets.add(item.cost().multiply(perTraveler));
                } else if (item.type() == ItineraryItemType.MEAL) {
                    meals = meals.add(item.cost().multiply(perTraveler));
                }
            }
            if (day.dayNo() < days) {
                HotelPlan hotel = day.hotel();
                if (hotel != null && !hotel.isEmpty()) {
                    accommodation = accommodation.add(hotel.costOrZero().multiply(BigDecimal.valueOf(rooms)));
                }
            }
        }
        transport = transport.add(settings.dailyLocalTransitCost()
                .multiply(BigDecimal.valueOf(days))
                .multiply(perTraveler));
        BigDecimal total = transport.add(accommodation).add(tickets).add(meals).add(others);
        BigDecimal perPerson = total.divide(perTraveler, 2, RoundingMode.HALF_UP);
        BigDecimal limit = requirement == null ? null : requirement.budget();
        boolean overBudget = limit != null && limit.signum() > 0 && total.compareTo(limit) > 0;
        List<String> suggestions = overBudget ? buildSuggestions(total, limit, rooms, days, tickets, travelers) : List.of();
        return new BudgetBreakdown(transport, accommodation, tickets, meals, others, total, perPerson,
                limit, overBudget, suggestions);
    }

    /**
     * 沿用已有预算上限重新计算。
     *
     * @param itinerary 行程
     * @return 预算拆分
     */
    public BudgetBreakdown recalculate(TripItinerary itinerary) {
        BigDecimal limit = itinerary.budget() == null ? null : itinerary.budget().budgetLimit();
        ItineraryRequirement requirement = new ItineraryRequirement(
                itinerary.title(), null, itinerary.destinations(), itinerary.startDate(),
                itinerary.totalDays(), itinerary.travelers(), limit, null, List.of(), List.of());
        return calculate(itinerary, requirement);
    }

    private List<String> buildSuggestions(
            BigDecimal total,
            BigDecimal limit,
            int rooms,
            int days,
            BigDecimal tickets,
            int travelers) {
        BigDecimal gap = total.subtract(limit);
        List<String> suggestions = new ArrayList<>();
        BigDecimal hotelSaving = BigDecimal.valueOf(100L * rooms * Math.max(days - 1, 1));
        suggestions.add("住宿降档 100 元/晚，可省 " + hotelSaving.setScale(2, RoundingMode.HALF_UP) + " 元");
        BigDecimal averageTicket = BigDecimal.ZERO;
        if (tickets.signum() > 0) {
            averageTicket = tickets.divide(BigDecimal.valueOf(Math.max(travelers, 1)), 2, RoundingMode.HALF_UP);
        }
        if (averageTicket.signum() > 0) {
            suggestions.add("减少 1 个付费景点，可省约 "
                    + averageTicket.multiply(BigDecimal.valueOf(travelers)).setScale(2, RoundingMode.HALF_UP) + " 元");
        }
        BigDecimal transitSaving = settings.dailyLocalTransitCost()
                .multiply(BigDecimal.valueOf(days))
                .multiply(BigDecimal.valueOf(travelers))
                .divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP);
        suggestions.add("市内改乘公共交通，可省约 " + transitSaving + " 元");
        if (days > 2) {
            BigDecimal dailyCost = total.divide(BigDecimal.valueOf(days), 2, RoundingMode.HALF_UP);
            suggestions.add("缩短 1 天行程，可省约 " + dailyCost + " 元");
        }
        suggestions.add("当前合计 " + total.setScale(2, RoundingMode.HALF_UP)
                + " 元，超出预算 " + gap.setScale(2, RoundingMode.HALF_UP) + " 元");
        return List.copyOf(suggestions);
    }
}
