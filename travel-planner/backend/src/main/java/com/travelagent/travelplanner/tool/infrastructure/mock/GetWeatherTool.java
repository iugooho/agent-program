package com.travelagent.travelplanner.tool.infrastructure.mock;

import com.travelagent.travelplanner.domain.tool.ToolDegradeReason;
import com.travelagent.travelplanner.domain.tool.ToolNames;
import com.travelagent.travelplanner.domain.tool.ToolProvenance;
import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.domain.tool.TravelTool;
import com.travelagent.travelplanner.domain.tool.dto.WeatherForecast;
import com.travelagent.travelplanner.domain.tool.dto.WeatherRequest;
import com.travelagent.travelplanner.tool.application.ToolCacheTtl;
import com.travelagent.travelplanner.tool.application.ToolResultCache;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 天气查询工具。
 *
 * <p>对应《需求文档》FR-3.7 与《技术方案》工具 {@code get_weather}。返回逐日预报、穿衣建议、
 * 降雨提示与恶劣天气提示。天气按城市经纬度做确定性伪随机生成，保证同一天同一城市多次调用
 * 结果一致，方便前端与测试复现。</p>
 */
@Component
public class GetWeatherTool implements TravelTool<WeatherRequest, WeatherForecast> {

    /** 演示天气现象，按索引取模使用。 */
    private static final String[] SUMMARIES = {"晴", "多云", "阴", "小雨", "中雨", "晴转多云"};

    private static final String[] WINDS = {"1-2 级", "2-3 级", "3-4 级", "4-5 级"};

    private final ToolResultCache cache;

    /**
     * 构造工具。
     *
     * @param cache 工具结果缓存
     */
    public GetWeatherTool(ToolResultCache cache) {
        this.cache = cache;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String name() {
        return ToolNames.GET_WEATHER;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public ToolResult<WeatherForecast> execute(WeatherRequest request) {
        String key = name() + ":" + request.city() + ":" + request.startDate() + ":" + request.endDate();
        var cached = cache.get(key);
        if (cached.isPresent()) {
            @SuppressWarnings("unchecked")
            ToolResult<WeatherForecast> hit = (ToolResult<WeatherForecast>) cached.get().value();
            return hit;
        }
        List<WeatherForecast.DailyWeather> days = new ArrayList<>();
        List<String> rainTips = new ArrayList<>();
        List<String> severeAlerts = new ArrayList<>();
        LocalDate cursor = request.startDate();
        int lowSum = 0;
        int highSum = 0;
        int count = 0;
        while (cursor != null && request.endDate() != null && !cursor.isAfter(request.endDate())) {
            int seed = Math.abs((request.city() + cursor).hashCode());
            int low = 8 + seed % 16;
            int high = low + 4 + seed % 7;
            String summary = SUMMARIES[seed % SUMMARIES.length];
            int rain = "小雨".equals(summary) ? 60 + seed % 20
                    : "中雨".equals(summary) ? 80 + seed % 15 : seed % 25;
            boolean outdoor = rain < 50;
            days.add(new WeatherForecast.DailyWeather(
                    cursor, summary, low + "~" + high + "℃", low, high, rain,
                    WINDS[seed % WINDS.length], outdoor));
            if (rain >= 60) {
                rainTips.add(cursor + " 有降水，建议携带雨具并预留室内备选行程");
            }
            if (high >= 33 || low <= -5) {
                severeAlerts.add(cursor + " 气温极端（" + low + "~" + high + "℃），请调整户外活动强度");
            }
            lowSum += low;
            highSum += high;
            count++;
            cursor = cursor.plusDays(1);
        }
        String advice = count == 0
                ? "无有效日期区间"
                : dressingAdvice(lowSum / count, highSum / count);
        WeatherForecast forecast = new WeatherForecast(request.city(), days, advice, rainTips, severeAlerts);
        ToolProvenance provenance = ToolProvenance.degraded(
                com.travelagent.travelplanner.domain.tool.mock.MockCatalog.SOURCE_NAME,
                ToolDegradeReason.NOT_CONFIGURED, Instant.now());
        ToolResult<WeatherForecast> result = ToolResult.degraded(
                forecast, provenance, List.of("天气数据为演示数据，请以气象部门发布为准"));
        cache.put(key, result, ToolCacheTtl.WEATHER);
        return result;
    }

    private String dressingAdvice(int avgLow, int avgHigh) {
        int average = (avgLow + avgHigh) / 2;
        if (average >= 28) {
            return "天气炎热，建议轻薄短袖、遮阳帽与防晒霜，注意补水";
        }
        if (average >= 20) {
            return "温度舒适，短袖加薄外套即可，早晚略有温差";
        }
        if (average >= 12) {
            return "偏凉，建议长袖加针织衫或薄夹克";
        }
        return "较冷，建议保暖外套或羽绒服，注意防风";
    }
}
