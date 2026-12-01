package com.travelagent.travelplanner.config;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 防止请求保护过滤器被 Boot 额外注册到 Servlet 链。 */
@Configuration
public class RequestProtectionFilterRegistration {

    /**
     * 关闭 Boot 对请求保护过滤器的自动注册。
     *
     * @param filter 过滤器
     * @return 已禁用的注册项
     */
    @Bean
    public FilterRegistrationBean<RequestProtectionFilter> disableAutoRegistration(
            RequestProtectionFilter filter) {
        FilterRegistrationBean<RequestProtectionFilter> registration =
                new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }
}
