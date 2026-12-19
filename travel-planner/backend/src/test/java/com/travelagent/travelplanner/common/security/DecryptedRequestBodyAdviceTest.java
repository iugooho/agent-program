package com.travelagent.travelplanner.common.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 参数解密注解与通知测试：解密后再绑定、再执行 Bean Validation。 */
class DecryptedRequestBodyAdviceTest {

    private static final String MASTER = "0123456789abcdef0123456789abcdef";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 测试用 DTO。 */
    record DemoTrip(@NotBlank String name) {
    }

    @RestController
    static class DemoController {

        @PostMapping("/api/v1/demo/secure")
        Map<String, String> secure(@Valid @RequestBody @DecryptRequestBody DemoTrip trip) {
            return Map.of("name", trip.name());
        }

        @PostMapping("/api/v1/demo/plain")
        Map<String, String> plain(@RequestBody DemoTrip trip) {
            return Map.of("name", trip.name());
        }
    }

    private String encryptedBody(String json) {
        String token = ConfigCipher.encryptValue(MASTER, DecryptedRequestBodyAdvice.TRANSPORT_LABEL, json);
        return "\"" + token + "\"";
    }

    private MockMvc mockMvc() {
        return MockMvcBuilders.standaloneSetup(new DemoController())
                .setControllerAdvice(new DecryptedRequestBodyAdvice(MASTER, MAPPER))
                .build();
    }

    @Test
    void encryptedBodyIsDecryptedThenBoundAndValidated() throws Exception {
        String body = encryptedBody("{\"name\":\"西湖一日游\"}");
        mockMvc().perform(post("/api/v1/demo/secure")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("西湖一日游"));
    }

    @Test
    void validationStillAppliesAfterDecryption() throws Exception {
        String body = encryptedBody("{\"name\":\"\"}");
        mockMvc().perform(post("/api/v1/demo/secure")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    @Test
    void plainJsonPassesThroughAnnotatedEndpoint() throws Exception {
        mockMvc().perform(post("/api/v1/demo/secure")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"plain\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("plain"));
    }

    @Test
    void supportsOnlyAnnotatedParameters() throws Exception {
        Method secure = DemoController.class.getDeclaredMethod("secure", DemoTrip.class);
        Method plain = DemoController.class.getDeclaredMethod("plain", DemoTrip.class);
        DecryptedRequestBodyAdvice advice = new DecryptedRequestBodyAdvice(MASTER, MAPPER);
        assertTrue(advice.supports(
                new MethodParameter(secure, 0), DemoTrip.class, MappingJackson2HttpMessageConverter.class));
        assertFalse(advice.supports(
                new MethodParameter(plain, 0), DemoTrip.class, MappingJackson2HttpMessageConverter.class));
    }

    @Test
    void wrongKeyThrowsBusinessException() throws Exception {
        DecryptedRequestBodyAdvice other = new DecryptedRequestBodyAdvice(
                "ffffffffffffffffffffffffffffffff", MAPPER);
        String token = ConfigCipher.encryptValue(MASTER, DecryptedRequestBodyAdvice.TRANSPORT_LABEL, "{\"name\":\"a\"}");
        byte[] body = ("\"" + token + "\"").getBytes(StandardCharsets.UTF_8);
        HttpInputMessage message = new MockHttpInputMessage(new ByteArrayInputStream(body));
        Method secure = DemoController.class.getDeclaredMethod("secure", DemoTrip.class);
        MethodParameter parameter = new MethodParameter(secure, 0);
        assertThrows(BusinessException.class, () -> other.beforeBodyRead(
                message, parameter, DemoTrip.class, MappingJackson2HttpMessageConverter.class));
    }

    @Test
    void malformedEncryptedBodyThrowsBusinessException() throws Exception {
        DecryptedRequestBodyAdvice advice = new DecryptedRequestBodyAdvice(MASTER, MAPPER);
        byte[] body = "\"ENC(not-valid-base64)\"".getBytes(StandardCharsets.UTF_8);
        HttpInputMessage message = new MockHttpInputMessage(new ByteArrayInputStream(body));
        Method secure = DemoController.class.getDeclaredMethod("secure", DemoTrip.class);
        MethodParameter parameter = new MethodParameter(secure, 0);
        assertThrows(BusinessException.class, () -> advice.beforeBodyRead(
                message, parameter, DemoTrip.class, MappingJackson2HttpMessageConverter.class));
    }

    @Test
    void decryptedBodyIsPlainJson() throws Exception {
        DecryptedRequestBodyAdvice advice = new DecryptedRequestBodyAdvice(MASTER, MAPPER);
        String raw = encryptedBody("{\"name\":\"x\"}");
        HttpInputMessage message = new MockHttpInputMessage(new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8)));
        Method secure = DemoController.class.getDeclaredMethod("secure", DemoTrip.class);
        MethodParameter parameter = new MethodParameter(secure, 0);
        HttpInputMessage result = advice.beforeBodyRead(
                message, parameter, DemoTrip.class, MappingJackson2HttpMessageConverter.class);
        InputStream stream = result.getBody();
        String text = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        assertEquals("{\"name\":\"x\"}", text);
    }

    @Test
    void oversizedBodyIsRejectedBeforeDecryption() throws Exception {
        DecryptedRequestBodyAdvice advice = new DecryptedRequestBodyAdvice(MASTER, MAPPER, 8);
        byte[] body = "\"ENC(not-valid-base64)\"".getBytes(StandardCharsets.UTF_8);
        HttpInputMessage message = new MockHttpInputMessage(new ByteArrayInputStream(body));
        Method secure = DemoController.class.getDeclaredMethod("secure", DemoTrip.class);
        MethodParameter parameter = new MethodParameter(secure, 0);
        BusinessException exception = assertThrows(BusinessException.class,
                () -> advice.beforeBodyRead(
                        message, parameter, DemoTrip.class, MappingJackson2HttpMessageConverter.class));
        assertEquals(ErrorCode.REQUEST_BODY_TOO_LARGE, exception.errorCode());
    }
}
