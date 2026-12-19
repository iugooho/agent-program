package com.travelagent.travelplanner.runtime.application;

import java.time.LocalDateTime;

import com.travelagent.travelplanner.admin.domain.AdminModels.PageResult;
import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.ClientErrorLog;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.ClientErrorQuery;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.DayCount;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.LogOverview;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.LoginLog;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.LoginQuery;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.SuspiciousIp;
import com.travelagent.travelplanner.runtime.domain.LogManageModels.TrendPoint;
import com.travelagent.travelplanner.runtime.infrastructure.persistence.LogManageMapper;

import org.springframework.stereotype.Service;

/**
 * 日志管理的查询服务：登录日志与错误日志两个台账的分页与条件规范化。
 *
 * <p>和操作日志、运行日志保持同一套分页口径（页码从 1 开始、单页上限 100），
 * 前端四个子页的筛选与翻页行为因此可以完全一致。</p>
 */
@Service
public class LogManageService {

    /** 单页最大条数，防止前端传过大值把库拖垮。 */
    private static final int MAX_PAGE_SIZE = 100;

    /** 概览趋势的天数，含今天。 */
    private static final int TREND_DAYS = 7;

    /** 概览里可疑登录默认回看的小时数。 */
    private static final int DEFAULT_WINDOW_HOURS = 1;

    /** 概览里可疑登录的默认失败次数阈值。 */
    private static final int DEFAULT_FAILURE_THRESHOLD = 3;

    /** 可疑 IP 最多返回多少个。 */
    private static final int SUSPECT_LIMIT = 20;

    private final LogManageMapper mapper;

    /**
     * 构造服务。
     *
     * @param mapper 台账查询
     */
    public LogManageService(LogManageMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * 分页查询登录日志。
     *
     * @param eventType 事件类型，可为空
     * @param keyword 关键字，可为空
     * @param from 起始时间，可为空
     * @param to 结束时间，可为空
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 分页结果
     */
    public PageResult<LoginLog> pageLoginLogs(
            String eventType, String keyword, LocalDateTime from, LocalDateTime to, int page, int size) {
        requireOrderedWindow(from, to);
        LoginQuery query = new LoginQuery(
                upperOrNull(eventType), trimToNull(keyword), from, to);
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        var items = mapper.findLoginLogs(query, safeSize, (safePage - 1) * safeSize);
        long total = mapper.countLoginLogs(query);
        return new PageResult<>(items, total, safePage, safeSize);
    }

    /**
     * 分页查询错误日志。
     *
     * @param kind 错误类型，可为空
     * @param keyword 关键字，可为空
     * @param from 起始时间，可为空
     * @param to 结束时间，可为空
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 分页结果
     */
    public PageResult<ClientErrorLog> pageClientErrors(
            String kind, String keyword, LocalDateTime from, LocalDateTime to, int page, int size) {
        requireOrderedWindow(from, to);
        ClientErrorQuery query = new ClientErrorQuery(trimToNull(kind), trimToNull(keyword), from, to);
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        var items = mapper.findClientErrors(query, safeSize, (safePage - 1) * safeSize);
        long total = mapper.countClientErrors(query);
        return new PageResult<>(items, total, safePage, safeSize);
    }

    /** 起止时间颠倒直接拒绝：否则会静默返回空页，看起来像"没有日志"。 */
    private static void requireOrderedWindow(LocalDateTime from, LocalDateTime to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID);
        }
    }

    /**
     * 日志概览：四张表的总量/今日增量、近七天趋势、一小时内的可疑登录来源。
     *
     * <p>趋势按日期升序补零，缺数据的那天返回 0 而不是跳过——前端画柱状图时要的是等宽七天，
     * 缺日期会让第 3 天看起来紧挨第 5 天。</p>
     *
     * @return 概览
     */
    public LogOverview overview() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime today = now.toLocalDate().atStartOfDay();
        LocalDateTime trendFrom = today.minusDays(TREND_DAYS - 1L);

        return new LogOverview(
                mapper.auditStat(today),
                mapper.loginStat(today),
                mapper.runtimeStat(today),
                mapper.errorStat(today),
                buildTrend(trendFrom, today),
                suspectLogin(DEFAULT_WINDOW_HOURS, DEFAULT_FAILURE_THRESHOLD));
    }

    /**
     * 可疑登录来源：窗口内失败次数达到阈值的 IP。
     *
     * <p>这是技术方案里的第一条审计规则，定位是「低成本的第一道筛子」而不是风控：
     * 攻击者换 IP 就能绕过，所以结果只做提示，不做自动处置。</p>
     *
     * @param hours     回看小时数，越界夹到 1～168
     * @param threshold 失败次数阈值，越界夹到 2～50
     * @return 可疑 IP 列表，按失败次数降序
     */
    public java.util.List<SuspiciousIp> suspectLogin(int hours, int threshold) {
        int safeHours = Math.min(Math.max(hours, 1), 168);
        int safeThreshold = Math.min(Math.max(threshold, 2), 50);
        return mapper.findSuspiciousIps(
                LocalDateTime.now().minusHours(safeHours), safeThreshold, SUSPECT_LIMIT);
    }

    /** 把四张表各自的按天计数合并成等长的七天序列。 */
    private java.util.List<TrendPoint> buildTrend(LocalDateTime from, LocalDateTime today) {
        java.util.Map<String, long[]> buckets = new java.util.LinkedHashMap<>();
        for (int i = 0; i < TREND_DAYS; i++) {
            buckets.put(from.plusDays(i).toLocalDate().toString(), new long[4]);
        }
        fill(buckets, mapper.auditTrend(from), 0);
        fill(buckets, mapper.loginTrend(from), 1);
        fill(buckets, mapper.runtimeTrend(from), 2);
        fill(buckets, mapper.errorTrend(from), 3);

        java.util.List<TrendPoint> points = new java.util.ArrayList<>(buckets.size());
        buckets.forEach((day, counts) -> points.add(
                new TrendPoint(day, counts[0], counts[1], counts[2], counts[3])));
        return points;
    }

    private static void fill(
            java.util.Map<String, long[]> buckets, java.util.List<DayCount> rows, int index) {
        for (DayCount row : rows) {
            long[] counts = buckets.get(row.day());
            if (counts != null) {
                counts[index] = row.count();
            }
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 事件类型在库里是大写下划线常量，前端传小写也能对上。 */
    private static String upperOrNull(String value) {
        String trimmed = trimToNull(value);
        return trimmed == null ? null : trimmed.toUpperCase();
    }
}
