package com.travelagent.travelplanner.runtime.application;

import java.util.regex.Pattern;

import com.travelagent.travelplanner.runtime.api.ClientErrorRequest;
import com.travelagent.travelplanner.runtime.domain.ClientErrorReport;

/**
 * 浏览器错误的清洗：截断、脱敏、去掉控制字符。
 *
 * <p>前端的错误正文是「用户能控制的东西」：它可能是拼进 URL 的跳转地址、第三方脚本抛的
 * 原文，也可能是某个接口返回体里带出来的内容。直接落库和打日志有两个风险——把令牌写进
 * 日志（日志的访问面比数据库大得多），以及超长正文撑坏日志行。所以这里在入口处统一洗一遍，
 * 调用方不需要记得做。</p>
 *
 * <p>脱敏只做「确定不该留」的几类：查询串里的令牌类参数、Bearer 头、JWT 三段式、32 位以上
 * 的十六进制串。宁可比实际需要多洗一点，也不要漏一条 access_token 进日志。</p>
 */
public final class ClientErrorSanitizer {

    /** 查询串里的敏感参数，值整体打码。 */
    private static final Pattern QUERY_SECRET = Pattern.compile(
            "(?i)([?&](?:token|access_token|refresh_token|password|passwd|pwd|secret|api_key|apikey|key|code)=)[^&\\s#]+");

    /** Authorization 头原文。 */
    private static final Pattern BEARER = Pattern.compile("(?i)(bearer\\s+)[A-Za-z0-9._\\-]+");

    /** JWT：三段点分，前两段必然是 base64url。 */
    private static final Pattern JWT = Pattern.compile(
            "eyJ[A-Za-z0-9_\\-]{8,}\\.[A-Za-z0-9_\\-]{8,}\\.[A-Za-z0-9_\\-]*");

    /** 32 位以上十六进制串，多见于把哈希/会话标识拼进消息里的情况。 */
    private static final Pattern LONG_HEX = Pattern.compile("\\b[A-Fa-f0-9]{32,}\\b");

    /** 字段上限，与 {@link ClientErrorRequest} 的校验规则保持一致。 */
    private static final int KIND_MAX = 32;
    private static final int MESSAGE_MAX = 500;
    private static final int SOURCE_MAX = 1000;
    private static final int STACK_MAX = 4000;
    private static final int ROUTE_MAX = 200;
    private static final int CLIENT_TIME_MAX = 40;

    private ClientErrorSanitizer() {
    }

    /**
     * 把请求体洗成可直接落库的记录。
     *
     * @param request 前端上报的原始内容
     * @param userId 当前登录用户
     * @return 清洗后的记录
     */
    public static ClientErrorReport sanitize(ClientErrorRequest request, long userId) {
        return new ClientErrorReport(
                userId,
                cut(clean(request.kind()), KIND_MAX),
                cut(clean(request.message()), MESSAGE_MAX),
                cut(clean(request.source()), SOURCE_MAX),
                cut(clean(request.stack()), STACK_MAX),
                cut(clean(request.route()), ROUTE_MAX),
                positive(request.line()),
                positive(request.column()),
                cut(clean(request.clientTime()), CLIENT_TIME_MAX));
    }

    /**
     * 单个文本字段的清洗：先去控制字符，再脱敏。
     *
     * @param raw 原始文本，可为 null
     * @return 清洗后的文本，永不为 null
     */
    static String clean(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String text = raw.replace("\r\n", "\n").replace('\r', '\n');
        text = removeControlChars(text);
        text = QUERY_SECRET.matcher(text).replaceAll("$1***");
        text = BEARER.matcher(text).replaceAll("$1***");
        text = JWT.matcher(text).replaceAll("[jwt]");
        return LONG_HEX.matcher(text).replaceAll("[hash]");
    }

    /** 保留换行与制表符，其余控制字符一律去掉，避免日志被伪造的多行内容打乱。 */
    private static String removeControlChars(String text) {
        StringBuilder builder = new StringBuilder(text.length());
        for (int index = 0; index < text.length(); index++) {
            char ch = text.charAt(index);
            if (ch == '\n' || ch == '\t' || !Character.isISOControl(ch)) {
                builder.append(ch);
            }
        }
        return builder.toString();
    }

    private static String cut(String text, int limit) {
        return text.length() > limit ? text.substring(0, limit) : text;
    }

    private static Integer positive(Integer value) {
        return value != null && value > 0 ? value : null;
    }
}
