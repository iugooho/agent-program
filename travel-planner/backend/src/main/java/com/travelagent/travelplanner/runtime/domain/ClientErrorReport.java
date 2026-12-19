package com.travelagent.travelplanner.runtime.domain;

/**
 * 一条待落库的浏览器错误。
 *
 * <p>已脱敏、已截断：走到这里的内容可以直接写日志和数据库，不必再担心把令牌带出去。</p>
 *
 * @param userId 报错时的登录用户
 * @param kind 错误类型
 * @param message 错误消息
 * @param source 出错脚本地址
 * @param stack 调用栈
 * @param route 出错页面路由
 * @param line 行号，未知时为 null
 * @param column 列号，未知时为 null
 * @param clientTime 浏览器本地时间
 */
public record ClientErrorReport(
        long userId,
        String kind,
        String message,
        String source,
        String stack,
        String route,
        Integer line,
        Integer column,
        String clientTime) {
}
