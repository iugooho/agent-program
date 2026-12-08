package com.travelagent.travelplanner.rbac.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUser;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUserProvider;
import com.travelagent.travelplanner.common.request.RequestContext;
import com.travelagent.travelplanner.rbac.domain.RbacAuditLog;
import com.travelagent.travelplanner.rbac.domain.RbacRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 业务操作审计。
 *
 * <p>和 RBAC 授权审计共用 {@code sys_auth_audit_log} 一张表：授权变更是 "谁改了谁的权限"，
 * 业务操作是 "谁删了哪条行程"。区分靠 {@code target_type} 前缀（{@code ROLE} / {@code PERMISSION}
 * 归授权，{@code ITINERARY} / {@code TRAVEL_PLAN} / {@code PLANNING_SESSION} 归业务）。</p>
 *
 * <p>审计失败不影响业务：拿不到登录用户、拿不到请求上下文、序列化失败都只写日志不抛异常，
 * 免得"记不下来"变成"用不了"。</p>
 */
@Component
public class AuditTrail {

    /** 变更前后快照写入的长度上限，避免单条记录把 text 列撑爆。 */
    private static final int MAX_SNAPSHOT_LENGTH = 2000;

    private static final Logger log = LoggerFactory.getLogger(AuditTrail.class);
    private static final Logger AUDIT_LOG = LoggerFactory.getLogger("BUSINESS_AUDIT");

    private final RbacRepository repository;
    private final AuthenticatedUserProvider userProvider;
    private final ObjectMapper objectMapper;

    /**
     * 创建业务审计组件。
     *
     * @param repository RBAC 仓储（审计记录共用它的写入口）
     * @param userProvider 当前登录用户提供器
     * @param objectMapper JSON 工具
     */
    public AuditTrail(
            RbacRepository repository,
            AuthenticatedUserProvider userProvider,
            ObjectMapper objectMapper) {
        this.repository = repository;
        this.userProvider = userProvider;
        this.objectMapper = objectMapper;
    }

    /**
     * 记录一条业务操作。
     *
     * @param targetType 目标类型，如 ITINERARY / TRAVEL_PLAN / PLANNING_SESSION
     * @param targetId 目标主键，可为空
     * @param action 动作，如 ITINERARY_DELETE
     * @param before 变更前摘要，可为空
     * @param after 变更后摘要，可为空
     */
    public void record(
            String targetType,
            Long targetId,
            String action,
            Object before,
            Object after) {
        try {
            AuthenticatedUser user = userProvider.require();
            repository.appendAuditLog(new RbacAuditLog(
                    0,
                    user.id(),
                    user.username(),
                    targetType,
                    targetId,
                    action,
                    snapshot(before),
                    snapshot(after),
                    clientIp(),
                    RequestContext.currentRequestId(),
                    null));
            AUDIT_LOG.info(
                    "targetType={} targetId={} action={} operatorId={} clientIp={} requestId={}",
                    targetType,
                    targetId,
                    action,
                    user.id(),
                    clientIp(),
                    RequestContext.currentRequestId());
        } catch (RuntimeException exception) {
            // 审计是旁路，不能因为它让业务失败。
            log.warn("业务审计写入失败 target={} action={} targetId={}",
                    targetType, action, targetId, exception);
        }
    }

    private String snapshot(Object value) {
        if (value == null) {
            return null;
        }
        try {
            String json = objectMapper.writeValueAsString(value);
            return json.length() > MAX_SNAPSHOT_LENGTH
                    ? json.substring(0, MAX_SNAPSHOT_LENGTH) + "…(截断)"
                    : json;
        } catch (Exception exception) {
            return String.valueOf(value);
        }
    }

    private String clientIp() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                return forwarded.split(",", 2)[0].strip();
            }
            return request.getRemoteAddr();
        }
        return null;
    }
}
