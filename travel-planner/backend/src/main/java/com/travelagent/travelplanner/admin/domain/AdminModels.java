package com.travelagent.travelplanner.admin.domain;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 后台运营域的只读模型：用户审计视图、操作日志、审核记录与分页结果。
 *
 * <p>这里只放跨层传递的数据结构，不含行为；持久化层直接按字段别名映射到这些 record，
 * 避免再维护一层 DTO 造成"改了表忘了改类"。</p>
 */
public final class AdminModels {

    private AdminModels() {
    }

    /**
     * 后台用户列表行。
     *
     * @param id 用户主键
     * @param username 登录账号
     * @param nickname 昵称
     * @param email 邮箱
     * @param role 主角色（兼容旧字段）
     * @param status 账号状态：ACTIVE / DISABLED / DELETED
     * @param createTime 注册时间
     * @param lastLoginTime 最近登录时间
     */
    public record AdminUser(
            long id,
            String username,
            String nickname,
            String email,
            String role,
            String status,
            LocalDateTime createTime,
            LocalDateTime lastLoginTime) {
    }

    /**
     * 管理员操作日志。
     *
     * @param id 主键
     * @param actorId 操作人主键
     * @param actorName 操作人账号
     * @param actorRole 操作人角色
     * @param action 动作（如 用户状态变更）
     * @param targetType 目标类型
     * @param targetId 目标主键
     * @param detail 细节描述
     * @param httpMethod 请求方法
     * @param path 请求路径
     * @param statusCode HTTP 状态码
     * @param clientIp 客户端 IP
     * @param createTime 发生时间
     */
    public record AuditLog(
            long id,
            Long actorId,
            String actorName,
            String actorRole,
            String action,
            String targetType,
            String targetId,
            String detail,
            String httpMethod,
            String path,
            Integer statusCode,
            String clientIp,
            LocalDateTime createTime) {
    }

    /**
     * 审计中心概览统计。
     *
     * @param total 时间窗内日志总数
     * @param successCount 2xx 响应数量
     * @param clientErrorCount 4xx 响应数量
     * @param serverErrorCount 5xx 响应数量
     * @param distinctActors 操作人数量
     */
    public record AuditOverview(
            long total,
            long successCount,
            long clientErrorCount,
            long serverErrorCount,
            long distinctActors) {
    }

    /**
     * 审核记录。
     *
     * @param id 主键
     * @param targetType 审核对象类型（如 ITINERARY、PRODUCT_LINE、CONTENT）
     * @param targetId 审核对象主键
     * @param title 标题
     * @param summary 摘要
     * @param status 状态：PENDING / APPROVED / REJECTED
     * @param submitterId 提交人主键
     * @param submitterName 提交人账号
     * @param reviewerId 审核人主键
     * @param reviewerName 审核人账号
     * @param reviewComment 审核意见
     * @param submitTime 提交时间
     * @param reviewTime 审核时间
     */
    public record ReviewRecord(
            long id,
            String targetType,
            String targetId,
            String title,
            String summary,
            String status,
            Long submitterId,
            String submitterName,
            Long reviewerId,
            String reviewerName,
            String reviewComment,
            LocalDateTime submitTime,
            LocalDateTime reviewTime) {
    }

    /**
     * 后台行程列表行。只带轻量字段，报文体积用字符数表示，避免列表接口带出几 MB 的 JSON。
     *
     * @param id 行程主键
     * @param ownerId 所属用户主键
     * @param ownerName 所属用户账号
     * @param mode 生成模式
     * @param payloadSize 行程报文字符数
     * @param createTime 创建时间
     * @param updateTime 更新时间
     */
    public record AdminTrip(
            long id,
            long ownerId,
            String ownerName,
            String mode,
            long payloadSize,
            LocalDateTime createTime,
            LocalDateTime updateTime) {
    }

    /**
     * 后台行程详情：带原始请求与行程报文。
     *
     * @param id 行程主键
     * @param ownerId 所属用户主键
     * @param ownerName 所属用户账号
     * @param mode 生成模式
     * @param departmentId 所属部门，可为空
     * @param requestPayload 原始请求报文
     * @param itineraryPayload 行程报文
     * @param createTime 创建时间
     * @param updateTime 更新时间
     */
    public record AdminTripDetail(
            long id,
            long ownerId,
            String ownerName,
            String mode,
            Long departmentId,
            String requestPayload,
            String itineraryPayload,
            LocalDateTime createTime,
            LocalDateTime updateTime) {
    }

    /**
     * 通用分页结果。
     *
     * @param items 当前页数据
     * @param total 总条数
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @param <T> 元素类型
     */
    public record PageResult<T>(List<T> items, long total, int page, int size) {
    }
}
