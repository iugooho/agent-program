package com.travelagent.travelplanner.itinerary.application.engine;

import static org.assertj.core.api.Assertions.assertThat;

import com.travelagent.travelplanner.itinerary.domain.plan.BudgetBreakdown;
import com.travelagent.travelplanner.itinerary.domain.plan.IntensityLevel;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItem;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItemType;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryRequirement;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryWarning;
import com.travelagent.travelplanner.itinerary.domain.plan.TripDayPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 冲突校验七条规则测试。 */
class ConflictValidatorTest {

    private final ConflictValidator validator = new ConflictValidator(ItineraryEngineSettings.defaults());

    @Test
    @DisplayName("跨城往返天数不足会给出提示")
    void detectsRoundTripTight() {
        TripItinerary itinerary = itinerary(List.of("杭州", "苏州", "杭州"), 2, day(1, List.of(attraction("西湖"))));

        assertThat(codes(itinerary, requirement(List.of()))).contains("ROUND_TRIP_TIGHT");
    }

    @Test
    @DisplayName("同一天多段交通会给出换乘提示")
    void detectsRepeatedTransfer() {
        TripItinerary itinerary = itinerary(List.of("杭州"), 1, day(1, List.of(
                transport("高铁到杭州"), transport("打车去西湖"))));

        assertThat(codes(itinerary, requirement(List.of()))).contains("REPEATED_TRANSFER");
    }

    @Test
    @DisplayName("时间重叠判为错误级告警")
    void detectsTimeOverlap() {
        TripItinerary itinerary = itinerary(List.of("杭州"), 1, day(1, List.of(
                item(1, ItineraryItemType.ATTRACTION, "西湖", "09:00", "12:00"),
                item(1, ItineraryItemType.ATTRACTION, "灵隐寺", "11:00", "13:00"))));

        List<ItineraryWarning> warnings = validate(itinerary, requirement(List.of()));
        assertThat(warnings).anySatisfy(warning -> {
            assertThat(warning.code()).isEqualTo("TIME_OVERLAP");
            assertThat(warning.level().name()).isEqualTo("ERROR");
        });
    }

    @Test
    @DisplayName("需要预约的景点会给出提示")
    void detectsReservation() {
        TripItinerary itinerary = itinerary(List.of("杭州"), 1, day(1, List.of(
                item(1, ItineraryItemType.ATTRACTION, "故宫", "09:00", "11:00", "需提前预约实名"))));

        assertThat(codes(itinerary, requirement(List.of()))).contains("RESERVATION_REQUIRED");
    }

    @Test
    @DisplayName("命中用户禁忌会给出提示")
    void detectsForbiddenItem() {
        TripItinerary itinerary = itinerary(List.of("杭州"), 1, day(1, List.of(
                item(1, ItineraryItemType.SHOPPING, "湖滨购物中心", "15:00", "16:00"))));

        assertThat(codes(itinerary, requirement(List.of("不要购物")))).contains("FORBIDDEN_ITEM_MATCHED");
    }

    @Test
    @DisplayName("景点数超强度上限会给出提示")
    void detectsIntensityExceeded() {
        TripItinerary itinerary = itinerary(List.of("杭州"), 1, day(1, List.of(
                attraction("西湖"), attraction("灵隐寺"), attraction("西溪湿地")))
                .withIntensity(IntensityLevel.RELAXED));

        assertThat(codes(itinerary, requirement(List.of()))).contains("INTENSITY_EXCEEDED");
    }

    @Test
    @DisplayName("结束时间晚于末班车边界会给出错误级告警")
    void detectsDayBoundary() {
        TripItinerary itinerary = itinerary(List.of("杭州"), 1, day(1, List.of(
                item(1, ItineraryItemType.ATTRACTION, "夜游西湖", "20:00", "22:30"))));

        List<ItineraryWarning> warnings = validate(itinerary, requirement(List.of()));
        assertThat(warnings).anySatisfy(warning -> {
            assertThat(warning.code()).isEqualTo("DAY_BOUNDARY");
            assertThat(warning.level().name()).isEqualTo("ERROR");
        });
    }

    @Test
    @DisplayName("用餐不足与超预算各自给出提示")
    void detectsMealMissingAndBudgetExceeded() {
        TripItinerary base = itinerary(List.of("杭州"), 1, day(1, List.of(attraction("西湖"))));
        TripItinerary overBudget = base.withBudget(new BudgetBreakdown(
                BigDecimal.valueOf(100), BigDecimal.valueOf(200), BigDecimal.valueOf(50),
                BigDecimal.valueOf(80), BigDecimal.valueOf(50), BigDecimal.valueOf(480),
                BigDecimal.valueOf(480), BigDecimal.valueOf(300), true, List.of("减少一个付费景点")));

        List<String> codes = codes(overBudget, requirement(List.of()));
        assertThat(codes).contains("MEAL_MISSING", "BUDGET_EXCEEDED");
    }

    private List<ItineraryWarning> validate(TripItinerary itinerary, ItineraryRequirement requirement) {
        return validator.validate(itinerary, requirement);
    }

    private List<String> codes(TripItinerary itinerary, ItineraryRequirement requirement) {
        return validate(itinerary, requirement).stream().map(ItineraryWarning::code).toList();
    }

    private ItineraryRequirement requirement(List<String> forbiddenItems) {
        return new ItineraryRequirement("杭州行程", "北京", List.of("杭州"), "2026-04-01", 1, 2,
                BigDecimal.valueOf(5000), IntensityLevel.BALANCED, forbiddenItems, List.of());
    }

    private TripItinerary itinerary(List<String> destinations, int totalDays, TripDayPlan... days) {
        return new TripItinerary("杭州行程", "测试行程", "2026-04-01", totalDays, 2, destinations,
                List.of(days), null, List.of(), List.of());
    }

    private TripDayPlan day(int dayNo, List<ItineraryItem> items) {
        return TripDayPlan.empty(dayNo, "2026-04-01", "杭州").withItems(items);
    }

    private ItineraryItem attraction(String title) {
        return item(1, ItineraryItemType.ATTRACTION, title, "09:00", "11:00");
    }

    private ItineraryItem transport(String title) {
        return item(1, ItineraryItemType.TRANSPORT, title, "08:00", "09:00");
    }

    private ItineraryItem item(int dayNo, ItineraryItemType type, String title, String start, String end) {
        return item(dayNo, type, title, start, end, null);
    }

    private ItineraryItem item(int dayNo, ItineraryItemType type, String title, String start, String end,
            String notes) {
        return new ItineraryItem(0L, dayNo, 1, type, title, start, end, "杭州", BigDecimal.valueOf(60), false, notes);
    }
}
