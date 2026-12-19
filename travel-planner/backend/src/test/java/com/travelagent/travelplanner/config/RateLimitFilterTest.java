package com.travelagent.travelplanner.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.auth.application.RateLimitService;
import com.travelagent.travelplanner.auth.config.AuthProperties;
import com.travelagent.travelplanner.auth.domain.CounterStore;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

/** 限流过滤器：路径归一化后仍按 API 前缀限流，并按归一化路径选择认证接口额度。 */
class RateLimitFilterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final List<String> recordedKeys = new ArrayList<>();

    private final CounterStore counterStore = new CounterStore() {
        private long counter;

        @Override
        public long increment(String key, Duration ttl) {
            recordedKeys.add(key);
            return ++counter;
        }

        @Override
        public long get(String key) {
            return counter;
        }

        @Override
        public void delete(String key) {
            counter = 0;
        }
    };

    private RateLimitFilter filter(int generalPerMinute, int authPerMinute, int captchaPerMinute) {
        AuthProperties properties = new AuthProperties(
                null, null, null, null, null,
                new AuthProperties.RateLimit(
                        true, false, generalPerMinute, authPerMinute, captchaPerMinute));
        StaticListableBeanFactory beans = new StaticListableBeanFactory(Map.of(
                "rateLimitService", new RateLimitService(counterStore)));
        StaticListableBeanFactory meterBeans = new StaticListableBeanFactory(Map.of(
                "meterRegistry", new SimpleMeterRegistry()));
        return new RateLimitFilter(
                beans.getBeanProvider(RateLimitService.class),
                properties,
                objectMapper,
                meterBeans.getBeanProvider(MeterRegistry.class));
    }

    @Test
    @DisplayName("百分号编码、矩阵参数与重复斜杠的 API 路径仍走认证额度并被限流")
    void disguisedApiPathsAreStillRateLimited() throws Exception {
        RateLimitFilter filter = filter(0, 1, 0);
        List<String> variants = List.of(
                "/api;x=1/v1/auth/login",
                "/%61pi/v1/auth/login",
                "//api/v1/auth/login");

        for (int index = 0; index < variants.size(); index++) {
            String uri = variants.get(index);
            MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();

            filter.doFilter(request, response, chain);

            if (index == 0) {
                assertThat(chain.getRequest()).as(uri).isNotNull();
            } else {
                assertThat(response.getStatus()).as(uri).isEqualTo(429);
                assertThat(chain.getRequest()).as(uri).isNull();
            }
        }
        assertThat(recordedKeys).hasSize(variants.size())
                .allMatch(key -> key.startsWith("rate:auth:"));
    }
}
