package com.travelagent.travelplanner.itinerary.domain.plan;

import java.util.Map;

/**
 * 单条行程编辑操作，由智能体提案、由行程引擎校验执行。
 *
 * @param operation 操作类别
 * @param dayNo 目标天序号
 * @param itemId 目标明细主键或天内序号
 * @param target 目标名称，例如景点名、酒店名
 * @param targetPosition 目标位置，用于顺序调整
 * @param payload 扩展参数，例如天数、预算金额
 */
public record ItineraryPatch(
        ItineraryPatchOperation operation,
        Integer dayNo,
        Long itemId,
        String target,
        Integer targetPosition,
        Map<String, Object> payload) {

    /**
     * 紧凑构造，保证扩展参数非空。
     */
    public ItineraryPatch {
        payload = payload == null ? Map.of() : Map.copyOf(payload);
    }

    /**
     * 读取整型扩展参数。
     *
     * @param key 参数名
     * @return 参数值，缺失或类型不符时返回 null
     */
    public Integer intPayload(String key) {
        Object value = payload.get(key);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Integer.valueOf(text.trim());
            } catch (NumberFormatException exception) {
                return null;
            }
        }
        return null;
    }

    /**
     * 读取十进制扩展参数。
     *
     * @param key 参数名
     * @return 参数值，缺失或类型不符时返回 null
     */
    public java.math.BigDecimal decimalPayload(String key) {
        Object value = payload.get(key);
        if (value instanceof Number number) {
            return new java.math.BigDecimal(number.toString());
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return new java.math.BigDecimal(text.trim());
            } catch (NumberFormatException exception) {
                return null;
            }
        }
        return null;
    }

    /**
     * 读取文本扩展参数。
     *
     * @param key 参数名
     * @return 参数值，缺失时返回 null
     */
    public String textPayload(String key) {
        Object value = payload.get(key);
        return value == null ? null : String.valueOf(value);
    }
}
