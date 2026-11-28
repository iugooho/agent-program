package com.travelagent.travelplanner.itinerary.infrastructure.tool;

import com.travelagent.travelplanner.itinerary.application.TravelDataGateway;
import com.travelagent.travelplanner.itinerary.application.TravelDataGateway.AttractionFact;
import com.travelagent.travelplanner.itinerary.application.TravelDataGateway.WeatherFact;
import com.travelagent.travelplanner.itinerary.domain.ToolEvidence;
import com.travelagent.travelplanner.itinerary.domain.TripRequest;
import com.travelagent.travelplanner.tool.application.ToolInvocationContext;
import com.travelagent.travelplanner.tool.application.ToolInvocationService;
import com.travelagent.travelplanner.domain.tool.ToolNames;
import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.domain.tool.dto.AttractionSearchRequest;
import com.travelagent.travelplanner.domain.tool.dto.AttractionSummary;
import com.travelagent.travelplanner.domain.tool.dto.WeatherRequest;
import com.travelagent.travelplanner.domain.tool.dto.WeatherForecast;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 行程规划侧的数据获取入口。
 *
 * <p>第一版直接调高德/和风客户端，好处是简单，坏处是行程生成这件"业务操作"
 * 没有留下任何工具调用痕迹：{@code tool_calls} 与 {@code source_evidences} 都是空的，
 * {@code /api/v1/trips/{tripId}/sources} 永远返回 0 条。而需求文档要求
 * "tool_calls 与 source_evidences 与业务操作同事务提交，保证可审计"。</p>
 *
 * <p>现在改成经由 {@link ToolInvocationService}：工具层负责超时、重试、熔断、降级与落库，
 * 这里只做"工具结果 → 行程事实"的翻译。工具不可用时工具层会自己返回降级结果，
 * 所以这里仍然保留演示数据兜底，保证行程一定能生成。</p>
 */
@Component
public class ExternalTravelDataService implements TravelDataGateway {

    private static final Logger log = LoggerFactory.getLogger(ExternalTravelDataService.class);
    private static final Map<String, List<String>> DEMO_ATTRACTIONS = demoAttractions();

    /** 工具调用记录写入失败不应影响行程生成，工具层已 catch，这里只留注释说明。 */
    private final ToolInvocationService invocationService;

    /**
     * 创建旅行数据服务。
     *
     * @param invocationService 工具调用服务，负责执行工具并落库
     */
    public ExternalTravelDataService(ToolInvocationService invocationService) {
        this.invocationService = invocationService;
    }

    @Override
    public TravelContext collect(TripRequest request) {
        return collect(null, request);
    }

    /**
     * 收集行程事实，并把工具调用记录绑定到行程主键。
     *
     * <p>行程主键在保存后才存在，所以规划阶段先用 {@code null} 收集，
     * 保存时再调用 {@link ToolInvocationService#relinkCallsToTrip}
     * 把本次调用记录与证据挂到行程上——两个写操作在同一个事务里完成。</p>
     *
     * @param userId 当前用户主键，可为空（内部调用时可空，但落库需要）
     * @param request 旅行需求
     * @return 规范化事实
     */
    @Override
    public TravelContext collect(Long userId, TripRequest request) {
        List<AttractionFact> attractions = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<ToolEvidence> evidences = new ArrayList<>();
        List<Long> toolCallIds = new ArrayList<>();

        for (String city : request.destinations()) {
            ToolCallOutcome<List<AttractionSummary>> outcome = searchAttractions(userId, city, warnings);
            if (outcome.toolCallId() != null) {
                toolCallIds.add(outcome.toolCallId());
            }
            for (AttractionSummary summary : outcome.data()) {
                attractions.add(toFact(summary));
            }
            if (!outcome.data().isEmpty()) {
                evidences.add(new ToolEvidence(
                        outcome.sourceName() == null ? "景点数据" : outcome.sourceName(),
                        city + "景点 " + outcome.data().size() + " 条",
                        Instant.now()));
            }
        }
        if (attractions.isEmpty()) {
            String city = request.destinations().get(0);
            attractions.addAll(demoAttractions(city));
            warnings.add("未取得景点信息，已使用演示数据");
        }

        List<WeatherFact> weather = List.of();
        String firstCity = request.destinations().get(0);
        ToolCallOutcome<WeatherForecast> weatherOutcome =
                queryWeather(userId, firstCity, request.startDate(), warnings);
        if (weatherOutcome.toolCallId() != null) {
            toolCallIds.add(weatherOutcome.toolCallId());
        }
        if (weatherOutcome.data() != null && weatherOutcome.data().days() != null
                && !weatherOutcome.data().days().isEmpty()) {
            weather = toFacts(weatherOutcome.data());
            evidences.add(new ToolEvidence(
                    weatherOutcome.sourceName() == null ? "天气数据" : weatherOutcome.sourceName(),
                    firstCity + "天气 " + weather.size() + " 天",
                    Instant.now()));
        } else {
            warnings.add("未取得实时天气，行程中的天气提醒暂不可用");
        }
        if (request.startDate().isAfter(java.time.LocalDate.now().plusDays(7))) {
            warnings.add("出行日期超出未来七天天气预报范围，请在临近出行时复查天气");
        }
        return new TravelContext(List.copyOf(attractions), weather, List.copyOf(evidences),
                List.copyOf(warnings), List.copyOf(toolCallIds));
    }

    private ToolCallOutcome<List<AttractionSummary>> searchAttractions(
            Long userId, String city, List<String> warnings) {
        long ownerId = userId == null ? 0L : userId;
        ToolInvocationContext context =
                ToolInvocationContext.ofUser(ownerId, ToolNames.SEARCH_ATTRACTIONS);
        try {
            ToolResult<List<AttractionSummary>> result =
                    invocationService.invoke(context, new AttractionSearchRequest(city, null, List.of(), null, 20));
            if (result.warnings() != null) {
                warnings.addAll(result.warnings());
            }
            List<AttractionSummary> data = result.data() == null ? List.of() : result.data();
            return new ToolCallOutcome<>(data, context.toolCallId(), sourceNameOf(result));
        } catch (RuntimeException exception) {
            log.warn("景点工具调用失败 city={} cause={}", city, exception.getMessage());
            warnings.add(city + "景点查询失败，已使用演示数据");
            return new ToolCallOutcome<>(List.of(), context.toolCallId(), null);
        }
    }

    private ToolCallOutcome<WeatherForecast> queryWeather(
            Long userId, String city, java.time.LocalDate startDate, List<String> warnings) {
        long ownerId = userId == null ? 0L : userId;
        ToolInvocationContext context = ToolInvocationContext.ofUser(ownerId, ToolNames.GET_WEATHER);
        java.time.LocalDate endDate = startDate.plusDays(6);
        try {
            ToolResult<WeatherForecast> result =
                    invocationService.invoke(context, new WeatherRequest(city, startDate, endDate));
            if (result.warnings() != null) {
                warnings.addAll(result.warnings());
            }
            return new ToolCallOutcome<>(result.data(), context.toolCallId(), sourceNameOf(result));
        } catch (RuntimeException exception) {
            log.warn("天气工具调用失败 city={} cause={}", city, exception.getMessage());
            return new ToolCallOutcome<>(null, context.toolCallId(), null);
        }
    }

    private static String sourceNameOf(ToolResult<?> result) {
        if (result == null || result.provenance() == null) {
            return null;
        }
        return result.provenance().sourceName();
    }

    private static AttractionFact toFact(AttractionSummary summary) {
        BigDecimal cost = summary.ticketPrice() == null ? BigDecimal.ZERO : summary.ticketPrice();
        String address = summary.address() == null || summary.address().isBlank()
                ? summary.city() : summary.address();
        return new AttractionFact(summary.city(), summary.name(), summary.category(), address, cost);
    }

    private static List<WeatherFact> toFacts(WeatherForecast forecast) {
        List<WeatherFact> facts = new ArrayList<>(forecast.days().size());
        for (var day : forecast.days()) {
            facts.add(new WeatherFact(
                    day.date(),
                    day.summary() == null ? "" : day.summary(),
                    day.temperatureRange() == null ? "" : day.temperatureRange(),
                    day.outdoorFriendly()));
        }
        return List.copyOf(facts);
    }

    private List<AttractionFact> demoAttractions(String city) {
        List<String> names = DEMO_ATTRACTIONS.getOrDefault(city,
                List.of("城市地标", "城市博物馆", "老城区", "城市公园"));
        List<AttractionFact> result = new ArrayList<>();
        for (int index = 0; index < names.size(); index++) {
            result.add(new AttractionFact(city, names.get(index), "景点", city,
                    BigDecimal.valueOf(40L + index * 20L)));
        }
        return List.copyOf(result);
    }

    private static Map<String, List<String>> demoAttractions() {
        Map<String, List<String>> values = new LinkedHashMap<>();
        values.put("杭州", List.of("西湖", "灵隐寺", "西溪国家湿地公园", "河坊街", "浙江省博物馆"));
        values.put("北京", List.of("故宫博物院", "天坛公园", "颐和园", "中国国家博物馆", "什刹海"));
        values.put("上海", List.of("外滩", "上海博物馆", "豫园", "武康路", "上海科技馆"));
        values.put("成都", List.of("成都大熊猫繁育研究基地", "武侯祠", "宽窄巷子", "杜甫草堂", "人民公园"));
        values.put("西安", List.of("秦始皇帝陵博物院", "西安城墙", "陕西历史博物馆", "大雁塔", "大唐不夜城"));
        values.put("三亚", List.of("亚龙湾", "蜈支洲岛", "天涯海角", "南山文化旅游区", "鹿回头风景区"));
        values.put("丽江", List.of("丽江古城", "玉龙雪山", "束河古镇", "黑龙潭公园", "白沙古镇"));
        return Map.copyOf(values);
    }

    /** 一次工具调用的结果快照，附带调用主键便于后续挂到行程上。 */
    private record ToolCallOutcome<T>(T data, Long toolCallId, String sourceName) {
    }
}
