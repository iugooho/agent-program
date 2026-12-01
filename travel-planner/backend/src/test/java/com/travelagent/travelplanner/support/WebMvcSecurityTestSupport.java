package com.travelagent.travelplanner.support;

import com.travelagent.travelplanner.auth.application.TokenService;
import com.travelagent.travelplanner.auth.domain.SessionRevocationStore;
import com.travelagent.travelplanner.common.protection.ReplayProtectionService;
import com.travelagent.travelplanner.common.protection.RequestProtectionStore;
import com.travelagent.travelplanner.common.online.OnlineUserTracker;
import com.travelagent.travelplanner.config.HandlerAnnotationResolver;
import com.travelagent.travelplanner.config.RequestProtectionProperties;
import com.travelagent.travelplanner.rbac.application.RbacAuthorizationCache;
import com.travelagent.travelplanner.rbac.domain.RbacRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 为 Web MVC 切片测试提供安全过滤器所需的协作者替身。 */
public abstract class WebMvcSecurityTestSupport {

    @MockitoBean
    protected TokenService tokenService;

    @MockitoBean
    protected SessionRevocationStore sessionRevocationStore;

    @MockitoBean
    protected OnlineUserTracker onlineUserTracker;

    @MockitoBean
    protected RbacRepository rbacRepository;

    @MockitoBean
    protected RbacAuthorizationCache rbacAuthorizationCache;

    @MockitoBean
    protected HandlerAnnotationResolver handlerAnnotationResolver;

    @MockitoBean
    protected RequestProtectionStore requestProtectionStore;

    @MockitoBean
    protected RequestProtectionProperties requestProtectionProperties;

    @MockitoBean
    protected ReplayProtectionService replayProtectionService;
}
