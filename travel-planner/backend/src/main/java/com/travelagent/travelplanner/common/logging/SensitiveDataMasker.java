package com.travelagent.travelplanner.common.logging;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 日志脱敏工具。
 *
 * <p>Agent 的链路日志会把模型输入输出、工具入参、异常原因原样落库，
 * 里面经常夹着手机号、身份证、邮箱、Bearer token 和 API key。
 * 这些一旦写进日志表就等于泄露（日志还会被导出、被运维查看），
 * 所以所有「写进 trace / runtime event」的文本都先过一遍这里。</p>
 *
 * <p>策略是「保留可辨识的头尾、抹掉中间」：既能用来排查问题
 * （看到 138****8000 就知道是同一个人），又不足以还原原始值。
 * 正则只覆盖常见格式，不做穷举——漏掉的格式由调用方在源头控制别写日志。</p>
 */
public final class SensitiveDataMasker {

    /** 中国大陆手机号：11 位，1 开头，第二位 3~9。 */
    private static final Pattern PHONE = Pattern.compile("(?<!\\d)(1[3-9]\\d)\\d{4}(\\d{4})(?!\\d)");

    /** 18 位身份证：保留前 6 位（地区码）与后 4 位。 */
    private static final Pattern ID_CARD =
            Pattern.compile("(?<!\\d)(\\d{6})\\d{8}(\\d{3}[0-9Xx])(?!\\d)");

    /** 银行卡：16~19 位纯数字，保留前 4 后 4。 */
    private static final Pattern BANK_CARD =
            Pattern.compile("(?<!\\d)(\\d{4})\\d{8,11}(\\d{4})(?!\\d)");

    /** 邮箱：保留首字符与域名，中间打码。 */
    private static final Pattern EMAIL =
            Pattern.compile("([A-Za-z0-9._%+-])[A-Za-z0-9._%+-]*@([A-Za-z0-9.-]+\\.[A-Za-z]{2,})");

    /** Bearer / Basic 认证头。 */
    private static final Pattern AUTH_HEADER =
            Pattern.compile("(?i)\\b(bearer|basic)\\s+([A-Za-z0-9._\\-+/=]{8,})");

    /**
     * 常见厂商的 API key：OpenAI 的 sk-、Tavily 的 tvly-、JWT 三段式、飞书 t-/u- 开头。
     */
    private static final Pattern API_KEY = Pattern.compile(
            "(?i)\\b(sk-[A-Za-z0-9_\\-]{6})[A-Za-z0-9_\\-]{4,}"
                    + "|\\b(tvly-[A-Za-z0-9]{4})[A-Za-z0-9_\\-]{4,}"
                    + "|\\b(eyJ[A-Za-z0-9_\\-]{6})[A-Za-z0-9_.\\-]{10,}");

    /** JSON 里的密码 / 密钥字段：只保留字段名，值整体替换。 */
    private static final Pattern SECRET_FIELD = Pattern.compile(
            "(?i)\"(password|passwd|pwd|secret|token|api[_-]?key|access[_-]?key)\"\\s*:\\s*\"[^\"]*\"");
    private static final String SECRET_FIELD_MASK = "\"$1\":\"***\"";

    /**
     * 键值对形式的凭据：{@code password=xxx}、{@code token: xxx}。
     *
     * <p>Agent 的工具入参和异常原因经常是 {@code args=password=xxx email=yyy} 这种拼接串，
     * 不是 JSON，{@link #SECRET_FIELD} 一条都盖不到，于是明文密码直接落进日志表。
     * 值部分遇到空白、逗号、分号、引号、括号就截断，避免把后面正常的日志字段一起吃掉。</p>
     */
    private static final Pattern SECRET_PAIR = Pattern.compile(
            "(?i)\\b(password|passwd|pwd|secret|token|api[_-]?key|access[_-]?key)"
                    + "\\s*[=:]\\s*([^\\s,;&\"'\\]}]+)");
    private static final String SECRET_PAIR_MASK = "$1=***";

    private SensitiveDataMasker() {
    }

    /**
     * 对一段文本脱敏。
     *
     * @param text 原始文本，可为 null
     * @return 脱敏后的文本；入参为 null 时返回 null，保持调用方原有的 null 语义
     */
    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = text;
        result = AUTH_HEADER.matcher(result).replaceAll("$1 ***");
        result = API_KEY.matcher(result).replaceAll("$1***");
        result = SECRET_FIELD.matcher(result).replaceAll(SECRET_FIELD_MASK);
        // JSON 形式在上一行已变成 "password":"***"，引号挡住下面这条的 =/: 匹配，不会二次处理
        result = SECRET_PAIR.matcher(result).replaceAll(SECRET_PAIR_MASK);
        result = EMAIL.matcher(result).replaceAll("$1***@$2");
        result = PHONE.matcher(result).replaceAll("$1****$2");
        // 身份证必须在银行卡之前：18 位纯数字既像身份证也像卡号，
        // 按身份证规则（前 6 后 4）打码信息量更少，也符合用户预期
        result = ID_CARD.matcher(result).replaceAll("$1********$2");
        result = BANK_CARD.matcher(result).replaceAll("$1********$2");
        return result;
    }

    /**
     * 只保留前若干字符，其余用省略号代替，用于把超长的模型输出压进日志列。
     *
     * @param text      原始文本
     * @param maxLength 保留的最大字符数
     * @return 截断后的文本
     */
    public static String truncate(String text, int maxLength) {
        if (text == null || text.length() <= maxLength) {
            return text;
        }
        return text.substring(0, Math.max(maxLength, 0)) + "…";
    }

    /**
     * 把 Map 形式的键值对拼成可读日志串并对每一项脱敏，避免调用方自己拼字符串时漏掉某个字段。
     *
     * @param pairs 交替出现的 key / value
     * @return 脱敏后的拼接串
     */
    public static String maskPairs(String... pairs) {
        if (pairs == null || pairs.length == 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(pairs[i]).append('=').append(mask(pairs[i + 1]));
        }
        return sb.toString();
    }

    /**
     * 判断一段文本里是否含有疑似敏感信息，供测试与自检使用。
     *
     * @param text 待检查文本
     * @return true 表示仍能匹配到手机号 / 身份证 / 密钥等模式
     */
    public static boolean containsSensitive(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        return PHONE.matcher(text).find()
                || ID_CARD.matcher(text).find()
                || EMAIL.matcher(text).find()
                || AUTH_HEADER.matcher(text).find()
                || API_KEY.matcher(text).find();
    }

    /**
     * 单独脱敏手机号，供需要分列存储手机号的场景使用。
     *
     * @param phone 手机号
     * @return 138****8000 形式
     */
    public static String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) {
            return phone;
        }
        Matcher matcher = PHONE.matcher(phone);
        return matcher.find() ? matcher.replaceAll("$1****$2") : phone;
    }
}
