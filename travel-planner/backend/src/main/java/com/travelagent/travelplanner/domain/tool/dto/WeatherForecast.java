package com.travelagent.travelplanner.domain.tool.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * 逐日天气预报，对应《需求文档》FR-3.7。
 *
 * @param city 城市名
 * @param days 逐日预报，按日期升序
 * @param dressingAdvice 穿衣建议
 * @param rainTips 降雨提示，无降雨时为空列表
 * @param severeAlerts 恶劣天气提示，无预警时为空列表
 */
public record WeatherForecast(
        String city,
        List<DailyWeather> days,
        String dressingAdvice,
        List<String> rainTips,
        List<String> severeAlerts) {

    /**
     * 规范化构造。
     */
    public WeatherForecast {
        days = days == null ? List.of() : List.copyOf(days);
        rainTips = rainTips == null ? List.of() : List.copyOf(rainTips);
        severeAlerts = severeAlerts == null ? List.of() : List.copyOf(severeAlerts);
    }

    /**
     * 单日天气。
     *
     * @param date 日期
     * @param summary 天气现象，例如"晴""小雨"
     * @param temperatureRange 温度区间文字，例如"18~26℃"
     * @param lowTemperature 最低温，摄氏度
     * @param highTemperature 最高温，摄氏度
     * @param precipitationChance 降水概率，0 到 100
     * @param windScale 风力等级，例如"3-4 级"
     * @param outdoorFriendly 是否适合户外活动
     */
    public record DailyWeather(
            LocalDate date,
            String summary,
            String temperatureRange,
            Integer lowTemperature,
            Integer highTemperature,
            Integer precipitationChance,
            String windScale,
            boolean outdoorFriendly) {
    }
}
