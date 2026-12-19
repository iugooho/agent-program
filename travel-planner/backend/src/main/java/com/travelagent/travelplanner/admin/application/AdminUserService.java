package com.travelagent.travelplanner.admin.application;

import com.travelagent.travelplanner.admin.domain.AdminModels.AdminUser;
import com.travelagent.travelplanner.admin.domain.AdminModels.PageResult;
import com.travelagent.travelplanner.admin.infrastructure.persistence.AdminMapper;
import com.travelagent.travelplanner.auth.application.AccountSecurityService;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUser;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.common.security.SensitiveFieldCipher;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 后台用户管理：查询列表、启用 / 禁用账号。 */
@Service
public class AdminUserService {

    /** 单页最大条数。 */
    private static final int MAX_PAGE_SIZE = 100;

    /** 允许通过后台设置的状态：删除走用户自己的注销流程，后台不直接删数据。 */
    private static final Set<String> ASSIGNABLE_STATUS = Set.of("ACTIVE", "DISABLED");

    private final AdminMapper adminMapper;
    private final SensitiveFieldCipher cipher;
    private final AccountSecurityService accountSecurityService;

    /**
     * 创建用户管理服务。
     *
     * @param adminMapper 后台 Mapper
     */
    public AdminUserService(AdminMapper adminMapper) {
        this(adminMapper, SensitiveFieldCipher.disabled(), null);
    }

    /**
     * 创建用户管理服务（带敏感字段解密，不撤销会话）。
     *
     * @param adminMapper 后台 Mapper
     * @param cipher 敏感字段加解密器
     */
    public AdminUserService(AdminMapper adminMapper, SensitiveFieldCipher cipher) {
        this(adminMapper, cipher, null);
    }

    /**
     * 创建用户管理服务（带敏感字段解密，禁用账号时撤销全部会话）。
     *
     * @param adminMapper 后台 Mapper
     * @param cipher 敏感字段加解密器
     * @param accountSecurityService 账号安全服务，用于禁用账号后踢掉已登录会话
     */
    @Autowired
    public AdminUserService(AdminMapper adminMapper, SensitiveFieldCipher cipher,
                            AccountSecurityService accountSecurityService) {
        this.adminMapper = adminMapper;
        this.cipher = cipher;
        this.accountSecurityService = accountSecurityService;
    }

    /**
     * 分页查询后台用户。
     *
     * @param keyword 账号 / 邮箱 / 昵称关键字，可为空
     * @param status 状态过滤，可为空
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 分页结果
     */
    public PageResult<AdminUser> page(String keyword, String status, int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        String safeKeyword = trimToNull(keyword);
        String safeStatus = trimToNull(status);
        if (safeStatus != null) {
            safeStatus = safeStatus.toUpperCase();
            if (!Set.of("ACTIVE", "DISABLED", "DELETED").contains(safeStatus)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID);
            }
        }
        String emailHash = emailHash(safeKeyword);
        List<AdminUser> items = adminMapper.findUsers(
                safeKeyword, safeStatus, emailHash, safeSize, (safePage - 1) * safeSize);
        items = items.stream().map(this::decryptEmail).toList();
        long total = adminMapper.countUsers(safeKeyword, safeStatus, emailHash);
        return new PageResult<>(items, total, safePage, safeSize);
    }

    /** 关键字看起来是完整邮箱时计算查找指纹；加密未开启时指纹为 null，仍旧走明文 LIKE。 */
    private String emailHash(String keyword) {
        if (keyword == null || keyword.indexOf('@') < 0) {
            return null;
        }
        return cipher.hash(keyword);
    }

    /**
     * 启用或禁用账号。
     *
     * <p>不允许操作自己的账号：禁用自己会立刻把最后一个可管理后台的人锁在门外。</p>
     *
     * @param userId 目标用户主键
     * @param status 目标状态：ACTIVE / DISABLED
     * @param actor 当前操作人
     * @return 更新后的用户
     */
    @Transactional(rollbackFor = Exception.class)
    public AdminUser updateStatus(long userId, String status, AuthenticatedUser actor) {
        String target = normalizeStatus(status);
        if (actor != null && actor.id() == userId) {
            throw new BusinessException(ErrorCode.PARAM_INVALID);
        }
        AdminUser existing = adminMapper.findUserById(userId);
        if (existing == null || "DELETED".equals(existing.status())) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        if (target.equals(existing.status())) {
            return decryptEmail(existing);
        }
        AdminAuditContext.describe(
                "USER", String.valueOf(userId),
                "账号状态 " + existing.status() + " → " + target + "（" + existing.username() + "）");
        int updated = adminMapper.updateUserStatus(userId, target);
        if (updated == 0) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        if ("DISABLED".equals(target) && accountSecurityService != null) {
            accountSecurityService.revokeAllSessions(userId);
        }
        return decryptEmail(adminMapper.findUserById(userId));
    }

    private AdminUser decryptEmail(AdminUser user) {
        if (user == null) {
            return null;
        }
        return new AdminUser(
                user.id(),
                user.username(),
                user.nickname(),
                cipher.decrypt(user.email()),
                user.role(),
                user.status(),
                user.createTime(),
                user.lastLoginTime());
    }

    private static String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID);
        }
        String normalized = status.strip().toUpperCase();
        if (!ASSIGNABLE_STATUS.contains(normalized)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID);
        }
        return normalized;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
