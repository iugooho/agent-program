package com.travelagent.travelplanner.common.security;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 出站地址白名单策略（SSRF 防护）。
 *
 * <p>项目当前所有出站调用（高德地图、智能体事件流、Embedding 服务）的目标地址都来自配置，
 * 没有用户可控的 URL 参数；本类作为统一出口校验，任何未来接收用户 URL 的调用在发请求前
 * 必须先经过 {@link #requireSafeHttpUrl(String, boolean)}：</p>
 * <ul>
 *   <li>仅允许 http/https；</li>
 *   <li>拒绝带 userinfo 的 URL（{@code http://a@host} 这类绕过）；</li>
 *   <li>拒绝 localhost、*.localhost、*.local、云元数据主机名；</li>
 *   <li>字面 IP 拒绝回环、私网、链路本地（169.254.x.x 含云元数据）、未指定、组播、
 *       IPv6 唯一本地 fc00::/7、CGNAT 100.64.0.0/10、基准测试段 198.18.0.0/15。</li>
 * </ul>
 * <p>域名解析后的连接期校验（防 DNS rebinding）需在 HTTP 客户端实现层做，本类在测试与文档里注明。</p>
 */
public final class OutboundUrlPolicy {

    private static final Pattern IPV4 =
            Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");

    /** 十进制/八进制/十六进制的单段整数（如 2130706433、0x7f000001、0177），同样当作 IP 字面量拦截。 */
    private static final Pattern NUMERIC_LABEL =
            Pattern.compile("^(0[xX][0-9a-fA-F]+|[0-9]+)$");

    private static final String[] BLOCKED_HOST_SUFFIXES = {".localhost", ".local", ".internal"};

    private static final String[] BLOCKED_HOSTS = {"localhost", "metadata.google.internal"};

    private OutboundUrlPolicy() {
    }

    /**
     * 校验出站地址，禁止回环与私网。
     *
     * @param raw 原始 URL
     * @return 校验通过的 URI
     */
    public static URI requireSafeHttpUrl(String raw) {
        return requireSafeHttpUrl(raw, false);
    }

    /**
     * 校验出站地址。
     *
     * @param raw 原始 URL
     * @param allowLoopback 是否允许回环地址（例如本机自建的 Embedding 服务）
     * @return 校验通过的 URI
     */
    public static URI requireSafeHttpUrl(String raw, boolean allowLoopback) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "出站地址不能为空");
        }
        URI uri;
        try {
            uri = URI.create(raw.trim());
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "出站地址格式不合法");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "出站地址仅允许 http/https");
        }
        if (uri.getUserInfo() != null && !uri.getUserInfo().isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "出站地址不允许携带用户信息");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "出站地址缺少主机名");
        }
        String lower = host.toLowerCase(Locale.ROOT);
        while (lower.endsWith(".")) {
            lower = lower.substring(0, lower.length() - 1);
        }
        for (String blockedHost : BLOCKED_HOSTS) {
            if (lower.equals(blockedHost)) {
                throw blocked();
            }
        }
        for (String suffix : BLOCKED_HOST_SUFFIXES) {
            if (lower.endsWith(suffix)) {
                throw blocked();
            }
        }
        if (isLoopbackName(lower) && !allowLoopback) {
            throw blocked();
        }
        if (isLiteralAddress(lower)) {
            checkLiteralAddress(lower, allowLoopback);
        } else if (isNumericHostEncoding(lower)) {
            throw blocked();
        } else if (!allowLoopback && lower.equals("localhost")) {
            throw blocked();
        }
        return uri;
    }

    private static boolean isLoopbackName(String host) {
        return "localhost".equals(host) || "127.0.0.1".equals(host) || "[::1]".equals(host) || "::1".equals(host);
    }

    private static boolean isLiteralAddress(String host) {
        return IPV4.matcher(host).matches() || host.startsWith("[") || host.contains(":");
    }

    /**
     * 判断主机名是否为非标准数字 IP 编码（全十进制整数、十六进制、八进制或混合段）。
     * 这类写法会被部分 HTTP 客户端/操作系统当作 IP 解析（如 2130706433、0x7f000001、0177.0.0.1），
     * 必须按 IP 字面量处理，不能只靠四段点分十进制正则。
     */
    private static boolean isNumericHostEncoding(String host) {
        String[] labels = host.split("\\.", -1);
        for (String label : labels) {
            if (!NUMERIC_LABEL.matcher(label).matches()) {
                return false;
            }
        }
        return labels.length > 0;
    }

    private static void checkLiteralAddress(String host, boolean allowLoopback) {
        String literal = host.startsWith("[") && host.endsWith("]")
                ? host.substring(1, host.length() - 1)
                : host;
        InetAddress address;
        try {
            address = InetAddress.getByName(literal);
        } catch (UnknownHostException exception) {
            throw blocked();
        }
        if (address.isLoopbackAddress()) {
            if (!allowLoopback) {
                throw blocked();
            }
            return;
        }
        if (address.isAnyLocalAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()
                || isExtraBlockedRange(address.getAddress())) {
            throw blocked();
        }
    }

    private static boolean isExtraBlockedRange(byte[] bytes) {
        if (bytes.length == 4) {
            int first = bytes[0] & 0xFF;
            int second = bytes[1] & 0xFF;
            boolean cgnat = first == 100 && second >= 64 && second <= 127;
            boolean benchmark = first == 198 && (second == 18 || second == 19);
            boolean thisNetwork = first == 0;
            return cgnat || benchmark || thisNetwork;
        }
        if (bytes.length == 16) {
            int first = bytes[0] & 0xFF;
            return (first & 0xFE) == 0xFC;
        }
        return false;
    }

    private static BusinessException blocked() {
        return new BusinessException(ErrorCode.PARAM_INVALID, "出站地址被安全策略禁止");
    }
}
