package com.travelagent.travelplanner.tool.infrastructure.mock;

import com.travelagent.travelplanner.domain.tool.ToolDegradeReason;
import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.domain.tool.dto.AttractionDetail;
import com.travelagent.travelplanner.domain.tool.dto.AttractionDetailRequest;
import com.travelagent.travelplanner.domain.tool.dto.AttractionSearchRequest;
import com.travelagent.travelplanner.domain.tool.dto.AttractionSummary;
import com.travelagent.travelplanner.domain.tool.dto.HotelItem;
import com.travelagent.travelplanner.domain.tool.dto.HotelSearchRequest;
import com.travelagent.travelplanner.tool.application.ToolResultCache;
import com.travelagent.travelplanner.tool.infrastructure.persistence.AttractionRow;
import com.travelagent.travelplanner.tool.infrastructure.persistence.HotelRow;
import com.travelagent.travelplanner.tool.infrastructure.persistence.SpatialQueryMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证三个事实类工具"先查库、库空才回落"的行为。
 *
 * <p>库里能查到数据时必须返回未降级的来源标注（说明数据是真的），
 * 查不到时才允许标降级并回落演示数据。这条边界一旦破掉，
 * 前端就没法区分"真实数据"和"演示数据"。</p>
 */
class ToolDatabaseFirstTest {

    private static final LocalDate DATE = LocalDate.of(2026, 5, 1);

    private final ToolResultCache cache = new ToolResultCache();

    @Test
    @DisplayName("库里有景点时返回真实数据且不标降级")
    void attractionFromDatabase() {
        SpatialQueryMapper mapper = new StubMapper() {
            @Override
            public List<AttractionRow> searchAttractions(String city, String keyword, int limit) {
                return List.of(attractionRow(22L, "西湖风景名胜区", "自然风光", "[\"免费\",\"5A景区\"]"));
            }
        };
        SearchAttractionsTool tool = new SearchAttractionsTool(cache, mapper);

        ToolResult<List<AttractionSummary>> result =
                tool.execute(new AttractionSearchRequest("杭州", DATE, List.of(), null, 10));

        assertThat(result.data()).hasSize(1);
        assertThat(result.data().get(0).name()).isEqualTo("西湖风景名胜区");
        assertThat(result.data().get(0).tags()).containsExactly("免费", "5A景区");
        assertThat(result.isDegraded()).isFalse();
        assertThat(result.provenance().sourceName()).isEqualTo("杭州市文旅局");
        assertThat(result.provenance().expiresAt()).isNotNull();
    }

    @Test
    @DisplayName("库里只返回部分景点时按风格过滤")
    void attractionFilteredByStyle() {
        SpatialQueryMapper mapper = new StubMapper() {
            @Override
            public List<AttractionRow> searchAttractions(String city, String keyword, int limit) {
                return List.of(
                        attractionRow(22L, "西湖风景名胜区", "自然风光", "[\"免费\"]"),
                        attractionRow(23L, "灵隐寺", "人文古迹", "[\"古刹\"]"));
            }
        };
        SearchAttractionsTool tool = new SearchAttractionsTool(cache, mapper);

        ToolResult<List<AttractionSummary>> result =
                tool.execute(new AttractionSearchRequest("杭州", DATE, List.of("人文"), null, 10));

        assertThat(result.data()).extracting(AttractionSummary::name).containsExactly("灵隐寺");
        assertThat(result.isDegraded()).isFalse();
    }

    @Test
    @DisplayName("景点时长文案换算成小时并按上限过滤")
    void attractionDurationConversion() {
        SpatialQueryMapper mapper = new StubMapper() {
            @Override
            public List<AttractionRow> searchAttractions(String city, String keyword, int limit) {
                return List.of(
                        attractionRow(22L, "西湖风景名胜区", "自然风光", "[]", "4-6小时"),
                        attractionRow(24L, "千岛湖", "自然风光", "[]", "1天"));
            }
        };
        SearchAttractionsTool tool = new SearchAttractionsTool(cache, mapper);

        ToolResult<List<AttractionSummary>> result =
                tool.execute(new AttractionSearchRequest("杭州", DATE, List.of(), 6, 10));

        assertThat(result.data()).extracting(AttractionSummary::name).containsExactly("西湖风景名胜区");
        assertThat(result.data().get(0).suggestedHours()).isEqualByComparingTo(new BigDecimal("6"));
    }

    @Test
    @DisplayName("库查不到景点时回落演示数据并标降级")
    void attractionFallsBackWhenDatabaseEmpty() {
        SearchAttractionsTool tool = new SearchAttractionsTool(cache, new StubMapper());

        ToolResult<List<AttractionSummary>> result =
                tool.execute(new AttractionSearchRequest("杭州", DATE, List.of(), null, 5));

        assertThat(result.data()).isNotEmpty();
        assertThat(result.isDegraded()).isTrue();
        assertThat(result.provenance().degradeReason()).isEqualTo(ToolDegradeReason.NOT_CONFIGURED);
    }

    @Test
    @DisplayName("库查询抛异常时不影响调用方，回落演示数据")
    void attractionFallsBackWhenDatabaseThrows() {
        SpatialQueryMapper mapper = new StubMapper() {
            @Override
            public List<AttractionRow> searchAttractions(String city, String keyword, int limit) {
                throw new IllegalStateException("connection reset");
            }
        };
        SearchAttractionsTool tool = new SearchAttractionsTool(cache, mapper);

        ToolResult<List<AttractionSummary>> result =
                tool.execute(new AttractionSearchRequest("杭州", DATE, List.of(), null, 5));

        assertThat(result.data()).isNotEmpty();
        assertThat(result.isDegraded()).isTrue();
    }

    @Test
    @DisplayName("库里有详情时带预约要求与闭园提示")
    void detailFromDatabase() {
        SpatialQueryMapper mapper = new StubMapper() {
            @Override
            public AttractionRow findAttraction(long id) {
                return new AttractionRow(
                        23L, "灵隐寺", "杭州", "西湖区法云弄 1 号", "人文古迹", "[\"古刹\"]",
                        "07:00-18:15", "2-3小时", new BigDecimal("30.00"),
                        new BigDecimal("30.2409"), new BigDecimal("120.1021"),
                        true, "需提前 1 天在官方小程序实名预约", null,
                        "demo-023", "杭州市文旅局");
            }
        };
        GetAttractionDetailTool tool = new GetAttractionDetailTool(cache, mapper);

        ToolResult<AttractionDetail> result = tool.execute(new AttractionDetailRequest(23L, DATE));

        assertThat(result.data().name()).isEqualTo("灵隐寺");
        assertThat(result.data().reservationRequired()).isTrue();
        assertThat(result.data().reservationNote()).contains("实名预约");
        assertThat(result.data().tips()).isNotEmpty();
        assertThat(result.isDegraded()).isFalse();
    }

    @Test
    @DisplayName("库里有酒店时按设施与预算过滤且带价格免责")
    void hotelFromDatabase() {
        SpatialQueryMapper mapper = new StubMapper() {
            @Override
            public List<HotelRow> searchHotels(String city, BigDecimal maxPrice, int limit) {
                List<HotelRow> rows = List.of(
                        hotelRow(1L, "杭州西子湖四季酒店", new BigDecimal("1800.00"), "[\"含早餐\",\"停车\"]"),
                        hotelRow(2L, "杭州青芝坞民宿", new BigDecimal("380.00"), "[\"含早餐\"]"));
                return rows.stream()
                        .filter(row -> maxPrice == null || row.pricePerNight().compareTo(maxPrice) <= 0)
                        .toList();
            }
        };
        SearchHotelsTool tool = new SearchHotelsTool(cache, mapper);

        ToolResult<List<HotelItem>> result = tool.execute(new HotelSearchRequest(
                "杭州", null, DATE, 1, new BigDecimal("500"), List.of("含早餐"), 10));

        assertThat(result.data()).extracting(HotelItem::name).containsExactly("杭州青芝坞民宿");
        assertThat(result.isDegraded()).isFalse();
        assertThat(result.provenance().disclaimer()).isEqualTo(
                com.travelagent.travelplanner.domain.tool.ToolProvenance.PRICE_DISCLAIMER);
    }

    @Test
    @DisplayName("库查不到酒店时回落演示数据")
    void hotelFallsBackWhenDatabaseEmpty() {
        SearchHotelsTool tool = new SearchHotelsTool(cache, new StubMapper());

        ToolResult<List<HotelItem>> result = tool.execute(new HotelSearchRequest(
                "杭州", null, DATE, 1, null, List.of(), 5));

        assertThat(result.data()).isNotEmpty();
        assertThat(result.isDegraded()).isTrue();
    }

    /** 景点行构造助手，只填断言用得到的字段。 */
    private static AttractionRow attractionRow(long id, String name, String category, String tags) {
        return attractionRow(id, name, category, tags, "2-3小时");
    }

    private static AttractionRow attractionRow(
            long id, String name, String category, String tags, String playDuration) {
        return new AttractionRow(
                id, name, "杭州", "杭州" + name, category, tags,
                "全天开放", playDuration, new BigDecimal("0.00"),
                new BigDecimal("30.2489"), new BigDecimal("120.1400"),
                false, null, null, "demo-" + id, "杭州市文旅局");
    }

    private static HotelRow hotelRow(long id, String name, BigDecimal price, String tags) {
        return new HotelRow(
                id, name, "杭州", "西湖景区", price, new BigDecimal("4.80"), tags,
                new BigDecimal("30.2460"), new BigDecimal("120.1450"),
                "步行可达西湖", null, "demo-h" + id, "杭州市文旅局");
    }

    /** 所有方法都返回空/无的真实实现桩。 */
    private static class StubMapper implements SpatialQueryMapper {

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
    }
}
