package com.travelagent.travelplanner.itinerary.domain.plan;

/**
 * 行程告警。
 *
 * @param code 告警编码
 * @param level 级别
 * @param dayNo 相关天序号，跨天问题为 null
 * @param message 说明
 */
public record ItineraryWarning(String code, WarningLevel level, Integer dayNo, String message) {

    /**
     * 构造阻断级告警。
     *
     * @param code 编码
     * @param dayNo 天序号
     * @param message 说明
     * @return 告警
     */
    public static ItineraryWarning error(String code, Integer dayNo, String message) {
        return new ItineraryWarning(code, WarningLevel.ERROR, dayNo, message);
    }

    /**
     * 构造警告级告警。
     *
     * @param code 编码
     * @param dayNo 天序号
     * @param message 说明
     * @return 告警
     */
    public static ItineraryWarning warn(String code, Integer dayNo, String message) {
        return new ItineraryWarning(code, WarningLevel.WARN, dayNo, message);
    }

    /**
     * 构造提示级告警。
     *
     * @param code 编码
     * @param dayNo 天序号
     * @param message 说明
     * @return 告警
     */
    public static ItineraryWarning info(String code, Integer dayNo, String message) {
        return new ItineraryWarning(code, WarningLevel.INFO, dayNo, message);
    }
}
