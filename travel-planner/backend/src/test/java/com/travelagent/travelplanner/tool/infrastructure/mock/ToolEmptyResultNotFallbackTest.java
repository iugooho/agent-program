package com.travelagent.travelplanner.tool.infrastructure.mock;

import com.travelagent.travelplanner.domain.tool.dto.AttractionSearchRequest;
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
 * 验证「库里有数据但筛选后为空」时不回落演示数据。
 *
 * <p>这是真实踩过的坑：库里杭州只有 3 家酒店，按预算 600 筛完一条不剩，
 * 工具却回落成演示数据并标降级，界面上就出现了库里根本不存在的酒店。
 * 空结果必须是空结果，不能拿演示数据冒充。</p>
 */
class ToolEmptyResultNotFallbackTest {

    private static final LocalDate DATE = LocalDate.of(2026, 5, 1);

    private final ToolResultCache cache = new ToolResultCache();

    @Test
    @DisplayName("酒店筛完为空时返回空列表且不标降级")
    void hotelsFilteredEmptyIsNotDegraded() {
        SpatialQueryMapper mapper = new StubMapper() {
            @Override
            public List<HotelRow> searchHotels(String city, BigDecimal maxPrice, int limit) {
                return List.of(
                        new HotelRow(1L, "西湖国宾馆", "杭州", "西湖景区",
                                new BigDecimal("1280.00"), new BigDecimal("4.90"),
                                "[\"近景区\",\"含早餐\",\"停车场\"]",
                                new BigDecimal("30.2460"), new BigDecimal("120.1450"),
                                "步行可达西湖", null, "demo-1", "本地演示数据"));
            }
        };
        SearchHotelsTool tool = new SearchHotelsTool(cache, mapper);

        var result = tool.execute(new HotelSearchRequest(
                "杭州", "千岛湖", DATE, 1, new BigDecimal("600"), List.of("亲子"), 10));

        assertThat(result.data()).isEmpty();
        assertThat(result.isDegraded()).isFalse();
        assertThat(result.provenance().disclaimer()).isNotNull();
    }

    @Test
    @DisplayName("景点筛完为空时返回空列表且不标降级")
    void attractionsFilteredEmptyIsNotDegraded() {
        SpatialQueryMapper mapper = new StubMapper() {
            @Override
            public List<AttractionRow> searchAttractions(String city, String keyword, int limit) {
                return List.of(new AttractionRow(
                        22L, "西湖风景名胜区", "杭州", "西湖区", "自然风光", "[\"免费\"]",
                        "全天开放", "4-6小时", BigDecimal.ZERO,
                        new BigDecimal("30.2489"), new BigDecimal("120.1400"),
                        false, null, null, "demo-22", "本地演示数据"));
            }
        };
        SearchAttractionsTool tool = new SearchAttractionsTool(cache, mapper);

        var result = tool.execute(new AttractionSearchRequest("杭州", DATE, List.of("主题乐园"), null, 10));

        assertThat(result.data()).isEmpty();
        assertThat(result.isDegraded()).isFalse();
    }

    /** 只实现两个检索方法的桩，其余返回空。 */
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
