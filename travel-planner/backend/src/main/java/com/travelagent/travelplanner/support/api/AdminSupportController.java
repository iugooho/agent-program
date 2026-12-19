package com.travelagent.travelplanner.support.api;

import java.util.List;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUserProvider;
import com.travelagent.travelplanner.support.application.SupportChatService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 后台客服工作台接口。
 *
 * <p>权限用 {@code admin.support.access}（V43 从 admin.console.access 里拆出来）：
 * 进后台仍要总闸 {@code admin.console.access}，但"只能处理咨询、看不到话术配置"的客服角色
 * 现在只给这两个码就够，不必顺带拿到运营配置的读写能力。</p>
 */
@RestController
@RequestMapping("/api/v1/admin/support")
@PreAuthorize("hasAuthority('admin.support.access')")
@Tag(name = "客服工作台", description = "后台查看与处理用户咨询会话")
public class AdminSupportController {

    private final SupportChatService supportChatService;
    private final AuthenticatedUserProvider authenticatedUserProvider;

    /**
     * 构造控制器。
     *
     * @param supportChatService 客服服务
     * @param authenticatedUserProvider 当前登录管理员
     */
    public AdminSupportController(
            SupportChatService supportChatService,
            AuthenticatedUserProvider authenticatedUserProvider) {
        this.supportChatService = supportChatService;
        this.authenticatedUserProvider = authenticatedUserProvider;
    }

    /**
     * 会话列表。
     *
     * @param status 状态筛选，OPEN / CLOSED，留空为全部
     * @param page 页码
     * @param size 每页条数
     * @return 一页会话
     */
    @GetMapping("/conversations")
    @Operation(summary = "客服会话列表", description = "按最后消息时间倒序，未读与会话状态一并返回")
    public ApiResponse<SupportConversationPage> conversations(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(supportChatService.page(status, page, size));
    }

    /**
     * 管理员视角拉会话历史。
     *
     * @param id 会话主键
     * @param afterId 增量游标
     * @param limit 条数
     * @return 消息列表
     */
    @GetMapping("/conversations/{id}/messages")
    @Operation(summary = "管理员拉取会话消息")
    public ApiResponse<List<SupportMessageView>> messages(
            @PathVariable long id,
            @RequestParam(required = false) Long afterId,
            @RequestParam(defaultValue = "50") int limit) {
        long adminId = authenticatedUserProvider.require().id();
        return ApiResponse.ok(supportChatService.messages(id, afterId, limit, adminId, true));
    }

    /**
     * 标记管理员侧已读。
     *
     * @param id 会话主键
     * @return 空响应
     */
    @PostMapping("/conversations/{id}/read")
    @Operation(summary = "标记会话已读（管理员侧）")
    public ApiResponse<Void> read(@PathVariable long id) {
        long adminId = authenticatedUserProvider.require().id();
        supportChatService.markRead(id, adminId, true);
        return ApiResponse.ok(null);
    }

    /**
     * 接管会话。
     *
     * @param id 会话主键
     * @return 更新后的会话
     */
    @PostMapping("/conversations/{id}/claim")
    @Operation(summary = "接管会话", description = "接管后 assigneeId 记为自己；回复消息时会自动接管，这个接口用于显式抢占")
    public ApiResponse<SupportConversationView> claim(@PathVariable long id) {
        return ApiResponse.ok(supportChatService.claim(id, authenticatedUserProvider.require().id()));
    }

    /**
     * 退出接待，会话保持进行中。
     *
     * @param id 会话主键
     * @return 更新后的会话
     */
    @PostMapping("/conversations/{id}/release")
    @Operation(summary = "退出接待", description = "把自己的接待权交回，会话仍是进行中，可再次接入；不会结束会话")
    public ApiResponse<SupportConversationView> release(@PathVariable long id) {
        return ApiResponse.ok(supportChatService.release(id, authenticatedUserProvider.require().id()));
    }

    /**
     * 结束会话。
     *
     * @param id 会话主键
     * @return 更新后的会话
     */
    @PostMapping("/conversations/{id}/close")
    @Operation(summary = "结束会话", description = "结束后用户再发消息需要重新发起咨询")
    public ApiResponse<SupportConversationView> close(@PathVariable long id) {
        return ApiResponse.ok(supportChatService.close(id, authenticatedUserProvider.require().id()));
    }
}
