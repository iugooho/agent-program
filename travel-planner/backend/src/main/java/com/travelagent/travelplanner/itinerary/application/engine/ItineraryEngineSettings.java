package com.travelagent.travelplanner.itinerary.application.engine;

/**
 * 排期与预算规则参数。
 *
 * @param dayStartMinutes 每日活动开始时间（分钟）
 * @param lunchStartMinutes 午餐开始时间（分钟）
 * @param dinnerStartMinutes 晚餐开始时间（分钟）
 * @param mealMinutes 单次用餐时长（分钟）
 * @param transitMinutes 同城景点间默认交通耗时（分钟）
 * @param dayEndMinutes 每日必须回到酒店的时间（分钟）
 * @param defaultVisitMinutes 景点默认游玩时长（分钟）
 * @param minVisitMinutes 压缩后的最短游玩时长（分钟）
 * @param cityTransferMinutes 跨城交通默认耗时（分钟）
 * @param dailyLocalTransitCost 市内交通每人每天费用
 * @param dailyOtherCost 其他费用每人每天
 * @param defaultMealCost 未排入用餐时的每人每餐估算
 * @param maxPageSize 列表分页上限
 * @param shareTokenHours 分享链接有效期（小时）
 * @param downloadUrlMinutes 下载签名有效期（分钟）
 */
public record ItineraryEngineSettings(
        int dayStartMinutes,
        int lunchStartMinutes,
        int dinnerStartMinutes,
        int mealMinutes,
        int transitMinutes,
        int dayEndMinutes,
        int defaultVisitMinutes,
        int minVisitMinutes,
        int cityTransferMinutes,
        java.math.BigDecimal dailyLocalTransitCost,
        java.math.BigDecimal dailyOtherCost,
        java.math.BigDecimal defaultMealCost,
        int maxPageSize,
        int shareTokenHours,
        int downloadUrlMinutes) {

    /**
     * 返回默认规则参数。
     *
     * @return 默认参数
     */
    public static ItineraryEngineSettings defaults() {
        return new ItineraryEngineSettings(
                9 * 60,
                12 * 60,
                18 * 60,
                60,
                30,
                21 * 60,
                90,
                45,
                180,
                new java.math.BigDecimal("30.00"),
                new java.math.BigDecimal("50.00"),
                new java.math.BigDecimal("40.00"),
                100,
                168,
                30);
    }
}
