package com.travelagent.travelplanner.runtime.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

/**
 * 运行事件标识的统一生成规则。
 *
 * <p>Python agent_core 的每个事件信封都带单调 {@code seq}（EventSink 分配，run 内唯一），
 * 因此事件唯一标识稳定取 {@code runId:seq}：同一轮里连续两次调用 {@code get_city_weather}
 * 会得到不同 eventId，不再像旧唯一键 {@code (run_id, agent_name, round)} 那样互相吞掉；
 * 而同一帧被重复投递时 eventId 相同，由数据库唯一索引幂等挡掉。</p>
 */
public final class RuntimeEventIds {

    private RuntimeEventIds() {
    }

    /**
     * 取事件信封里的 seq，兼容数字与字符串。
     *
     * @param event 事件载荷
     * @return seq，取不到为 0
     */
    public static long seqOf(Map<String, Object> event) {
        if (event == null) {
            return 0L;
        }
        Object value = event.get("seq");
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value == null) {
            return 0L;
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    /**
     * 计算事件唯一标识。
     *
     * @param runId run 标识
     * @param event 事件载荷
     * @return eventId；无法稳定生成时返回 null（唯一索引允许多个 NULL，宁可不去重也不丢事件）
     */
    public static String eventId(String runId, Map<String, Object> event) {
        Object explicit = event == null ? null : event.get("event_id");
        if (explicit != null && !String.valueOf(explicit).isBlank()) {
            return String.valueOf(explicit);
        }
        long seq = seqOf(event);
        if (runId != null && !runId.isBlank() && seq > 0) {
            return runId + ":" + seq;
        }
        if (runId == null || runId.isBlank()) {
            return null;
        }
        // 极端兜底：上游没给 seq 时用内容指纹，保证同一帧重复投递仍能幂等，
        // 但不同调用内容不同、指纹不同，不会再被旧键吞掉。
        String fingerprint = String.join("|",
                text(event.get("agent")),
                text(event.get("round")),
                text(event.get("status")),
                text(event.get("ms")),
                text(event.get("reason")));
        return runId + ":" + sha256Short(fingerprint);
    }

    /**
     * 安全转字符串。
     *
     * @param value 原值
     * @return 文本，null 转空串
     */
    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /**
     * 算 sha256 前 16 位十六进制，与工具日志指纹口径一致。
     *
     * @param input 原文
     * @return 16 位指纹
     */
    private static String sha256Short(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(32);
            for (byte b : hash) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.substring(0, 16);
        } catch (java.security.NoSuchAlgorithmException ex) {
            return Integer.toHexString(input.hashCode());
        }
    }
}
