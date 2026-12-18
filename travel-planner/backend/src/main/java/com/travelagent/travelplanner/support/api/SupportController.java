package com.travelagent.travelplanner.support.api;

import java.util.List;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUserProvider;
import com.travelagent.travelplanner.support.application.SupportChatService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户侧客服接口：拿会话、拉历史、标已读。
 *
 * <p>发消息不走这里，走 STOMP 的 {@code /app/support.send}。这些接口只保证「打开面板时能看到完整历史」，
 * 断线重连后靠 {@code afterId} 补齐缺的那几条。</p>
 */
@RestController
@RequestMapping("/api/v1/support")
@Tag(name = "在线客服", description = "用户与管理员之间的实时会话")
public class SupportController {

    private final SupportChatService supportChatService;
    private final AuthenticatedUserProvider authenticatedUserProvider;

    /**
     * 构造控制器。
     *
     * @param supportChatService 客服服务
     * @param authenticatedUserProvider 当前登录用户
     */
    public SupportController(
            SupportChatService supportChatService,
            AuthenticatedUserProvider authenticatedUserProvider) {
        this.supportChatService = supportChatService;
        this.authenticatedUserProvider = authenticatedUserProvider;
    }

    /**
     * 取当前用户进行中的会话，没有就新建一个。
     *
     * @return 会话摘要
     */
    @GetMapping("/conversation")
    @Operation(summary = "取我的客服会话", description = "没有进行中的会话时自动新建；打开即视为已读")
    public ApiResponse<SupportConversationView> conversation() {
        return ApiResponse.ok(supportChatService.openForUser(authenticatedUserProvider.require().id()));
    }

    /**
     * 拉会话历史。
     *
     * @param id 会话主键
     * @param afterId 增量游标，只返回此 id 之后的消息
     * @param limit 条数，默认 50
     * @return 消息列表
     */
    @GetMapping("/conversations/{id}/messages")
    @Operation(summary = "拉取客服消息", description = "按 id 递增返回；断线重连时传 afterId 只补漏掉的消息")
    public ApiResponse<List<SupportMessageView>> messages(
            @PathVariable long id,
            @RequestParam(required = false) Long afterId,
            @RequestParam(defaultValue = "50") int limit) {
        long userId = authenticatedUserProvider.require().id();
        return ApiResponse.ok(supportChatService.messages(id, afterId, limit, userId, false));
    }

    /**
     * 标记用户侧已读。
     *
     * @param id 会话主键
     * @return 空响应
     */
    @PostMapping("/conversations/{id}/read")
    @Operation(summary = "标记客服会话已读")
    public ApiResponse<Void> read(@PathVariable long id) {
        long userId = authenticatedUserProvider.require().id();
        supportChatService.markRead(id, userId, false);
        return ApiResponse.ok(null);
    }
}
