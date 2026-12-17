package com.travelagent.travelplanner.runtime.domain;

import java.time.LocalDateTime;

/**
 * 日志管理的数据模型：登录日志与错误日志两个台账。
 *
 * <p>这两类日志和「操作日志」「运行日志」不同，它们不查日志文件，而是查已有的业务表：
 * 登录日志来自 {@code auth_security_event}（登录、失败、改密、注销都在这里），
 * 错误日志来自 {@code client_errors}（浏览器运行时错误）。表是各写各的，读的时候统一成
 * 可分页的行结构，前端四个子页共用一套表格与筛选习惯。</p>
 *
 * <p>只读：这里不定义写入模型，写入仍然由各自的写入方负责。</p>
 */
public final class LogManageModels {

    private LogManageModels() {
    }

    /**
     * 一条登录/账号安全事件。
     *
     * @param id          主键
     * @param userId      用户主键，账号已删除时可能为 null
     * @param username    账号，账号已删除时为 null
     * @param eventType   事件类型，取值见 {@code SecurityEventType}
     * @param description 描述
     * @param clientIp    客户端 IP
     * @param userAgent   客户端标识
     * @param createTime  发生时间
     */
    public record LoginLog(
            long id,
            Long userId,
            String username,
            String eventType,
            String description,
            String clientIp,
            String userAgent,
            LocalDateTime createTime) {
    }

    /**
     * 一条浏览器错误。
     *
     * @param id         主键
     * @param userId     上报时的登录用户，未登录上报为 null
     * @param username   账号，未登录或账号已删除时为 null
     * @param kind       错误类型，如 error / unhandledrejection
     * @param message    错误摘要（已截断脱敏）
     * @param source     出错的脚本地址
     * @param route      出错的页面路由
     * @param stack      堆栈（已截断）
     * @param clientTime 浏览器本地时间，字符串，可能为空
     * @param createTime 服务端收到时间
     */
    public record ClientErrorLog(
            long id,
            Long userId,
            String username,
            String kind,
            String message,
            String source,
            String route,
            String stack,
            String clientTime,
            LocalDateTime createTime) {
    }

    /**
     * 登录日志查询条件。
     *
     * @param eventType 事件类型，精确匹配
     * @param keyword   关键字，匹配账号、IP、描述
     * @param from      起始时间
     * @param to        结束时间
     */
    public record LoginQuery(String eventType, String keyword, LocalDateTime from, LocalDateTime to) {
    }

    /**
     * 错误日志查询条件。
     *
     * @param kind    错误类型，精确匹配
     * @param keyword 关键字，匹配摘要、路由、脚本地址
     * @param from    起始时间
     * @param to      结束时间
     */
    public record ClientErrorQuery(String kind, String keyword, LocalDateTime from, LocalDateTime to) {
    }

    /**
     * 单张日志表的计数：总量、今日增量、今日异常量。
     *
     * <p>三张表口径不同，「异常」的判定也各不相同：操作日志看 HTTP 状态码，
     * 登录日志看事件类型是否为失败类，运行日志看 status 是否为 failed/timeout，
     * 错误日志则每一行本身就是异常，今日异常量等于今日总量。</p>
     *
     * @param total      总量
     * @param today      今日增量
     * @param todayIssues 今日异常量
     */
    public record TableStat(long total, long today, long todayIssues) {
    }

    /**
     * 趋势里的一天。
     *
     * @param day     日期，格式 yyyy-MM-dd
     * @param audit   当天操作日志条数
     * @param login   当天登录事件条数
     * @param runtime 当天运行事件条数
     * @param error   当天前端错误条数
     */
    public record TrendPoint(String day, long audit, long login, long runtime, long error) {
    }

    /**
     * 一个判定为可疑的登录来源 IP。
     *
     * @param clientIp     来源 IP
     * @param failureCount 时间窗内的失败次数
     * @param firstTime    窗口内第一次失败时间
     * @param lastTime     窗口内最近一次失败时间
     * @param accounts     被尝试过的账号，逗号分隔，最多若干个
     */
    public record SuspiciousIp(
            String clientIp,
            int failureCount,
            LocalDateTime firstTime,
            LocalDateTime lastTime,
            String accounts) {
    }

    /**
     * 日志概览：四张表的总量与今日增量、近七天趋势、可疑登录来源。
     *
     * @param audit         操作日志计数
     * @param login         登录日志计数
     * @param runtime       运行日志计数
     * @param error         错误日志计数
     * @param trend         近七天趋势，按日期升序
     * @param suspiciousIps 时间窗内失败次数达阈值的 IP，按失败次数降序
     */
    public record LogOverview(
            TableStat audit,
            TableStat login,
            TableStat runtime,
            TableStat error,
            java.util.List<TrendPoint> trend,
            java.util.List<SuspiciousIp> suspiciousIps) {
    }

    /**
     * 趋势的一天内的原始计数，来自各表单条 GROUP BY 查询。
     *
     * @param day   日期
     * @param count 条数
     */
    public record DayCount(String day, long count) {
    }
}
