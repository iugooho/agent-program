package com.travelagent.travelplanner.admin.application;

import com.travelagent.travelplanner.admin.domain.AdminModels.AuditLog;
import com.travelagent.travelplanner.admin.domain.AdminModels.AuditOverview;
import com.travelagent.travelplanner.admin.domain.AdminModels.PageResult;
import com.travelagent.travelplanner.admin.infrastructure.persistence.AdminMapper;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;

/** 管理员操作日志的写入、查询、概览统计与报表导出。 */
@Service
public class AdminAuditService {

    /** 单页最大条数，防止前端传入过大值把库拖垮。 */
    private static final int MAX_PAGE_SIZE = 100;

    /** 导出最大条数，避免一次性把审计表全部拉进内存。 */
    private static final int MAX_EXPORT_SIZE = 5000;

    private final AdminMapper adminMapper;

    /**
     * 创建日志服务。
     *
     * @param adminMapper 后台 Mapper
     */
    public AdminAuditService(AdminMapper adminMapper) {
        this.adminMapper = adminMapper;
    }

    /**
     * 写入一条操作日志。
     *
     * @param log 日志内容
     */
    public void record(AuditLog log) {
        adminMapper.insertAuditLog(log);
    }

    /**
     * 按主键读取日志详情。
     *
     * @param id 日志主键
     * @return 日志内容
     */
    public AuditLog getById(long id) {
        AuditLog log = adminMapper.findAuditLogById(id);
        if (log == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        return log;
    }

    /**
     * 分页查询操作日志。
     *
     * @param actor 操作人账号，可为空
     * @param action 动作关键字，可为空
     * @param path 请求路径关键字，可为空
     * @param targetType 目标类型，可为空
     * @param statusCode 响应状态码，可为空
     * @param from 起始时间，可为空
     * @param to 结束时间，可为空
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 分页结果
     */
    public PageResult<AuditLog> page(
            String actor, String action, String path, String targetType, Integer statusCode,
            LocalDateTime from, LocalDateTime to, int page, int size) {
        AuditQuery query = AuditQuery.of(actor, action, path, targetType, statusCode, from, to);
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        List<AuditLog> items = adminMapper.findAuditLogs(
                query, safeSize, (safePage - 1) * safeSize);
        long total = adminMapper.countAuditLogs(query);
        return new PageResult<>(items, total, safePage, safeSize);
    }

    /**
     * 统计当前筛选条件下的审计概览。
     *
     * @param actor 操作人账号，可为空
     * @param action 动作关键字，可为空
     * @param path 请求路径关键字，可为空
     * @param targetType 目标类型，可为空
     * @param statusCode 响应状态码，可为空
     * @param from 起始时间，可为空
     * @param to 结束时间，可为空
     * @return 概览统计
     */
    public AuditOverview overview(
            String actor, String action, String path, String targetType, Integer statusCode,
            LocalDateTime from, LocalDateTime to) {
        AuditQuery query = AuditQuery.of(actor, action, path, targetType, statusCode, from, to);
        return adminMapper.auditOverview(query);
    }

    /**
     * 按当前筛选条件导出日志，最多返回 5000 条。
     *
     * @param actor 操作人账号，可为空
     * @param action 动作关键字，可为空
     * @param path 请求路径关键字，可为空
     * @param targetType 目标类型，可为空
     * @param statusCode 响应状态码，可为空
     * @param from 起始时间，可为空
     * @param to 结束时间，可为空
     * @return 日志列表
     */
    public List<AuditLog> export(
            String actor, String action, String path, String targetType, Integer statusCode,
            LocalDateTime from, LocalDateTime to) {
        AuditQuery query = AuditQuery.of(actor, action, path, targetType, statusCode, from, to);
        return adminMapper.findAuditLogs(query, MAX_EXPORT_SIZE, 0);
    }

    /** 审计查询条件，供分页、计数、概览和导出复用。 */
    public record AuditQuery(
            String actor,
            String action,
            String path,
            String targetType,
            Integer statusCode,
            LocalDateTime from,
            LocalDateTime to) {

        /**
         * 规范化查询条件。
         *
         * @param actor 操作人账号
         * @param action 动作关键字
         * @param path 请求路径关键字
         * @param targetType 目标类型
         * @param statusCode 响应状态码
         * @param from 起始时间
         * @param to 结束时间
         * @return 规范化后的查询条件
         */
        public static AuditQuery of(
                String actor, String action, String path, String targetType, Integer statusCode,
                LocalDateTime from, LocalDateTime to) {
            if (from != null && to != null && from.isAfter(to)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID);
            }
            String safeTargetType = trimToNull(targetType);
            if (safeTargetType != null) {
                safeTargetType = safeTargetType.toUpperCase();
            }
            return new AuditQuery(
                    trimToNull(actor), trimToNull(action), trimToNull(path), safeTargetType,
                    statusCode, from, to);
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
