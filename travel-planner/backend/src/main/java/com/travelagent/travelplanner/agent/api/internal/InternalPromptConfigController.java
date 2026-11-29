package com.travelagent.travelplanner.agent.api.internal;

import com.travelagent.travelplanner.agent.application.PromptConfigService;
import com.travelagent.travelplanner.agent.application.PromptConfigService.PromptConfigView;
import com.travelagent.travelplanner.agent.application.PromptConfigService.PromptPublishCommand;
import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;

import io.swagger.v3.oas.annotations.Hidden;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Prompt 配置的内部入口：读当前生效版本、发布新版本。
 *
 * <p>走 {@code /internal/**} 而不是 {@code /api/v1}：这是运维动作，不该出现在前端契约里，
 * 也不该被普通登录用户调到。鉴权由 {@code InternalTokenFilter} 的共享令牌负责。</p>
 *
 * <p>发布即新版本：不提供"改某一版"的接口，历史版本只读。要回滚就重新发布旧内容，
 * 而不是把 {@code is_active} 改回去——留痕比省一次插入重要。</p>
 */
@RestController
@RequestMapping("/internal/v1/prompts")
@Validated
@Hidden
public class InternalPromptConfigController {

    private final PromptConfigService promptConfigService;

    /**
     * 构造控制器。
     *
     * @param promptConfigService Prompt 配置服务
     */
    public InternalPromptConfigController(PromptConfigService promptConfigService) {
        this.promptConfigService = promptConfigService;
    }

    /**
     * 读某键当前生效的 Prompt。
     *
     * @param configKey Prompt 键，例如 writer.system
     * @param style 风格标签，缺省 default
     * @return 生效版本
     */
    @GetMapping("/{configKey}")
    public ApiResponse<PromptConfigView> active(
            @PathVariable @NotBlank @Size(max = 64) String configKey,
            @RequestParam(required = false) String style) {
        return promptConfigService.active(configKey, style)
                .map(ApiResponse::ok)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND,
                        "Prompt 未配置: " + configKey));
    }

    /**
     * 发布新版本，旧版本自动停用。
     *
     * @param configKey Prompt 键
     * @param command 发布内容
     * @return 新版本
     */
    @PutMapping("/{configKey}")
    public ApiResponse<PromptConfigView> publish(
            @PathVariable @NotBlank @Size(max = 64) String configKey,
            @RequestBody PromptPublishCommand command) {
        return ApiResponse.ok(promptConfigService.publish(configKey, command));
    }
}
