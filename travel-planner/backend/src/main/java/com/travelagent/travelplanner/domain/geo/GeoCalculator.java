package com.travelagent.travelplanner.domain.geo;

import java.math.BigDecimal;

/**
 * 球面距离与坐标网格工具。
 *
 * <p>项目里所有"顺路过滤""附近"判断都基于这里的实现，避免各工具各写一份公式导致口径不一致。
 * 距离一律按 WGS84 球面计算，与 MySQL 的 {@code ST_Distance_Sphere} 结果量级一致，
 * 差异只来自半径取值的舍入。</p>
 */
public final class GeoCalculator {

    /** 地球平均半径，米。与 MySQL 内置常量保持一致。 */
    public static final double EARTH_RADIUS_METERS = 6371000d;

    /** 缓存网格粒度，0.05 度约等于纬度方向 5.5 公里。 */
    public static final double GRID_SIZE = 0.05d;

    private GeoCalculator() {
    }

    /**
     * 计算两点球面距离。
     *
     * @param lat1 第一点纬度
     * @param lon1 第一点经度
     * @param lat2 第二点纬度
     * @param lon2 第二点经度
     * @return 距离，米
     */
    public static double distanceMeters(
            BigDecimal lat1, BigDecimal lon1, BigDecimal lat2, BigDecimal lon2) {
        return distanceMeters(lat1.doubleValue(), lon1.doubleValue(), lat2.doubleValue(), lon2.doubleValue());
    }

    /**
     * 计算两点球面距离。
     *
     * @param lat1 第一点纬度
     * @param lon1 第一点经度
     * @param lat2 第二点纬度
     * @param lon2 第二点经度
     * @return 距离，米
     */
    public static double distanceMeters(double lat1, double lon1, double lat2, double lon2) {
        double radLat1 = Math.toRadians(lat1);
        double radLat2 = Math.toRadians(lat2);
        double deltaLat = radLat2 - radLat1;
        double deltaLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(deltaLat / 2) * Math.sin(deltaLat / 2)
                + Math.cos(radLat1) * Math.cos(radLat2)
                * Math.sin(deltaLon / 2) * Math.sin(deltaLon / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return EARTH_RADIUS_METERS * c;
    }

    /**
     * 计算网格键，用于把邻近坐标聚到同一格。
     *
     * @param latitude 纬度
     * @param longitude 经度
     * @return 形如 {@code g:39.90:116.40} 的网格键
     */
    public static String gridKey(BigDecimal latitude, BigDecimal longitude) {
        int latCell = (int) Math.floor(latitude.doubleValue() / GRID_SIZE);
        int lonCell = (int) Math.floor(longitude.doubleValue() / GRID_SIZE);
        return "g:" + latCell + ":" + lonCell;
    }

    /**
     * 把位置坐标换算成 MySQL 可用的 WKT 点。
     *
     * @param latitude 纬度
     * @param longitude 经度
     * @return WKT 文本，例如 {@code POINT(120.15 30.24)}
     */
    public static String toPointWkt(BigDecimal latitude, BigDecimal longitude) {
        return "POINT(" + longitude.toPlainString() + " " + latitude.toPlainString() + ")";
    }

    /**
     * 估算通行时间。
     *
     * <p>外部矩阵接口不可用时用它兜底：按方式取平均速度，再加一个固定上下车耗时。</p>
     *
     * @param meters 距离，米
     * @param mode 通行方式，DRIVING / TRANSIT / WALKING
     * @return 分钟数，向上取整，至少 1 分钟
     */
    public static int estimateMinutes(double meters, String mode) {
        double metersPerMinute = switch (mode) {
            case "WALKING" -> 80d;
            case "TRANSIT" -> 400d;
            default -> 500d;
        };
        int overhead = "WALKING".equals(mode) ? 0 : 8;
        return Math.max(1, (int) Math.ceil(meters / metersPerMinute) + overhead);
    }
}
