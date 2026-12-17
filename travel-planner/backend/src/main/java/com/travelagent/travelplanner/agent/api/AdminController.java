package com.travelagent.travelplanner.agent.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.travelagent.travelplanner.agent.application.AdminStatsService;
import com.travelagent.travelplanner.agent.application.ProductLineService;
import com.travelagent.travelplanner.agent.application.ProductLineService.ProductLineCommand;
import com.travelagent.travelplanner.agent.application.ProductLineService.ProductLineStatusCommand;
import com.travelagent.travelplanner.agent.application.ProductLineService.ProductLineView;
import com.travelagent.travelplanner.agent.application.PromptConfigService;
import com.travelagent.travelplanner.agent.application.PromptConfigService.PromptConfigView;
import com.travelagent.travelplanner.agent.application.PromptConfigService.PromptPublishCommand;
import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 运营后台接口：运行统计 + 话术风格配置。
 *
 * <p>与 {@code /internal/**} 的区别：这里的调用者是后台页面，走正常登录态；
 * internal 那几个是运维脚本的入口，靠共享令牌。两边都读同一份数据，不各写一套。</p>
 *
 * <p>统计口径贴着数据源：runs 表里真有几条就算几条，没有就回空数组，
 * 页面自己显示"还没有数据"，绝不拿假曲线糊住。</p>
 */
@RestController
@RequestMapping("/api/v1/admin")
@Validated
@Tag(name = "运营后台", description = "运行统计与话术风格配置")
public class AdminController {

    private final AdminStatsService adminStatsService;

    private final PromptConfigService promptConfigService;

    private final ProductLineService productLineService;

    /**
     * 构造控制器。
     *
     * @param adminStatsService 运行统计服务
     * @param promptConfigService 话术配置服务
     * @param productLineService 线路库服务
     */
    public AdminController(AdminStatsService adminStatsService, PromptConfigService promptConfigService,
            ProductLineService productLineService) {
        this.adminStatsService = adminStatsService;
        this.promptConfigService = promptConfigService;
        this.productLineService = productLineService;
    }

    /**
     * 运行统计：总量、完成率、平均耗时、最近几天曲线、热门需求。
     *
     * @return 统计快照
     */
    @GetMapping("/stats")
    @PreAuthorize("hasAuthority('admin.dashboard.access')")
    @Operation(summary = "运行统计", description = "数据来自 run 台账，没有数据时返回空曲线")
    public ApiResponse<JsonNode> stats() {
        return ApiResponse.ok(adminStatsService.stats());
    }

    /**
     * 列出当前生效的话术配置。
     *
     * @return 生效版本列表
     */
    @GetMapping("/prompts")
    @PreAuthorize("hasAuthority('admin.prompt.read')")
    @Operation(summary = "话术配置列表", description = "只列当前生效的版本，历史版本留在库里可查")
    public ApiResponse<java.util.List<PromptConfigView>> prompts() {
        return ApiResponse.ok(promptConfigService.listActive());
    }

    /**
     * 读某话术键当前生效的版本。
     *
     * @param configKey 话术键，例如 writer.system
     * @param style 风格标签，缺省 default
     * @return 生效版本
     */
    @GetMapping("/prompts/{configKey}")
    @PreAuthorize("hasAuthority('admin.prompt.read')")
    @Operation(summary = "读取话术配置", description = "按风格标签取当前生效的一版")
    public ApiResponse<PromptConfigView> prompt(
            @PathVariable @NotBlank @Size(max = 64) String configKey,
            @RequestParam(required = false) String style) {
        return promptConfigService.active(configKey, style)
                .map(ApiResponse::ok)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND,
                        "这个话术键还没配过: " + configKey));
    }

    /**
     * 发布新一版话术：旧版自动停用，历史版本保留可查。
     *
     * @param configKey 话术键
     * @param command 新内容与审计信息
     * @return 新版本
     */
    @PutMapping("/prompts/{configKey}")
    @PreAuthorize("hasAuthority('admin.prompt.write')")
    @Operation(summary = "发布话术配置", description = "发布即新版本，旧版停用但留痕")
    public ApiResponse<PromptConfigView> publishPrompt(
            @PathVariable @NotBlank @Size(max = 64) String configKey,
            @RequestBody PromptPublishCommand command) {
        return ApiResponse.ok(promptConfigService.publish(configKey, command));
    }

    /**
     * 线路库列表。
     *
     * @param status 状态过滤：draft / online / offline，空则全部
     * @return 线路列表
     */
    @GetMapping("/product-lines")
    @PreAuthorize("hasAuthority('admin.productline.read')")
    @Operation(summary = "线路库列表", description = "按更新时间倒序，可按上架状态过滤")
    public ApiResponse<java.util.List<ProductLineView>> productLines(
            @RequestParam(required = false) String status) {
        return ApiResponse.ok(productLineService.list(status));
    }

    /**
     * 新建线路（草稿）。
     *
     * @param command 线路内容
     * @return 新建后的线路
     */
    @PostMapping("/product-lines")
    @PreAuthorize("hasAuthority('admin.productline.write')")
    @Operation(summary = "新建线路", description = "新建一律为草稿，上架要再点一次")
    public ApiResponse<ProductLineView> createProductLine(@RequestBody ProductLineCommand command) {
        return ApiResponse.ok(productLineService.create(command));
    }

    /**
     * 修改线路的展示内容。
     *
     * @param id 线路主键
     * @param command 新内容
     * @return 修改后的线路
     */
    @PutMapping("/product-lines/{id}")
    @PreAuthorize("hasAuthority('admin.productline.write')")
    @Operation(summary = "修改线路", description = "已上架的线路改完仍做一次上架校验")
    public ApiResponse<ProductLineView> updateProductLine(
            @PathVariable Long id,
            @RequestBody ProductLineCommand command) {
        return ApiResponse.ok(productLineService.update(id, command));
    }

    /**
     * 上架 / 下架。
     *
     * @param id 线路主键
     * @param command 目标状态与审计信息
     * @return 变更后的线路
     */
    @PutMapping("/product-lines/{id}/status")
    @PreAuthorize("hasAuthority('admin.productline.write')")
    @Operation(summary = "上架或下架", description = "上架前校验名称、城市、天数、价格齐全")
    public ApiResponse<ProductLineView> changeProductLineStatus(
            @PathVariable Long id,
            @RequestBody ProductLineStatusCommand command) {
        return ApiResponse.ok(productLineService.changeStatus(id,
                command == null ? "" : command.status(),
                command == null ? "" : command.operator(),
                command == null ? "" : command.auditLog()));
    }
}
