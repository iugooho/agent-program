package com.travelagent.travelplanner.itinerary.application.engine;

import static org.assertj.core.api.Assertions.assertThat;

import com.travelagent.travelplanner.itinerary.domain.plan.AttractionCandidate;
import com.travelagent.travelplanner.itinerary.domain.plan.HotelPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.IntensityLevel;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItem;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItemType;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryRequirement;
import com.travelagent.travelplanner.itinerary.domain.plan.TripDayPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 排期引擎规则测试。 */
class ItinerarySchedulerTest {

    private final ItineraryScheduler scheduler = new ItineraryScheduler(ItineraryEngineSettings.defaults());

    @Test
    @DisplayName("按天生成行程并补齐午餐晚餐")
    void schedulesDaysWithMeals() {
        TripItinerary itinerary = scheduler.schedule(requirement(3, 2, IntensityLevel.BALANCED, List.of()),
                hangzhouAttractions(), hotels(), LocalDate.of(2026, 4, 1));

        assertThat(itinerary.days()).hasSize(3);
        assertThat(itinerary.days()).allSatisfy(day -> {
            assertThat(day.items()).isNotEmpty();
            assertThat(day.items().stream().filter(item -> item.type() == ItineraryItemType.MEAL).count())
                    .isGreaterThanOrEqualTo(2L);
            assertThat(day.hotel()).isNotNull();
            assertThat(day.dayTips()).isNotBlank();
        });
    }

    @Test
    @DisplayName("同一天内的明细时间不重叠且按时间升序")
    void keepsItemsOrdered() {
        TripItinerary itinerary = scheduler.schedule(requirement(2, 2, IntensityLevel.BALANCED, List.of()),
                hangzhouAttractions(), hotels(), LocalDate.of(2026, 4, 1));

        for (TripDayPlan day : itinerary.days()) {
            List<ItineraryItem> items = day.items();
            for (int index = 1; index < items.size(); index++) {
                ItineraryItem previous = items.get(index - 1);
                ItineraryItem current = items.get(index);
                assertThat(current.startMinutes()).isGreaterThanOrEqualTo(previous.startMinutes());
                assertThat(previous.overlaps(current)).isFalse();
            }
        }
    }

    @Test
    @DisplayName("休闲强度下景点数量不超过上限")
    void respectsRelaxedIntensity() {
        TripItinerary itinerary = scheduler.schedule(
                requirement(1, 2, IntensityLevel.RELAXED, List.of()),
                hangzhouAttractions(), hotels(), LocalDate.of(2026, 4, 1));

        int attractions = itinerary.days().get(0).attractionCount();
        assertThat(attractions).isLessThanOrEqualTo(IntensityLevel.RELAXED.maxAttractions());
    }

    @Test
    @DisplayName("用户禁忌项不会被排入行程")
    void filtersForbiddenItems() {
        TripItinerary itinerary = scheduler.schedule(
                requirement(1, 2, IntensityLevel.BALANCED, List.of("购物")),
                hangzhouAttractions(), hotels(), LocalDate.of(2026, 4, 1));

        assertThat(itinerary.days().get(0).items())
                .extracting(ItineraryItem::title)
                .doesNotContain("湖滨购物中心");
    }

    @Test
    @DisplayName("缺少酒店候选时使用兜底酒店")
    void fallsBackToDefaultHotel() {
        TripItinerary itinerary = scheduler.schedule(
                requirement(1, 2, IntensityLevel.BALANCED, List.of()),
                List.of(), List.of(), LocalDate.of(2026, 4, 1));

        assertThat(itinerary.days().get(0).hotel()).isNotNull();
        assertThat(itinerary.days().get(0).hotel().nightlyCost()).isPositive();
    }

    @Test
    @DisplayName("跨城日会安排一段城际交通")
    void addsIntercityTransport() {
        ItineraryRequirement requirement = new ItineraryRequirement("杭州苏州三日游", "北京",
                List.of("杭州", "苏州"), "2026-04-01", 3, 2, BigDecimal.valueOf(6000),
                IntensityLevel.BALANCED, List.of(), List.of());
        TripItinerary itinerary = scheduler.schedule(requirement, hangzhouAttractions(), hotels(),
                LocalDate.of(2026, 4, 1));

        assertThat(itinerary.days()).anySatisfy(day -> assertThat(day.transport()).isNotNull());
    }

    @Test
    @DisplayName("单日重排保留固定项并保持时间轴连续")
    void rescheduleKeepsFixedItems() {
        ItineraryItem fixed = new ItineraryItem(0L, 1, 1, ItineraryItemType.ATTRACTION, "西湖", "09:00", "11:00",
                "杭州", BigDecimal.valueOf(60), true, null);
        TripDayPlan day = TripDayPlan.empty(1, "2026-04-01", "杭州").withItems(List.of(fixed));

        TripDayPlan rescheduled = scheduler.rescheduleDay(day);

        assertThat(rescheduled.items()).extracting(ItineraryItem::title).contains("西湖");
        assertThat(rescheduled.items().get(0).fixed()).isTrue();
        assertThat(rescheduled.items().stream().filter(item -> item.type() == ItineraryItemType.MEAL).count())
                .isGreaterThanOrEqualTo(2L);
    }

    private ItineraryRequirement requirement(int days, int travelers, IntensityLevel intensity,
            List<String> forbiddenItems) {
        return new ItineraryRequirement("杭州行程", "北京", List.of("杭州"), "2026-04-01", days, travelers,
                BigDecimal.valueOf(5000), intensity, forbiddenItems, List.of("想看自然风光"));
    }

    private List<AttractionCandidate> hangzhouAttractions() {
        return List.of(
                new AttractionCandidate("杭州", "西湖", "自然风光", "西湖区", BigDecimal.valueOf(60),
                        "08:00", "18:00", 120, false),
                new AttractionCandidate("杭州", "灵隐寺", "人文古迹", "西湖区", BigDecimal.valueOf(75),
                        "07:00", "17:30", 90, false),
                new AttractionCandidate("杭州", "西溪湿地", "自然风光", "余杭区", BigDecimal.valueOf(80),
                        "08:30", "17:30", 150, false),
                new AttractionCandidate("杭州", "湖滨购物中心", "购物", "上城区", BigDecimal.valueOf(0),
                        "10:00", "22:00", 90, true));
    }

    private List<HotelPlan> hotels() {
        return List.of(
                new HotelPlan("西湖边精品酒店", "西湖区北山街", BigDecimal.valueOf(520), "2026-04-01",
                        "2026-04-04", null),
                new HotelPlan("城西商务酒店", "余杭区文一西路", BigDecimal.valueOf(360), "2026-04-01",
                        "2026-04-04", null));
    }
}
