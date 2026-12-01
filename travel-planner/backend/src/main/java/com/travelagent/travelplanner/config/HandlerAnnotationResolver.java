package com.travelagent.travelplanner.config;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerExecutionChain;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** 在 Servlet 过滤器中判断目标 Controller 方法是否带指定注解。 */
@Component
public class HandlerAnnotationResolver {

    private final ObjectProvider<RequestMappingHandlerMapping> handlerMappings;

    /**
     * 创建解析器。
     *
     * @param handlerMappings MVC 请求映射，延迟获取以避免过滤器初始化顺序问题
     */
    public HandlerAnnotationResolver(
            @Qualifier("requestMappingHandlerMapping")
            ObjectProvider<RequestMappingHandlerMapping> handlerMappings) {
        this.handlerMappings = handlerMappings;
    }

    /**
     * 查找当前请求的目标 Controller 方法。
     *
     * @param request HTTP 请求
     * @return 目标方法
     */
    public Optional<HandlerMethod> handlerMethod(HttpServletRequest request) {
        try {
            HandlerExecutionChain chain = handlerMappings.getObject().getHandler(request);
            if (chain == null || !(chain.getHandler() instanceof HandlerMethod handlerMethod)) {
                return Optional.empty();
            }
            return Optional.of(handlerMethod);
        } catch (Exception exception) {
            throw new IllegalStateException("无法解析当前请求的 Controller 方法", exception);
        }
    }
}
