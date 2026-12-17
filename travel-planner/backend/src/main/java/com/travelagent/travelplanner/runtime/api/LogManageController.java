package com.travelagent.travelplanner.runtime.api;

import java.time.LocalDateTime;

import com.travelagent.travelplanner.admin.api.AdminPageResponse;
import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.runtime.application.LogManageService;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.ClientErrorLog;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.LogOverview;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.LoginLog;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.SuspiciousIp;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 日志管理的只读接口：登录日志与错误日志。
 *
 * <p>企业后台的「日志管理」把四类日志收在一个入口下，其中操作日志与运行日志各有自己的历史接口，
 * 这里是登录与错误两类——它们查的不是日志文件，而是 {@code auth_security_event} 与
 * {@code client_errors} 两张业务表。</p>
 *
 * <p>权限统一用 {@code runtime.log.read}：能看运行事件的人就是为了排障，没必要再拆一个点。</p>
 */
@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "日志管理", description = "登录日志与前端错误日志查询")
public class LogManageController {

    private final LogManageService service;

    /**
     * 构造控制器。
     *
     * @param service 台账查询服务
     */
    public LogManageController(LogManageService service) {
        this.service = service;
    }

    /**
     * 分页查询登录日志。
     *
     * @param eventType 事件类型，如 LOGIN、LOGIN_FAILED
     * @param keyword 关键字，匹配账号、IP、描述
     * @param from 起始时间
     * @param to 结束时间
     * @param page 页码，从 1 开始
     * @param size 每页条数，上限 100
     * @return 分页结果
     */
    @GetMapping("/login-logs")
    @PreAuthorize("hasAuthority('runtime.log.read')")
    @Operation(summary = "查询登录日志", description = "登录成功、登录失败、人机验证失败、改密、注销等账号安全事件")
    public ApiResponse<AdminPageResponse<LoginLog>>
            loginLogs(
                    @Parameter(description = "事件类型") @RequestParam(required = false) String eventType,
                    @Parameter(description = "账号 / IP / 描述关键字") @RequestParam(required = false) String keyword,
                    @Parameter(description = "起始时间")
                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
                    LocalDateTime from,
                    @Parameter(description = "结束时间")
                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
                    LocalDateTime to,
                    @RequestParam(defaultValue = "1") int page,
                    @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(AdminPageResponse.of(
                service.pageLoginLogs(eventType, keyword, from, to, page, size), item -> item));
    }

    /**
     * 分页查询前端错误日志。
     *
     * @param kind 错误类型，如 error、unhandledrejection
     * @param keyword 关键字，匹配摘要、路由、脚本地址
     * @param from 起始时间
     * @param to 结束时间
     * @param page 页码，从 1 开始
     * @param size 每页条数，上限 100
     * @return 分页结果
     */
    @GetMapping("/client-errors")
    @PreAuthorize("hasAuthority('runtime.log.read')")
    @Operation(summary = "查询前端错误日志", description = "浏览器运行时错误，正文已截断脱敏")
    public ApiResponse<AdminPageResponse<ClientErrorLog>>
            clientErrors(
                    @Parameter(description = "错误类型") @RequestParam(required = false) String kind,
                    @Parameter(description = "摘要 / 路由 / 脚本地址关键字") @RequestParam(required = false)
                    String keyword,
                    @Parameter(description = "起始时间")
                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
                    LocalDateTime from,
                    @Parameter(description = "结束时间")
                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
                    LocalDateTime to,
                    @RequestParam(defaultValue = "1") int page,
                    @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(AdminPageResponse.of(
                service.pageClientErrors(kind, keyword, from, to, page, size), item -> item));
    }

    /**
     * 日志概览：四类日志的总量与今日增量、近七天趋势、可疑登录来源。
     *
     * <p>一次请求给齐概览页要的全部数字，避免前端并发四个接口后各自空转。</p>
     *
     * @return 概览
     */
    @GetMapping("/log-overview")
    @PreAuthorize("hasAuthority('runtime.log.read')")
    @Operation(summary = "日志概览", description = "四类日志总量与今日增量、近七天趋势、一小时内失败达阈值的可疑 IP")
    public ApiResponse<LogOverview> overview() {
        return ApiResponse.ok(service.overview());
    }

    /**
     * 可疑登录来源：窗口内失败次数达到阈值的 IP。
     *
     * @param hours 回看小时数，默认 1，夹在 1～168
     * @param threshold 失败次数阈值，默认 3，夹在 2～50
     * @return 可疑 IP 列表
     */
    @GetMapping("/suspicious-logins")
    @PreAuthorize("hasAuthority('runtime.log.read')")
    @Operation(summary = "可疑登录来源", description = "按 IP 聚合失败类登录事件，达到阈值即视为可疑")
    public ApiResponse<java.util.List<SuspiciousIp>> suspiciousLogins(
            @Parameter(description = "回看小时数") @RequestParam(defaultValue = "1") int hours,
            @Parameter(description = "失败次数阈值") @RequestParam(defaultValue = "3") int threshold) {
        return ApiResponse.ok(service.suspectLogin(hours, threshold));
    }
}

