package com.travelagent.travelplanner.common.online;

/**
 * 在线用户登记。
 *
 * <p>数据库里只有 last_login_time，那只能回答「今天谁登录过」，回答不了「现在有几个人在用」。
 * 这里在每次带令牌的请求上打一个带过期时间的标记，过期时间就是「算在线」的时间窗：
 * 超过窗口没有再发过任何请求，就当他走了。所以大屏上的「当前在线」= 最近 N 分钟内有操作的用户数。</p>
 */
public interface OnlineUserTracker {

    /**
     * 登记一次用户活动。
     *
     * @param userId 用户主键
     * @param username 用户名，便于排查
     */
    void touch(long userId, String username);

    /**
     * 主动下线：关页面、退出登录时立刻把人从在线名单里摘掉，不用等过期时间。
     *
     * <p>只有「浏览器还来得及发一个请求」的场景才走得到这里；进程被强杀、断网时还是靠过期时间兜底。</p>
     *
     * @param userId 用户主键
     */
    void markOffline(long userId);

    /**
     * 统计在线人数。
     *
     * @return 在线用户数
     */
    int count();
}
