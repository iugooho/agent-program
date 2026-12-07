package com.travelagent.travelplanner.tool.infrastructure.mock;

import com.travelagent.travelplanner.domain.tool.ToolDegradeReason;
import com.travelagent.travelplanner.domain.tool.ToolNames;
import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.domain.tool.dto.AttractionDetail;
import com.travelagent.travelplanner.domain.tool.dto.AttractionDetailRequest;
import com.travelagent.travelplanner.domain.tool.dto.AttractionSearchRequest;
import com.travelagent.travelplanner.domain.tool.dto.AttractionSummary;
import com.travelagent.travelplanner.domain.tool.dto.GeoPoint;
import com.travelagent.travelplanner.domain.tool.dto.HotelItem;
import com.travelagent.travelplanner.domain.tool.dto.HotelSearchRequest;
import com.travelagent.travelplanner.domain.tool.dto.ReservationCheckRequest;
import com.travelagent.travelplanner.domain.tool.dto.ReservationCheckResult;
import com.travelagent.travelplanner.domain.tool.dto.RestaurantItem;
import com.travelagent.travelplanner.domain.tool.dto.RestaurantSearchRequest;
import com.travelagent.travelplanner.domain.tool.dto.RouteMatrix;
import com.travelagent.travelplanner.domain.tool.dto.RouteMatrixRequest;
import com.travelagent.travelplanner.domain.tool.dto.TransportOption;
import com.travelagent.travelplanner.domain.tool.dto.TransportSearchRequest;
import com.travelagent.travelplanner.domain.tool.dto.WeatherForecast;
import com.travelagent.travelplanner.domain.tool.dto.WeatherRequest;
import com.travelagent.travelplanner.tool.application.ToolResultCache;
import com.travelagent.travelplanner.tool.infrastructure.persistence.AttractionRow;
import com.travelagent.travelplanner.tool.infrastructure.persistence.HotelRow;
import com.travelagent.travelplanner.tool.infrastructure.persistence.SpatialQueryMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证 8 个演示工具的检索、过滤、排序与降级标注。
 *
 * <p>演示数据是本地交付物，工具行为要在没有外部数据源的情况下也可断言，
 * 因此这里覆盖的是"契约"而不是"真实数据长什么样"。</p>
 *
 * <p>"先查库、库空回落"的行为统一由 {@link ToolDatabaseFirstTest} 覆盖；
 * 这里给一个空库桩，专测回落路径本身。</p>
 */
class MockToolsTest {

    private static final LocalDate DATE = LocalDate.now().plusDays(7);

    /** 下一个周日：故宫「周一闭馆」，需要避开周一的用例都用它。 */
    private static final LocalDate NEXT_SUNDAY = LocalDate.now().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));

    /** 空库桩：所有查询都查不到，强制走演示数据分支。 */
    private static final SpatialQueryMapper EMPTY_MAPPER = new SpatialQueryMapper() {
        @Override
        public List<AttractionRow> searchAttractions(String city, String keyword, int limit) {
            return List.of();
        }

        @Override
        public AttractionRow findAttraction(long id) {
            return null;
        }

        @Override
        public List<AttractionRow> findAttractionsNearby(
                BigDecimal latitude, BigDecimal longitude, int radiusMeters, int limit) {
            return List.of();
        }

        @Override
        public List<HotelRow> searchHotels(String city, BigDecimal maxPrice, int limit) {
            return List.of();
        }

        @Override
        public List<HotelRow> findHotelsNearby(
                BigDecimal latitude, BigDecimal longitude, int radiusMeters, int limit) {
            return List.of();
        }

        @Override
        public Double distanceMeters(
                BigDecimal lat1, BigDecimal lon1, BigDecimal lat2, BigDecimal lon2) {
            return 0d;
        }
    };

    private final ToolResultCache cache = new ToolResultCache();

    @Test
    @DisplayName("景点检索按城市返回并可限制条数")
    void searchAttractionsByCity() {
        SearchAttractionsTool tool = new SearchAttractionsTool(cache, EMPTY_MAPPER);

        ToolResult<List<AttractionSummary>> result =
                tool.execute(new AttractionSearchRequest("杭州", DATE, List.of(), null, 2));

        assertThat(result.data()).hasSize(2);
        assertThat(result.data()).allMatch(item -> "杭州".equals(item.city()));
        assertThat(result.isDegraded()).isTrue();
        assertThat(result.provenance().degradeReason()).isEqualTo(ToolDegradeReason.NOT_CONFIGURED);
    }

    @Test
    @DisplayName("景点检索按风格过滤")
    void searchAttractionsByStyle() {
        SearchAttractionsTool tool = new SearchAttractionsTool(cache, EMPTY_MAPPER);

        ToolResult<List<AttractionSummary>> result =
                tool.execute(new AttractionSearchRequest("杭州", DATE, List.of("人文历史"), null, 10));

        assertThat(result.data()).isNotEmpty();
        assertThat(result.data()).allMatch(item -> "人文历史".equals(item.category()));
    }

    @Test
    @DisplayName("未知城市返回空列表而不是异常")
    void unknownCityReturnsEmpty() {
        SearchAttractionsTool tool = new SearchAttractionsTool(cache, EMPTY_MAPPER);

        ToolResult<List<AttractionSummary>> result =
                tool.execute(new AttractionSearchRequest("不存在的城市", DATE, List.of(), null, 10));

        assertThat(result.data()).isEmpty();
        assertThat(result.warnings()).isNotEmpty();
    }

    @Test
    @DisplayName("景点详情带开放信息与预约字段")
    void attractionDetail() {
        GetAttractionDetailTool tool = new GetAttractionDetailTool(cache, EMPTY_MAPPER);

        ToolResult<AttractionDetail> result = tool.execute(new AttractionDetailRequest(2L, DATE));

        assertThat(result.data()).isNotNull();
        assertThat(result.data().attractionId()).isEqualTo(2L);
        assertThat(result.data().openInfo()).isNotBlank();
        assertThat(tool.name()).isEqualTo(ToolNames.GET_ATTRACTION_DETAIL);
    }

    @Test
    @DisplayName("景点不存在时返回空数据加告警")
    void attractionDetailNotFound() {
        GetAttractionDetailTool tool = new GetAttractionDetailTool(cache, EMPTY_MAPPER);

        ToolResult<AttractionDetail> result = tool.execute(new AttractionDetailRequest(99999L, DATE));

        assertThat(result.data()).isNull();
        assertThat(result.warnings()).anyMatch(w -> w.contains("99999"));
    }

    @Test
    @DisplayName("大交通时间优先按出发时间升序")
    void transportSortByTime() {
        SearchTransportTool tool = new SearchTransportTool(cache);

        ToolResult<List<TransportOption>> result = tool.execute(
                new TransportSearchRequest("上海", "北京", DATE, null, TransportSearchRequest.SORT_TIME_FIRST, 10));

        assertThat(result.data()).isNotEmpty();
        assertThat(result.data()).isSortedAccordingTo(
                java.util.Comparator.comparing(TransportOption::departTime));
        assertThat(result.provenance().disclaimer()).contains("实际预订页面");
    }

    @Test
    @DisplayName("大交通价格优先按票价升序")
    void transportSortByPrice() {
        SearchTransportTool tool = new SearchTransportTool(cache);

        ToolResult<List<TransportOption>> result = tool.execute(
                new TransportSearchRequest("上海", "北京", DATE, null, TransportSearchRequest.SORT_PRICE_FIRST, 10));

        assertThat(result.data()).isSortedAccordingTo(
                java.util.Comparator.comparing(TransportOption::lowestPrice));
    }

    @Test
    @DisplayName("无直达线路返回空列表与告警")
    void transportNoRoute() {
        SearchTransportTool tool = new SearchTransportTool(cache);

        ToolResult<List<TransportOption>> result = tool.execute(
                new TransportSearchRequest("拉萨", "三亚", DATE, null, null, 10));

        assertThat(result.data()).isEmpty();
        assertThat(result.warnings()).isNotEmpty();
    }

    @Test
    @DisplayName("住宿按预算上限过滤")
    void hotelsFilteredByBudget() {
        SearchHotelsTool tool = new SearchHotelsTool(cache, EMPTY_MAPPER);

        ToolResult<List<HotelItem>> result = tool.execute(
                new HotelSearchRequest("杭州", null, DATE, 1, new BigDecimal("500"), List.of(), 10));

        assertThat(result.data()).isNotEmpty();
        assertThat(result.data()).allMatch(item -> item.pricePerNight().compareTo(new BigDecimal("500")) <= 0);
        assertThat(result.provenance().disclaimer()).isNotNull();
    }

    @Test
    @DisplayName("住宿按设施标签过滤")
    void hotelsFilteredByFacilities() {
        SearchHotelsTool tool = new SearchHotelsTool(cache, EMPTY_MAPPER);

        ToolResult<List<HotelItem>> result = tool.execute(
                new HotelSearchRequest("杭州", null, DATE, 1, null, List.of("亲子"), 10));

        assertThat(result.data()).allMatch(item -> item.facilities().contains("亲子"));
    }

    @Test
    @DisplayName("天气区间倒置时自动交换")
    void weatherRangeSwapped() {
        GetWeatherTool tool = new GetWeatherTool(cache);

        ToolResult<WeatherForecast> result = tool.execute(
                new WeatherRequest("杭州", DATE.plusDays(2), DATE));

        assertThat(result.data().days()).hasSize(3);
        assertThat(result.data().days().get(0).date()).isEqualTo(DATE);
    }

    @Test
    @DisplayName("天气区间过长被截断到 15 天")
    void weatherRangeTruncated() {
        GetWeatherTool tool = new GetWeatherTool(cache);

        ToolResult<WeatherForecast> result = tool.execute(
                new WeatherRequest("杭州", DATE, DATE.plusDays(40)));

        assertThat(result.data().days()).hasSize(15);
    }

    @Test
    @DisplayName("天气结果包含穿衣建议")
    void weatherHasDressingAdvice() {
        GetWeatherTool tool = new GetWeatherTool(cache);

        ToolResult<WeatherForecast> result = tool.execute(new WeatherRequest("杭州", DATE, DATE));

        assertThat(result.data().dressingAdvice()).isNotBlank();
        assertThat(result.data().city()).isEqualTo("杭州");
    }

    @Test
    @DisplayName("餐饮按忌口过滤")
    void restaurantsFilteredByDietary() {
        SearchRestaurantsTool tool = new SearchRestaurantsTool(cache);

        ToolResult<List<RestaurantItem>> result = tool.execute(
                new RestaurantSearchRequest("杭州", "", "", "", List.of("素食"), null, null, null, null, 10));

        assertThat(result.data()).isNotEmpty();
        assertThat(result.data()).allMatch(item -> item.dietaryTags().contains("素食可选"));
    }

    @Test
    @DisplayName("餐饮按基准点做顺路裁剪")
    void restaurantsFilteredByAnchor() {
        SearchRestaurantsTool tool = new SearchRestaurantsTool(cache);

        ToolResult<List<RestaurantItem>> result = tool.execute(new RestaurantSearchRequest(
                "杭州", "", "", "", List.of(),
                new BigDecimal("30.2475"), new BigDecimal("120.1496"), 3000, null, 10));

        assertThat(result.data()).isNotEmpty();
        assertThat(result.warnings()).isNotEmpty();
    }

    @Test
    @DisplayName("矩阵返回两两组合并给出耗时")
    void routeMatrix() {
        GetRouteMatrixTool tool = new GetRouteMatrixTool(cache);
        RouteMatrixRequest request = new RouteMatrixRequest(
                List.of(new GeoPoint("a", "西湖", new BigDecimal("30.2475"), new BigDecimal("120.1496"))),
                List.of(
                        new GeoPoint("b", "灵隐寺", new BigDecimal("30.2408"), new BigDecimal("120.1016")),
                        new GeoPoint("c", "故宫", new BigDecimal("39.9163"), new BigDecimal("116.3972"))),
                RouteMatrixRequest.MODE_DRIVING);

        ToolResult<RouteMatrix> result = tool.execute(request);

        assertThat(result.data().entries()).hasSize(2);
        RouteMatrix.MatrixEntry near = result.data().entries().stream()
                .filter(entry -> "b".equals(entry.destinationKey())).findFirst().orElseThrow();
        RouteMatrix.MatrixEntry far = result.data().entries().stream()
                .filter(entry -> "c".equals(entry.destinationKey())).findFirst().orElseThrow();
        assertThat(near.reachable()).isTrue();
        assertThat(near.durationMinutes()).isPositive();
        assertThat(far.reachable()).isFalse();
    }

    @Test
    @DisplayName("矩阵点位超限时拒绝执行")
    void routeMatrixTooManyPoints() {
        GetRouteMatrixTool tool = new GetRouteMatrixTool(cache);
        List<GeoPoint> points = java.util.stream.IntStream.range(0, 30)
                .mapToObj(index -> new GeoPoint("p" + index, "点" + index,
                        new BigDecimal("30.0"), new BigDecimal("120.0")))
                .toList();

        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> tool.execute(new RouteMatrixRequest(points, List.of(), RouteMatrixRequest.MODE_DRIVING)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("坐标点数量超出上限");
    }

    @Test
    @DisplayName("预约校验对需预约景点给出渠道")
    void reservationRequired() {
        CheckReservationTool tool = new CheckReservationTool(cache);

        // 故宫「周一闭馆」，日期固定到周日，避免用例随执行日期漂移
        ToolResult<ReservationCheckResult> result =
                tool.execute(new ReservationCheckRequest(4L, NEXT_SUNDAY, 2, true));

        assertThat(result.data()).isNotNull();
        assertThat(result.data().reservationRequired()).isTrue();
        assertThat(result.data().reservationChannel()).isNotBlank();
        assertThat(result.data().visitable()).isTrue();
    }

    @Test
    @DisplayName("周一闭馆时标记不可游览")
    void reservationOnMondayClosed() {
        CheckReservationTool tool = new CheckReservationTool(cache);
        LocalDate monday = LocalDate.of(2026, 11, 30);

        ToolResult<ReservationCheckResult> result =
                tool.execute(new ReservationCheckRequest(4L, monday, 2, true));

        assertThat(result.data().visitable()).isFalse();
        assertThat(result.data().reasons()).anyMatch(reason -> reason.contains("闭馆") || reason.contains("周一"));
    }

    @Test
    @DisplayName("所有演示工具都带降级标注")
    void everyMockToolIsMarkedDegraded() {
        List<ToolResult<?>> results = List.of(
                new SearchAttractionsTool(cache, EMPTY_MAPPER).execute(new AttractionSearchRequest("杭州", DATE, List.of(), null, 1)),
                new SearchHotelsTool(cache, EMPTY_MAPPER).execute(new HotelSearchRequest("杭州", null, DATE, 1, null, List.of(), 1)),
                new GetWeatherTool(cache).execute(new WeatherRequest("杭州", DATE, DATE)));

        assertThat(results).allMatch(result -> result.provenance() != null
                && result.provenance().degraded()
                && result.provenance().degradeReason() == ToolDegradeReason.NOT_CONFIGURED);
    }
}
