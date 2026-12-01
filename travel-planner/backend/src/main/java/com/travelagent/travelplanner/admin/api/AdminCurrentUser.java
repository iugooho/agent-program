package com.travelagent.travelplanner.admin.api;

import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUser;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import org.springframework.security.core.Authentication;

/** 从 Spring Security 上下文中取出当前后台操作人。 */
final class AdminCurrentUser {

    private AdminCurrentUser() {
    }

    /**
     * 取当前操作人，未认证时抛 401。
     *
     * @param authentication Spring Security 认证信息
     * @return 已认证用户
     */
    static AuthenticatedUser require(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new BusinessException(ErrorCode.UNAUTHENTICATED);
        }
        return user;
    }
}
