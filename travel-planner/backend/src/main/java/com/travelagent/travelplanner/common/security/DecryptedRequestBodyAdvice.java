package com.travelagent.travelplanner.common.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdvice;

/**
 * {@link DecryptRequestBody} 的解密实现：在请求体反序列化之前，把加密载荷
 * {@code "ENC(base64(iv||ct))"}（JSON 字符串形式）解密成普通 JSON，
 * 之后照常执行 Jackson 绑定与 Bean Validation（{@code @Valid}）。
 *
 * <p>明文请求（不以 {@code "ENC(} 开头的 JSON）原样透传，便于接口平滑迁移。
 * 传输载荷使用独立用途标签 {@value #TRANSPORT_LABEL} 的密钥，与配置文件、数据库字段隔离。
 * 服务端同时建议配合 {@link ContentIntegrityFilter} 做摘要校验。</p>
 */
@RestControllerAdvice
public class DecryptedRequestBodyAdvice implements RequestBodyAdvice {

    /** 传输载荷加解密用途标签。 */
    public static final String TRANSPORT_LABEL = "transport-v1";

    private static final String ENCRYPTED_STRING_PREFIX = "\"ENC(";

    private final String masterKey;
    private final ObjectMapper objectMapper;
    private final long maxBodyBytes;

    /**
     * 创建解密通知。
     *
     * @param masterKey 配置主密钥
     * @param objectMapper JSON 工具
     * @param maxBodyBytes 请求体读取上限（字节），超过即拒绝，与摘要过滤器共用同一配置项
     */
    @Autowired
    public DecryptedRequestBodyAdvice(
            @Value("${app.config.master-key:}") String masterKey,
            ObjectMapper objectMapper,
            @Value("${app.security.transport-integrity.max-body-bytes:"
                    + ContentIntegrityFilter.DEFAULT_MAX_BODY_BYTES + "}") long maxBodyBytes) {
        this.masterKey = masterKey;
        this.objectMapper = objectMapper;
        this.maxBodyBytes = maxBodyBytes > 0 ? maxBodyBytes : ContentIntegrityFilter.DEFAULT_MAX_BODY_BYTES;
    }

    /**
     * 兼容旧构造：使用默认请求体上限。
     *
     * @param masterKey 配置主密钥
     * @param objectMapper JSON 工具
     */
    public DecryptedRequestBodyAdvice(String masterKey, ObjectMapper objectMapper) {
        this(masterKey, objectMapper, ContentIntegrityFilter.DEFAULT_MAX_BODY_BYTES);
    }

    @Override
    public boolean supports(
            MethodParameter methodParameter,
            Type targetType,
            Class<? extends HttpMessageConverter<?>> converterType) {
        return methodParameter.hasParameterAnnotation(DecryptRequestBody.class)
                || methodParameter.hasMethodAnnotation(DecryptRequestBody.class);
    }

    @Override
    public HttpInputMessage beforeBodyRead(
            HttpInputMessage inputMessage,
            MethodParameter parameter,
            Type targetType,
            Class<? extends HttpMessageConverter<?>> converterType) throws IOException {
        long limit = Math.min(maxBodyBytes, Integer.MAX_VALUE - 1L);
        byte[] raw = inputMessage.getBody().readNBytes((int) limit + 1);
        if (raw.length > limit) {
            throw new BusinessException(ErrorCode.REQUEST_BODY_TOO_LARGE);
        }
        String text = new String(raw, StandardCharsets.UTF_8).trim();
        if (!text.startsWith(ENCRYPTED_STRING_PREFIX)) {
            return new DecryptedInputMessage(inputMessage.getHeaders(), raw);
        }
        String token;
        try {
            token = objectMapper.readValue(text, String.class);
        } catch (IOException exception) {
            throw new BusinessException(ErrorCode.PAYLOAD_DECRYPT_FAILED);
        }
        if (!ConfigCipher.isEncrypted(token.trim())) {
            throw new BusinessException(ErrorCode.PAYLOAD_DECRYPT_FAILED);
        }
        String plain;
        try {
            plain = ConfigCipher.decryptValue(masterKey, TRANSPORT_LABEL, token.trim());
        } catch (RuntimeException exception) {
            throw new BusinessException(ErrorCode.PAYLOAD_DECRYPT_FAILED);
        }
        return new DecryptedInputMessage(inputMessage.getHeaders(), plain.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public Object afterBodyRead(
            Object body,
            HttpInputMessage inputMessage,
            MethodParameter parameter,
            Type targetType,
            Class<? extends HttpMessageConverter<?>> converterType) {
        return body;
    }

    @Override
    public Object handleEmptyBody(
            Object body,
            HttpInputMessage inputMessage,
            MethodParameter parameter,
            Type targetType,
            Class<? extends HttpMessageConverter<?>> converterType) {
        return body;
    }

    private static final class DecryptedInputMessage implements HttpInputMessage {

        private final HttpHeaders headers;
        private final byte[] body;

        private DecryptedInputMessage(HttpHeaders headers, byte[] body) {
            this.headers = headers;
            this.body = body;
        }

        @Override
        public InputStream getBody() {
            return new ByteArrayInputStream(body);
        }

        @Override
        public HttpHeaders getHeaders() {
            return headers;
        }
    }
}
