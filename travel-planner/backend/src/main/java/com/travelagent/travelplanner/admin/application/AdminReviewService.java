package com.travelagent.travelplanner.admin.application;

import com.travelagent.travelplanner.admin.domain.AdminModels.PageResult;
import com.travelagent.travelplanner.admin.domain.AdminModels.ReviewRecord;
import com.travelagent.travelplanner.admin.infrastructure.persistence.AdminMapper;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUser;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 审核流转：提交待审记录、通过或驳回。 */
@Service
public class AdminReviewService {

    /** 单页最大条数。 */
    private static final int MAX_PAGE_SIZE = 100;

    /** 有意义的审核状态。 */
    private static final Set<String> STATUSES = Set.of("PENDING", "APPROVED", "REJECTED");

    /** 可作为审核结论的状态。 */
    private static final Set<String> DECISIONS = Set.of("APPROVED", "REJECTED");

    private final AdminMapper adminMapper;

    /**
     * 创建审核服务。
     *
     * @param adminMapper 后台 Mapper
     */
    public AdminReviewService(AdminMapper adminMapper) {
        this.adminMapper = adminMapper;
    }

    /**
     * 分页查询审核记录。
     *
     * @param status 状态过滤，可为空
     * @param targetType 对象类型过滤，可为空
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 分页结果
     */
    public PageResult<ReviewRecord> page(String status, String targetType, int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        String safeStatus = trimToNull(status);
        if (safeStatus != null) {
            safeStatus = safeStatus.toUpperCase();
            if (!STATUSES.contains(safeStatus)) {
                throw new BusinessException(ErrorCode.PARAM_INVALID);
            }
        }
        String safeTargetType = trimToNull(targetType);
        if (safeTargetType != null) {
            safeTargetType = safeTargetType.toUpperCase();
        }
        List<ReviewRecord> items = adminMapper.findReviews(
                safeStatus, safeTargetType, safeSize, (safePage - 1) * safeSize);
        long total = adminMapper.countReviews(safeStatus, safeTargetType);
        return new PageResult<>(items, total, safePage, safeSize);
    }

    /**
     * 提交一条待审记录。
     *
     * @param targetType 审核对象类型
     * @param targetId 审核对象主键
     * @param title 标题
     * @param summary 摘要
     * @param actor 提交人
     * @return 新建的记录
     */
    @Transactional(rollbackFor = Exception.class)
    public ReviewRecord submit(
            String targetType, String targetId, String title, String summary, AuthenticatedUser actor) {
        String safeType = requireText(targetType, 50).toUpperCase();
        String safeTargetId = requireText(targetId, 64);
        String safeTitle = requireText(title, 200);
        String safeSummary = summary == null ? null : trimToLength(summary, 1000);
        Long submitterId = actor == null ? null : actor.id();
        String submitterName = actor == null ? null : actor.username();
        ReviewRecord draft = new ReviewRecord(
                0L, safeType, safeTargetId, safeTitle, safeSummary, "PENDING",
                submitterId, submitterName, null, null, null, null, null);
        int inserted = adminMapper.insertReview(draft);
        if (inserted == 0) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR);
        }
        long reviewId = adminMapper.lastInsertId();
        AdminAuditContext.describe(
                "REVIEW", String.valueOf(reviewId), "提交审核：" + safeType + "#" + safeTargetId);
        return adminMapper.findReviewById(reviewId);
    }

    /**
     * 审核：通过或驳回一条待审记录。
     *
     * @param reviewId 记录主键
     * @param decision 结论：APPROVED / REJECTED
     * @param comment 审核意见
     * @param actor 审核人
     * @return 处理后的记录
     */
    @Transactional(rollbackFor = Exception.class)
    public ReviewRecord decide(long reviewId, String decision, String comment, AuthenticatedUser actor) {
        String safeDecision = trimToNull(decision) == null ? "" : decision.strip().toUpperCase();
        if (!DECISIONS.contains(safeDecision)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID);
        }
        ReviewRecord existing = adminMapper.findReviewById(reviewId);
        if (existing == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        if (!"PENDING".equals(existing.status())) {
            // 已经被处理过：返回当前状态，由前端提示"该记录已处理"，不覆盖他人结论
            throw new BusinessException(ErrorCode.PARAM_INVALID);
        }
        String safeComment = comment == null ? null : trimToLength(comment, 500);
        AdminAuditContext.describe(
                "REVIEW", String.valueOf(reviewId),
                "审核结论 " + existing.status() + " → " + safeDecision);
        int updated = adminMapper.decideReview(
                reviewId, safeDecision, actor == null ? 0L : actor.id(),
                actor == null ? null : actor.username(), safeComment);
        if (updated == 0) {
            throw new BusinessException(ErrorCode.PARAM_INVALID);
        }
        return adminMapper.findReviewById(reviewId);
    }

    private static String requireText(String value, int maxLength) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID);
        }
        return trimToLength(trimmed, maxLength);
    }

    private static String trimToLength(String value, int maxLength) {
        String trimmed = value.strip();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
