package com.travelagent.travelplanner.agent.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.databind.JsonNode;
import com.travelagent.travelplanner.itinerary.domain.plan.BudgetBreakdown;
import com.travelagent.travelplanner.itinerary.domain.plan.IntensityLevel;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItem;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItemType;
import com.travelagent.travelplanner.itinerary.domain.plan.TripDayPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;

import org.springframework.stereotype.Component;

/**
 * agent 成稿（snake_case）到行程域模型（camelCase）的映射。
 *
 * <p>两套结构必须分开：agent 的 {@code days_count / segments / estimated_total} 是给
 * 规划页直接渲染的，而 {@code itineraries} 表与导出、改稿、版本比对全都基于
 * {@link TripItinerary}。这里只做"够用就停"的搬运——字段对不上就给空值，
 * 不做猜测，也不为了填满而编造内容。</p>
 *
 * <p>原始 JSON 另存快照（见 {@code itinerary_agent_payload}），所以这里丢掉的
 * 展示型字段不会造成信息损失。</p>
 */
@Component
public class AgentItineraryMapper {

    /** 时间文本的长度，{@code HH:mm} 恰好五位。 */
    private static final int TIME_TEXT_LENGTH = 5;

    /**
     * 把 agent 成稿转成行程域模型。
     *
     * @param source agent 返回的 itinerary 节点
     * @return 行程域模型；节点为空时返回 null
     */
    public TripItinerary toTripItinerary(JsonNode source) {
        if (source == null || source.isNull() || !source.isObject()) {
            return null;
        }
        List<TripDayPlan> days = readDays(source.get("days"));
        int travelers = Math.max(intOf(source, "people", intOf(source, "travelers", 1)), 1);
        int totalDays = Math.max(intOf(source, "days_count", days.size()), days.isEmpty() ? 0 : days.size());
        String startDate = days.isEmpty() ? null : days.get(0).date();
        List<String> destinations = readDestinations(source);
        BigDecimal total = money(source.get("estimated_total"));
        if (total.signum() == 0) {
            total = money(source.get("budget"));
        }
        BigDecimal perPerson = travelers > 0 && total.signum() > 0
                ? total.divide(BigDecimal.valueOf(travelers), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2);
        BudgetBreakdown budget = new BudgetBreakdown(
                BigDecimal.ZERO.setScale(2),
                BigDecimal.ZERO.setScale(2),
                BigDecimal.ZERO.setScale(2),
                BigDecimal.ZERO.setScale(2),
                BigDecimal.ZERO.setScale(2),
                total,
                perPerson,
                null,
                false,
                List.of());
        return new TripItinerary(
                textOf(source, "title"),
                textOf(source, "narrative"),
                startDate,
                totalDays,
                travelers,
                destinations,
                days,
                budget,
                List.of(),
                List.of());
    }

    /**
     * 逐天搬运，日期与城市缺失时保留空值而不臆造。
     *
     * @param node agent 的 days 节点
     * @return 每日行程
     */
    private List<TripDayPlan> readDays(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<TripDayPlan> days = new ArrayList<>(node.size());
        int index = 1;
        for (JsonNode day : node) {
            int dayNo = Math.max(intOf(day, "day", index), 1);
            days.add(new TripDayPlan(
                    dayNo,
                    textOf(day, "date"),
                    textOf(day, "city"),
                    null,
                    List.of(),
                    null,
                    IntensityLevel.BALANCED,
                    readItems(day.get("segments"), dayNo),
                    textOf(day, "label")));
            index++;
        }
        return List.copyOf(days);
    }

    /**
     * 把一天里的安排搬成明细项，时间不是 HH:mm 时留空。
     *
     * @param node agent 的 segments 节点
     * @param dayNo 天序号
     * @return 明细项
     */
    private List<ItineraryItem> readItems(JsonNode node, int dayNo) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<ItineraryItem> items = new ArrayList<>(node.size());
        int seq = 1;
        for (JsonNode segment : node) {
            String title = textOf(segment, "name");
            if (title == null || title.isBlank()) {
                title = textOf(segment, "title");
            }
            if (title == null || title.isBlank()) {
                seq++;
                continue;
            }
            items.add(new ItineraryItem(
                    0L,
                    dayNo,
                    seq,
                    typeOf(textOf(segment, "type")),
                    title,
                    timeOf(segment, "start"),
                    timeOf(segment, "end"),
                    textOf(segment, "address"),
                    money(segment.get("cost")),
                    false,
                    textOf(segment, "note")));
            seq++;
        }
        return List.copyOf(items);
    }

    /**
     * 目的地：优先数组，其次单个城市名。
     *
     * @param source agent 成稿
     * @return 目的地列表
     */
    private List<String> readDestinations(JsonNode source) {
        JsonNode node = source.get("destinations");
        if (node != null && node.isArray() && node.size() > 0) {
            List<String> list = new ArrayList<>(node.size());
            for (JsonNode item : node) {
                if (item.isTextual() && !item.asText().isBlank()) {
                    list.add(item.asText());
                }
            }
            return List.copyOf(list);
        }
        String single = textOf(source, "destination");
        return single == null || single.isBlank() ? List.of() : List.of(single);
    }

    /**
     * 类型文本到枚举，未知类型按"其他服务项"处理。
     *
     * @param type agent 的类型文本
     * @return 明细类型
     */
    private ItineraryItemType typeOf(String type) {
        if (type == null || type.isBlank()) {
            return ItineraryItemType.SERVICE;
        }
        String key = type.trim().toLowerCase(Locale.ROOT);
        if (key.contains("attraction") || key.contains("sight") || key.contains("scenic")) {
            return ItineraryItemType.ATTRACTION;
        }
        if (key.contains("meal") || key.contains("food") || key.contains("restaurant") || key.contains("dining")) {
            return ItineraryItemType.MEAL;
        }
        if (key.contains("transport") || key.contains("traffic") || key.contains("flight")
                || key.contains("train") || key.contains("bus") || key.contains("drive")) {
            return ItineraryItemType.TRANSPORT;
        }
        if (key.contains("hotel") || key.contains("stay") || key.contains("accommodation")) {
            return ItineraryItemType.HOTEL;
        }
        if (key.contains("rest") || key.contains("free") || key.contains("leisure")) {
            return ItineraryItemType.REST;
        }
        if (key.contains("shop")) {
            return ItineraryItemType.SHOPPING;
        }
        return ItineraryItemType.SERVICE;
    }

    /**
     * 只接受 {@code HH:mm} 形式的时间，其余（如"上午"）返回 null。
     *
     * @param node 明细节点
     * @param field 字段名
     * @return 时间文本
     */
    private String timeOf(JsonNode node, String field) {
        String text = textOf(node, field);
        if (text == null || text.length() != TIME_TEXT_LENGTH || text.charAt(2) != ':') {
            return null;
        }
        return text;
    }

    /**
     * 取文本字段，缺失或空串返回 null。
     *
     * @param node 节点
     * @param field 字段名
     * @return 文本
     */
    private String textOf(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.asText();
        return text == null || text.isBlank() ? null : text;
    }

    /**
     * 取整数字段。
     *
     * @param node 节点
     * @param field 字段名
     * @param fallback 缺省值
     * @return 整数
     */
    private int intOf(JsonNode node, String field, int fallback) {
        if (node == null) {
            return fallback;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return fallback;
        }
        if (value.isNumber()) {
            return value.asInt(fallback);
        }
        try {
            return Integer.parseInt(value.asText().trim());
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    /**
     * 取金额，缺失或非数字按 0 处理。
     *
     * @param node 金额节点
     * @return 金额
     */
    private BigDecimal money(JsonNode node) {
        if (node == null || node.isNull()) {
            return BigDecimal.ZERO.setScale(2);
        }
        if (node.isNumber()) {
            return node.decimalValue().setScale(2, RoundingMode.HALF_UP);
        }
        try {
            return new BigDecimal(node.asText().trim()).setScale(2, RoundingMode.HALF_UP);
        } catch (NumberFormatException exception) {
            return BigDecimal.ZERO.setScale(2);
        }
    }
}
