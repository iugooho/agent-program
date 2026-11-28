package com.travelagent.travelplanner.itinerary.application.engine;

import static org.assertj.core.api.Assertions.assertThat;

import com.travelagent.travelplanner.itinerary.domain.plan.BudgetBreakdown;
import com.travelagent.travelplanner.itinerary.domain.plan.HotelPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.IntensityLevel;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItem;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItemType;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryRequirement;
import com.travelagent.travelplanner.itinerary.domain.plan.TripDayPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 预算计算规则测试。 */
class BudgetCalculatorTest {

    private final BudgetCalculator calculator = new BudgetCalculator(ItineraryEngineSettings.defaults());

    @Test
    @DisplayName("五类预算累加等于总额")
    void sumsFiveCategories() {
        BudgetBreakdown budget = calculator.calculate(itinerary(), requirement(BigDecimal.valueOf(9000)));

        assertThat(budget.total()).isEqualByComparingTo(budget.sumCategories());
        assertThat(budget.transport()).isPositive();
        assertThat(budget.accommodation()).isPositive();
        assertThat(budget.tickets()).isPositive();
        assertThat(budget.meals()).isPositive();
        assertThat(budget.others()).isPositive();
    }

    @Test
    @DisplayName("人均费用等于总额除以人数")
    void dividesPerPerson() {
        BudgetBreakdown budget = calculator.calculate(itinerary(), requirement(BigDecimal.valueOf(9000)));

        assertThat(budget.perPerson()).isEqualByComparingTo(
                budget.total().divide(BigDecimal.valueOf(2), 2, RoundingMode.HALF_UP));
    }

    @Test
    @DisplayName("超预算时标记并给出可替换组合建议")
    void suggestsWhenOverBudget() {
        BudgetBreakdown budget = calculator.calculate(itinerary(), requirement(BigDecimal.valueOf(100)));

        assertThat(budget.overBudget()).isTrue();
        assertThat(budget.suggestions()).isNotEmpty();
        assertThat(budget.suggestions()).anySatisfy(text -> assertThat(text).contains("住宿"));
    }

    @Test
    @DisplayName("未超预算时不产生建议")
    void silentWhenWithinBudget() {
        BudgetBreakdown budget = calculator.calculate(itinerary(), requirement(BigDecimal.valueOf(99999)));

        assertThat(budget.overBudget()).isFalse();
        assertThat(budget.suggestions()).isEmpty();
    }

    @Test
    @DisplayName("重算保留原预算上限")
    void recalculateKeepsLimit() {
        TripItinerary withBudget = itinerary().withBudget(
                calculator.calculate(itinerary(), requirement(BigDecimal.valueOf(5000))));

        BudgetBreakdown recalculated = calculator.recalculate(withBudget);

        assertThat(recalculated.budgetLimit()).isEqualByComparingTo(BigDecimal.valueOf(5000));
        assertThat(recalculated.total()).isEqualByComparingTo(withBudget.budget().total());
    }

    private ItineraryRequirement requirement(BigDecimal budget) {
        return new ItineraryRequirement("杭州行程", "北京", List.of("杭州"), "2026-04-01", 2, 2, budget,
                IntensityLevel.BALANCED, List.of(), List.of());
    }

    private TripItinerary itinerary() {
        ItineraryItem attraction = new ItineraryItem(0L, 1, 1, ItineraryItemType.ATTRACTION, "西湖", "09:00",
                "11:00", "杭州", BigDecimal.valueOf(60), false, null);
        ItineraryItem meal = new ItineraryItem(0L, 1, 2, ItineraryItemType.MEAL, "午餐", "12:00", "13:00",
                "杭州", BigDecimal.valueOf(80), false, null);
        ItineraryItem transport = new ItineraryItem(0L, 1, 0, ItineraryItemType.TRANSPORT, "北京到杭州高铁",
                "08:00", "12:30", "杭州东站", BigDecimal.valueOf(538), false, null);
        HotelPlan hotel = new HotelPlan("西湖边精品酒店", "西湖区", BigDecimal.valueOf(520), "2026-04-01",
                "2026-04-03", null);
        TripDayPlan day = TripDayPlan.empty(1, "2026-04-01", "杭州")
                .withHotel(hotel)
                .withItems(List.of(transport, attraction, meal));
        TripDayPlan lastDay = TripDayPlan.empty(2, "2026-04-02", "杭州")
                .withHotel(hotel)
                .withItems(List.of(attraction, meal));
        return new TripItinerary("杭州两日行程", "测试行程", "2026-04-01", 2, 2, List.of("杭州"),
                List.of(day, lastDay), null, List.of(), List.of());
    }
}
