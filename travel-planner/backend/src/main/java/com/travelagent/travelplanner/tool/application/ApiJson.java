package com.travelagent.travelplanner.tool.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 内部 JSON 序列化助手，供工具调用记录与证据落库使用。
 *
 * <p>单独抽出来是为了隔离 {@link ObjectMapper} 的构造开销：工具调用频率高，
 * 不值得每次都 new 一个。序列化失败不抛给调用方，退回 {@code toString()}。</p>
 */
final class ApiJson {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .findAndRegisterModules()
            .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private ApiJson() {
    }

    /**
     * 把对象写成 JSON 文本。
     *
     * @param value 待序列化对象
     * @return JSON 文本，失败时为 {@code toString()} 结果
     */
    static String write(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            return String.valueOf(value);
        }
    }

    /**
     * 读取 JSON 文本到指定类型。
     *
     * @param text JSON 文本
     * @param type 目标类型
     * @param <T> 目标类型
     * @return 反序列化结果
     * @throws JsonProcessingException 文本非法时抛出
     */
    static <T> T read(String text, Class<T> type) throws JsonProcessingException {
        return MAPPER.readValue(text, type);
    }

    /**
     * 读取 JSON 文本，失败时返回 null 而不是抛受检异常。
     *
     * <p>用于"读不出来就降级"的场景，例如把库里存的入参还原成对象给前端看，
     * 历史脏数据不应该让整个接口 500。</p>
     *
     * @param text JSON 文本
     * @return 反序列化结果，失败为 null
     */
    static Object readOrNull(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readValue(text, Object.class);
        } catch (JsonProcessingException ex) {
            return null;
        }
    }
}
