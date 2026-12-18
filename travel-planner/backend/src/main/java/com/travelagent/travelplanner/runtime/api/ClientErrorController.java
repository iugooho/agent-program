package com.travelagent.travelplanner.runtime.api;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUserProvider;
import com.travelagent.travelplanner.runtime.application.ClientErrorService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 客户端日志接口：收浏览器运行时错误。
 *
 * <p>未登录页面产生的错误不在这里收：登录页、注册页的报错多半是浏览器扩展或网络问题，
 * 而且那时还没有用户身份，收上来既定位不到人，也会把真正的用户问题淹掉。</p>
 *
 * <p>脱敏与截断放在 {@code ClientErrorService} 里做，接口本身不判断内容，避免以后多个
 * 上报入口各写一套规则。</p>
 */
@RestController
@RequestMapping("/api/v1/client-errors")
@Tag(name = "客户端日志", description = "浏览器运行时错误上报")
public class ClientErrorController {

    private final ClientErrorService clientErrorService;
    private final AuthenticatedUserProvider authenticatedUserProvider;

    /**
     * 构造控制器。
     *
     * @param clientErrorService 错误落库服务
     * @param authenticatedUserProvider 当前登录用户
     */
    public ClientErrorController(
            ClientErrorService clientErrorService,
            AuthenticatedUserProvider authenticatedUserProvider) {
        this.clientErrorService = clientErrorService;
        this.authenticatedUserProvider = authenticatedUserProvider;
    }

    /**
     * 上报一条浏览器运行时错误。
     *
     * <p>无论是否落库（被限流、内容为空）都返回成功：前端拿到失败会重试，
     * 而错误上报重试只会让错误风暴更糟。</p>
     *
     * @param request 错误内容
     * @return 空响应
     */
    @PostMapping
    @Operation(summary = "上报浏览器运行时错误", description = "仅接收已登录页面产生的错误，正文会截断并脱敏")
    public ApiResponse<Void> report(@Valid @RequestBody ClientErrorRequest request) {
        long userId = authenticatedUserProvider.require().id();
        clientErrorService.record(userId, request);
        return ApiResponse.ok(null);
    }
}
