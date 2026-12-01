package com.travelagent.travelplanner.admin.application;

import com.travelagent.travelplanner.admin.domain.AdminModels.AuditLog;
import com.travelagent.travelplanner.admin.domain.AdminModels.PageResult;
import com.travelagent.travelplanner.admin.infrastructure.persistence.AdminMapper;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;

/** 管理员操作日志的写入与查询。 */
@Service
public class AdminAuditService {

    /** 单页最大条数，防止前端传入过大值把库拖垮。 */
    private static final int MAX_PAGE_SIZE = 100;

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
     * 分页查询操作日志。
     *
     * @param actor 操作人账号，可为空
     * @param action 动作关键字，可为空
     * @param from 起始时间，可为空
     * @param to 结束时间，可为空
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 分页结果
     */
    public PageResult<AuditLog> page(
            String actor, String action, LocalDateTime from, LocalDateTime to, int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID);
        }
        List<AuditLog> items = adminMapper.findAuditLogs(
                trimToNull(actor), trimToNull(action), from, to, safeSize, (safePage - 1) * safeSize);
        long total = adminMapper.countAuditLogs(trimToNull(actor), trimToNull(action), from, to);
        return new PageResult<>(items, total, safePage, safeSize);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
