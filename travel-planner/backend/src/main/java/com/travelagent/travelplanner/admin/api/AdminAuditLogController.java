package com.travelagent.travelplanner.admin.api;

import com.travelagent.travelplanner.admin.application.AdminAuditService;
import com.travelagent.travelplanner.admin.domain.AdminModels.AuditLog;
import com.travelagent.travelplanner.api.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 后台操作日志查询、概览与报表导出接口。 */
@RestController
@RequestMapping("/api/v1/admin/audit-logs")
@Tag(name = "后台审计日志", description = "管理员全量操作留痕查询、统计与导出")
public class AdminAuditLogController {

    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final AdminAuditService adminAuditService;

    /**
     * 创建审计日志控制器。
     *
     * @param adminAuditService 操作日志服务
     */
    public AdminAuditLogController(AdminAuditService adminAuditService) {
        this.adminAuditService = adminAuditService;
    }

    /**
     * 分页查询操作日志。
     *
     * @param actor 操作人账号关键字
     * @param action 动作关键字
     * @param path 请求路径关键字
     * @param targetType 目标类型
     * @param statusCode HTTP 状态码
     * @param from 起始时间
     * @param to 结束时间
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 日志分页结果
     */
    @GetMapping
    @PreAuthorize("hasAuthority('admin.audit.read')")
    @Operation(summary = "查询操作日志", description = "需要 admin.audit.read 权限；只记录后台写操作")
    public ApiResponse<AdminPageResponse<AdminAuditLogResponse>> list(
            @Parameter(description = "操作人账号关键字") @RequestParam(required = false) String actor,
            @Parameter(description = "动作关键字，如 PUT、审核") @RequestParam(required = false) String action,
            @Parameter(description = "请求路径关键字") @RequestParam(required = false) String path,
            @Parameter(description = "目标类型，如 USER、REVIEW") @RequestParam(required = false) String targetType,
            @Parameter(description = "HTTP 状态码") @RequestParam(required = false) Integer statusCode,
            @Parameter(description = "起始时间")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @Parameter(description = "结束时间")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(AdminPageResponse.of(
                adminAuditService.page(actor, action, path, targetType, statusCode, from, to, page, size),
                AdminAuditLogResponse::from));
    }

    /**
     * 读取单条日志详情。
     *
     * @param id 日志主键
     * @return 日志详情
     */
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('admin.audit.read')")
    @Operation(summary = "查询操作日志详情", description = "需要 admin.audit.read 权限")
    public ApiResponse<AdminAuditLogResponse> detail(@PathVariable long id) {
        return ApiResponse.ok(AdminAuditLogResponse.from(adminAuditService.getById(id)));
    }

    /**
     * 统计当前筛选条件下的审计概览。
     *
     * @param actor 操作人账号关键字
     * @param action 动作关键字
     * @param path 请求路径关键字
     * @param targetType 目标类型
     * @param statusCode HTTP 状态码
     * @param from 起始时间
     * @param to 结束时间
     * @return 概览统计
     */
    @GetMapping("/overview")
    @PreAuthorize("hasAuthority('admin.audit.read')")
    @Operation(summary = "审计概览统计", description = "按当前筛选条件汇总成功、4xx、5xx 与操作人数")
    public ApiResponse<AdminAuditOverviewResponse> overview(
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String path,
            @RequestParam(required = false) String targetType,
            @RequestParam(required = false) Integer statusCode,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to) {
        return ApiResponse.ok(AdminAuditOverviewResponse.from(
                adminAuditService.overview(actor, action, path, targetType, statusCode, from, to)));
    }

    /**
     * 按当前筛选条件导出 CSV 报表。
     *
     * @param actor 操作人账号关键字
     * @param action 动作关键字
     * @param path 请求路径关键字
     * @param targetType 目标类型
     * @param statusCode HTTP 状态码
     * @param from 起始时间
     * @param to 结束时间
     * @return CSV 文件
     * @throws IOException 写出响应失败
     */
    @GetMapping("/export")
    @PreAuthorize("hasAuthority('admin.audit.read')")
    @Operation(summary = "导出审计日志 CSV", description = "最多导出 5000 条，字段与列表一致")
    public ResponseEntity<byte[]> export(
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String path,
            @RequestParam(required = false) String targetType,
            @RequestParam(required = false) Integer statusCode,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to)
            throws IOException {
        List<AuditLog> logs = adminAuditService.export(actor, action, path, targetType, statusCode, from, to);
        String fileName = "audit-logs-" + LocalDateTime.now().format(FILE_TIME) + ".csv";
        byte[] body = buildCsv(logs);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(body);
    }

    private static byte[] buildCsv(List<AuditLog> logs) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try (PrintWriter writer = new PrintWriter(out, false, StandardCharsets.UTF_8)) {
            writer.println("id,time,actor,role,action,targetType,targetId,detail,method,path,statusCode,clientIp");
            for (AuditLog log : logs) {
                writer.println(String.join(",",
                        csv(log.id()),
                        csv(log.createTime() == null ? null : log.createTime().toString()),
                        csv(log.actorName()),
                        csv(log.actorRole()),
                        csv(log.action()),
                        csv(log.targetType()),
                        csv(log.targetId()),
                        csv(log.detail()),
                        csv(log.httpMethod()),
                        csv(log.path()),
                        csv(log.statusCode() == null ? null : String.valueOf(log.statusCode())),
                        csv(log.clientIp())));
            }
            writer.flush();
        }
        return out.toByteArray();
    }

    static String csv(Object value) {
        if (value == null) {
            return "";
        }
        String text = String.valueOf(value);
        // 防 CSV 公式注入：以 =、+、-、@、Tab、回车开头的单元格会被 Excel/Sheets 当公式执行，
        // 统一在前面加单引号降级为纯文本。
        if (!text.isEmpty() && isFormulaTrigger(text.charAt(0))) {
            text = "'" + text;
        }
        if (text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")) {
            return '"' + text.replace("\"", "\"\"") + '"';
        }
        return text;
    }

    private static boolean isFormulaTrigger(char first) {
        return first == '=' || first == '+' || first == '-' || first == '@'
                || first == '\t' || first == '\r';
    }
}
