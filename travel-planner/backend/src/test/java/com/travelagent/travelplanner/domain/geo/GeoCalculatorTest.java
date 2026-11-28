package com.travelagent.travelplanner.domain.geo;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证球面距离、网格聚类与通行时间估算。
 *
 * <p>距离基准用公开的常识值：西湖到灵隐寺直线约 4.7 公里，同城跨区在几百米量级误差内即可，
 * 因为精度要求只到"顺路过滤"和"矩阵可达性"。</p>
 */
class GeoCalculatorTest {

    @Test
    @DisplayName("同一点距离为零")
    void samePointDistanceIsZero() {
        double distance = GeoCalculator.distanceMeters(30.2475, 120.1496, 30.2475, 120.1496);
        assertThat(distance).isZero();
    }

    @Test
    @DisplayName("西湖到灵隐寺约 4.6 公里")
    void westLakeToLingyin() {
        double distance = GeoCalculator.distanceMeters(30.2475, 120.1496, 30.2408, 120.1016);
        assertThat(distance).isBetween(4300.0, 5200.0);
    }

    @Test
    @DisplayName("跨城距离量级正确")
    void crossCityDistance() {
        double distance = GeoCalculator.distanceMeters(
                new BigDecimal("30.2475"), new BigDecimal("120.1496"),
                new BigDecimal("39.9042"), new BigDecimal("116.4074"));
        assertThat(distance).isBetween(1_100_000.0, 1_250_000.0);
    }

    @Test
    @DisplayName("距离与参数顺序无关")
    void distanceIsSymmetric() {
        double forward = GeoCalculator.distanceMeters(30.1, 120.1, 31.2, 121.5);
        double backward = GeoCalculator.distanceMeters(31.2, 121.5, 30.1, 120.1);
        assertThat(forward).isEqualTo(backward);
    }

    @Test
    @DisplayName("网格键把同格子内的点合并")
    void gridKeyClustersNearbyPoints() {
        String first = GeoCalculator.gridKey(new BigDecimal("30.2475"), new BigDecimal("120.1496"));
        String second = GeoCalculator.gridKey(new BigDecimal("30.2476"), new BigDecimal("120.1497"));
        assertThat(first).isEqualTo(second);
    }

    @Test
    @DisplayName("网格键区分不同格子")
    void gridKeySeparatesFarPoints() {
        String hangzhou = GeoCalculator.gridKey(new BigDecimal("30.2475"), new BigDecimal("120.1496"));
        String beijing = GeoCalculator.gridKey(new BigDecimal("39.9042"), new BigDecimal("116.4074"));
        assertThat(hangzhou).isNotEqualTo(beijing);
    }

    @Test
    @DisplayName("网格键格式稳定")
    void gridKeyFormat() {
        assertThat(GeoCalculator.gridKey(new BigDecimal("0.0"), new BigDecimal("0.0"))).isEqualTo("g:0:0");
        assertThat(GeoCalculator.gridKey(new BigDecimal("-0.1"), new BigDecimal("-0.1"))).isEqualTo("g:-2:-2");
    }

    @Test
    @DisplayName("WKT 输出经度在前纬度在后")
    void wktUsesLongitudeFirst() {
        assertThat(GeoCalculator.toPointWkt(new BigDecimal("30.5"), new BigDecimal("120.25")))
                .isEqualTo("POINT(120.25 30.5)");
    }

    @Test
    @DisplayName("步行估算大于驾车耗时")
    void walkingSlowerThanDriving() {
        int walking = GeoCalculator.estimateMinutes(5000.0, "WALKING");
        int driving = GeoCalculator.estimateMinutes(5000.0, "DRIVING");
        assertThat(walking).isGreaterThan(driving);
    }

    @Test
    @DisplayName("零距离仍返回至少一分钟")
    void zeroDistanceReturnsAtLeastOneMinute() {
        assertThat(GeoCalculator.estimateMinutes(0.0, "WALKING")).isEqualTo(1);
        assertThat(GeoCalculator.estimateMinutes(0.0, "DRIVING")).isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("未知出行方式按驾车口径兜底")
    void unknownModeFallsBackToDriving() {
        int unknown = GeoCalculator.estimateMinutes(10_000.0, "BOAT");
        int driving = GeoCalculator.estimateMinutes(10_000.0, "DRIVING");
        assertThat(unknown).isEqualTo(driving);
    }
}
