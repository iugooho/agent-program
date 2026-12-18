package com.travelagent.travelplanner.tool.infrastructure.mock;

import com.travelagent.travelplanner.domain.tool.ToolDegradeReason;
import com.travelagent.travelplanner.domain.tool.ToolNames;
import com.travelagent.travelplanner.domain.tool.ToolProvenance;
import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.domain.tool.dto.WeatherForecast;
import com.travelagent.travelplanner.domain.tool.dto.WeatherRequest;
import com.travelagent.travelplanner.tool.application.ToolCacheTtl;
import com.travelagent.travelplanner.tool.application.ToolResultCache;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AI 辅助生成的天气工具边界测试。
 *
 * <p>覆盖缓存命中、缓存未命中、空日期区间、降水/极端天气提示以及四档穿衣建议，
 * 用来补充已有 MockToolsTest 中不容易稳定触发的分支。</p>
 */
@ExtendWith(MockitoExtension.class)
class GetWeatherToolAiAssistedTest {

    private static final LocalDate DATE = LocalDate.of(2026, 12, 15);

    @Mock
    private ToolResultCache cache;

    @InjectMocks
    private GetWeatherTool tool;

    @Test
    @DisplayName("天气工具名称固定为 get_weather")
    void nameReturnsWeatherToolName() {
        assertThat(tool.name()).isEqualTo(ToolNames.GET_WEATHER);
    }

    @Test
    @DisplayName("缓存未命中时生成逐日预报并按 KEY 缓存结果")
    void cacheMissGeneratesForecastAndStoresResult() {
        when(cache.get(anyString())).thenReturn(Optional.empty());

        ToolResult<WeatherForecast> result = tool.execute(
                new WeatherRequest("杭州", DATE, DATE.plusDays(2)));

        assertThat(result.data().city()).isEqualTo("杭州");
        assertThat(result.data().days()).hasSize(3);
        assertThat(result.data().days().get(0).date()).isEqualTo(DATE);
        assertThat(result.isDegraded()).isTrue();
        assertThat(result.provenance().degradeReason()).isEqualTo(ToolDegradeReason.NOT_CONFIGURED);
        assertThat(result.warnings()).isNotEmpty();
        verify(cache).put(
                eq("get_weather:杭州:2026-12-15:2026-12-17"),
                any(ToolResult.class),
                eq(ToolCacheTtl.WEATHER));
    }

    @Test
    @DisplayName("缓存命中时直接返回缓存结果且不重复写缓存")
    void cacheHitReturnsCachedResult() {
        WeatherForecast forecast = new WeatherForecast("杭州", List.of(), "缓存结果", List.of(), List.of());
        ToolResult<WeatherForecast> cached = ToolResult.ok(
                forecast, ToolProvenance.fresh("cache", Instant.now(), Instant.now().plusSeconds(60)));
        when(cache.get(anyString())).thenReturn(Optional.of(
                new ToolResultCache.CacheEntry(cached, Instant.now().plusSeconds(60))));

        ToolResult<WeatherForecast> result = tool.execute(new WeatherRequest("杭州", DATE, DATE));

        assertThat(result).isSameAs(cached);
        verify(cache, never()).put(anyString(), any(), any());
    }

    @Test
    @DisplayName("开始日期或结束日期为空时返回无有效日期区间")
    void missingDatesReturnNoDays() {
        when(cache.get(anyString())).thenReturn(Optional.empty());

        ToolResult<WeatherForecast> result = tool.execute(
                new WeatherRequest("杭州", null, DATE));

        assertThat(result.data().days()).isEmpty();
        assertThat(result.data().dressingAdvice()).isEqualTo("无有效日期区间");
    }

    @Test
    @DisplayName("降水概率和高温达到阈值时生成对应提示")
    void rainAndSevereWeatherGenerateWarnings() {
        when(cache.get(anyString())).thenReturn(Optional.empty());

        WeatherForecast rainy = tool.execute(
                new WeatherRequest("北京", LocalDate.of(2026, 12, 16), LocalDate.of(2026, 12, 16))).data();
        WeatherForecast hot = tool.execute(
                new WeatherRequest("上海", LocalDate.of(2027, 1, 22), LocalDate.of(2027, 1, 22))).data();

        assertThat(rainy.days()).singleElement()
                .satisfies(day -> assertThat(day.precipitationChance()).isGreaterThanOrEqualTo(60));
        assertThat(rainy.rainTips()).isNotEmpty();
        assertThat(hot.days()).singleElement()
                .satisfies(day -> assertThat(day.highTemperature()).isGreaterThanOrEqualTo(33));
        assertThat(hot.severeAlerts()).isNotEmpty();
        assertThat(hot.severeAlerts().get(0)).contains("气温极端");
    }

    @Test
    @DisplayName("不同温度区间覆盖四档穿衣建议")
    void allDressingAdviceBranchesAreCovered() {
        when(cache.get(anyString())).thenReturn(Optional.empty());

        assertThat(tool.execute(new WeatherRequest(
                "上海", LocalDate.of(2027, 1, 22), LocalDate.of(2027, 1, 22)))
                .data().dressingAdvice()).startsWith("天气炎热");
        assertThat(tool.execute(new WeatherRequest(
                "北京", LocalDate.of(2026, 12, 15), LocalDate.of(2026, 12, 15)))
                .data().dressingAdvice()).startsWith("温度舒适");
        assertThat(tool.execute(new WeatherRequest(
                "北京", LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 20)))
                .data().dressingAdvice()).startsWith("偏凉");
        assertThat(tool.execute(new WeatherRequest(
                "北京", LocalDate.of(2027, 1, 9), LocalDate.of(2027, 1, 9)))
                .data().dressingAdvice()).startsWith("较冷");
    }
}
