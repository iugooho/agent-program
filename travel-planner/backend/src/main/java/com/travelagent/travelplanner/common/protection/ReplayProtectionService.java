package com.travelagent.travelplanner.common.protection;

import com.travelagent.travelplanner.config.RequestProtectionProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** 校验签名、时间窗和一次性 nonce。 */
@Component
public class ReplayProtectionService {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final Pattern SAFE_NONCE = Pattern.compile("[A-Za-z0-9._:-]{8,128}");

    private final RequestProtectionStore store;
    private final RequestProtectionProperties properties;
    private final Clock clock;

    /**
     * 创建生产时钟的校验服务。
     *
     * @param store nonce 存储
     * @param properties 防重放配置
     */
    @Autowired
    public ReplayProtectionService(
            RequestProtectionStore store, RequestProtectionProperties properties) {
        this(store, properties, Clock.systemUTC());
    }

    ReplayProtectionService(
            RequestProtectionStore store,
            RequestProtectionProperties properties,
            Clock clock) {
        this.store = store;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * 校验一次请求。
     *
     * @param method HTTP 方法
     * @param uri 请求 URI，包含查询参数
     * @param identity 调用方身份
     * @param timestamp 秒级 Unix 时间戳
     * @param nonce 一次性随机串
     * @param signature HMAC-SHA256 十六进制签名
     * @return true 表示校验通过
     */
    public boolean verify(
            String method,
            String uri,
            String identity,
            String timestamp,
            String nonce,
            String signature) {
        if (timestamp == null || nonce == null || signature == null
                || !SAFE_NONCE.matcher(nonce).matches()) {
            return false;
        }
        RequestProtectionProperties.Replay replay = properties.replay();
        if (replay.secret() == null || replay.secret().isBlank()) {
            throw new IllegalStateException("启用防重放时必须配置 app.security.replay.secret");
        }
        long epochSecond;
        try {
            epochSecond = Long.parseLong(timestamp);
        } catch (NumberFormatException exception) {
            return false;
        }
        Instant requestTime = Instant.ofEpochSecond(epochSecond);
        Duration skew = Duration.between(requestTime, clock.instant()).abs();
        if (skew.compareTo(replay.clockSkew()) > 0) {
            return false;
        }
        String canonical = method + "\n" + uri + "\n" + identity + "\n" + timestamp + "\n" + nonce;
        byte[] expected = hmac(canonical, replay.secret());
        byte[] supplied;
        try {
            supplied = HexFormat.of().parseHex(signature);
        } catch (IllegalArgumentException exception) {
            return false;
        }
        if (!MessageDigest.isEqual(expected, supplied)) {
            return false;
        }
        return store.consumeNonce(identity + ":" + nonce, replay.nonceTtl());
    }

    private byte[] hmac(String payload, String secret) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            return mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        } catch (Exception exception) {
            throw new IllegalStateException("HMAC-SHA256 初始化失败", exception);
        }
    }
}
