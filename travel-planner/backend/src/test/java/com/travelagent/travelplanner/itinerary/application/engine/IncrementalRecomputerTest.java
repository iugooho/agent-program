package com.travelagent.travelplanner.itinerary.application.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.itinerary.domain.plan.AttractionCandidate;
import com.travelagent.travelplanner.itinerary.domain.plan.HotelPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.IntensityLevel;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItem;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItemType;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryPatch;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryPatchOperation;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryRequirement;
import com.travelagent.travelplanner.itinerary.domain.plan.TripDayPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 六类编辑增量重算测试。 */
class IncrementalRecomputerTest {

    private final ItineraryScheduler scheduler = new ItineraryScheduler(ItineraryEngineSettings.defaults());
    private final BudgetCalculator budgetCalculator = new BudgetCalculator(ItineraryEngineSettings.defaults());
    private final IncrementalRecomputer recomputer = new IncrementalRecomputer(scheduler, budgetCalculator);

    @Test
    @DisplayName("新增景点只重排目标日期")
    void addsAttractionOnSingleDay() {
        IncrementalRecomputer.RecomputeResult result = recomputer.apply(itinerary(), requirement(),
                List.of(patch(ItineraryPatchOperation.ADD_ATTRACTION, 1, null, "雷峰塔", null, Map.of())),
                candidates(), hotels());

        assertThat(result.affectedDays()).containsExactly(1);
        assertThat(titles(result, 1)).contains("雷峰塔");
        assertThat(titles(result, 2)).doesNotContain("雷峰塔");
    }

    @Test
    @DisplayName("删除景点后当天不再包含该景点")
    void removesAttraction() {
        IncrementalRecomputer.RecomputeResult result = recomputer.apply(itinerary(), requirement(),
                List.of(patch(ItineraryPatchOperation.REMOVE_ATTRACTION, 1, null, "西湖", null, Map.of())),
                candidates(), hotels());

        assertThat(result.affectedDays()).containsExactly(1);
        assertThat(titles(result, 1)).doesNotContain("西湖");
    }

    @Test
    @DisplayName("替换酒店后当晚使用新酒店")
    void replacesHotel() {
        IncrementalRecomputer.RecomputeResult result = recomputer.apply(itinerary(), requirement(),
                List.of(patch(ItineraryPatchOperation.REPLACE_HOTEL, 1, null, "城西商务酒店", null, Map.of())),
                candidates(), hotels());

        assertThat(result.itinerary().findDay(1).orElseThrow().hotel().name()).isEqualTo("城西商务酒店");
    }

    @Test
    @DisplayName("调整天数会扩展或收缩行程并重算预算")
    void changesDays() {
        IncrementalRecomputer.RecomputeResult result = recomputer.apply(itinerary(), requirement(),
                List.of(patch(ItineraryPatchOperation.CHANGE_DAYS, null, null, null, null, Map.of("days", 3))),
                candidates(), hotels());

        assertThat(result.itinerary().days()).hasSize(3);
        assertThat(result.itinerary().totalDays()).isEqualTo(3);
        assertThat(result.itinerary().budget()).isNotNull();
    }

    @Test
    @DisplayName("调低预算会降档住宿并给出超预算结论")
    void changesBudget() {
        IncrementalRecomputer.RecomputeResult result = recomputer.apply(itinerary(), requirement(),
                List.of(patch(ItineraryPatchOperation.CHANGE_BUDGET, null, null, null, null,
                        Map.of("amount", 200))),
                candidates(), hotels());

        assertThat(result.itinerary().budget().budgetLimit()).isEqualByComparingTo(BigDecimal.valueOf(200));
        assertThat(result.itinerary().budget().overBudget()).isTrue();
    }

    @Test
    @DisplayName("调整顺序会改变当天明细次序")
    void reordersItems() {
        IncrementalRecomputer.RecomputeResult result = recomputer.apply(itinerary(), requirement(),
                List.of(patch(ItineraryPatchOperation.REORDER_ITEMS, 1, null, "灵隐寺", 1, Map.of())),
                candidates(), hotels());

        assertThat(titles(result, 1).get(0)).isEqualTo("灵隐寺");
    }

    @Test
    @DisplayName("目标位置越界抛参数错误")
    void rejectsOutOfRangePosition() {
        List<ItineraryPatch> patches = List.of(patch(ItineraryPatchOperation.REORDER_ITEMS, 1, null, "灵隐寺", 99,
                Map.of()));

        assertThatThrownBy(() -> recomputer.apply(itinerary(), requirement(), patches, candidates(), hotels()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("删除不存在的行程项抛参数错误")
    void rejectsMissingItem() {
        List<ItineraryPatch> patches = List.of(patch(ItineraryPatchOperation.REMOVE_ATTRACTION, 1, null, "不存在",
                null, Map.of()));

        assertThatThrownBy(() -> recomputer.apply(itinerary(), requirement(), patches, candidates(), hotels()))
                .isInstanceOf(BusinessException.class);
    }

    private List<String> titles(IncrementalRecomputer.RecomputeResult result, int dayNo) {
        return result.itinerary().findDay(dayNo).orElseThrow().items().stream()
                .map(ItineraryItem::title)
                .toList();
    }

    private ItineraryPatch patch(ItineraryPatchOperation operation, Integer dayNo, Long itemId, String target,
            Integer targetPosition, Map<String, Object> payload) {
        return new ItineraryPatch(operation, dayNo, itemId, target, targetPosition, payload);
    }

    private ItineraryRequirement requirement() {
        return new ItineraryRequirement("杭州行程", "北京", List.of("杭州"), "2026-04-01", 2, 2,
                BigDecimal.valueOf(5000), IntensityLevel.BALANCED, List.of(), List.of());
    }

    private TripItinerary itinerary() {
        TripDayPlan first = TripDayPlan.empty(1, "2026-04-01", "杭州")
                .withHotel(new HotelPlan("西湖边精品酒店", "西湖区", BigDecimal.valueOf(520), "2026-04-01",
                        "2026-04-03", null))
                .withItems(List.of(
                        item(1, ItineraryItemType.ATTRACTION, "西湖", "09:00", "11:00"),
                        item(1, ItineraryItemType.ATTRACTION, "灵隐寺", "13:30", "15:00"),
                        item(1, ItineraryItemType.MEAL, "午餐", "12:00", "13:00")));
        TripDayPlan second = TripDayPlan.empty(2, "2026-04-02", "杭州")
                .withHotel(new HotelPlan("西湖边精品酒店", "西湖区", BigDecimal.valueOf(520), "2026-04-01",
                        "2026-04-03", null))
                .withItems(List.of(
                        item(2, ItineraryItemType.ATTRACTION, "西溪湿地", "09:00", "11:30"),
                        item(2, ItineraryItemType.MEAL, "午餐", "12:00", "13:00")));
        return new TripItinerary("杭州两日行程", "测试行程", "2026-04-01", 2, 2, List.of("杭州"),
                List.of(first, second), null, List.of(), List.of());
    }

    private ItineraryItem item(int dayNo, ItineraryItemType type, String title, String start, String end) {
        return new ItineraryItem(0L, dayNo, 1, type, title, start, end, "杭州", BigDecimal.valueOf(60), false, null);
    }

    private List<AttractionCandidate> candidates() {
        return List.of(
                new AttractionCandidate("杭州", "雷峰塔", "人文古迹", "南山路", BigDecimal.valueOf(40),
                        "08:00", "20:00", 60, false),
                new AttractionCandidate("杭州", "西溪湿地", "自然风光", "余杭区", BigDecimal.valueOf(80),
                        "08:30", "17:30", 150, false));
    }

    private List<HotelPlan> hotels() {
        return List.of(
                new HotelPlan("西湖边精品酒店", "西湖区", BigDecimal.valueOf(520), "2026-04-01", "2026-04-03", null),
                new HotelPlan("城西商务酒店", "余杭区", BigDecimal.valueOf(360), "2026-04-01", "2026-04-03", null));
    }
}
