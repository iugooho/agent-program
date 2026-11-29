package com.travelagent.travelplanner.agent.infrastructure.persistence;

/**
 * 新建规划会话的插入参数。
 *
 * <p>用可变类是因为 MyBatis 需要往 {@code id} 回填自增主键，record 做不到。</p>
 */
public class PlanningSessionInsert {

    private Long id;

    private final long userId;

    private final String title;

    private final String threadId;

    private final String tripId;

    /**
     * 构造插入参数。
     *
     * @param userId 用户主键
     * @param title 会话标题
     * @param tripId 行程标识
     */
    public PlanningSessionInsert(long userId, String title, String threadId, String tripId) {
        this.userId = userId;
        this.title = title;
        this.threadId = threadId;
        this.tripId = tripId;
    }

    /**
     * 主键，由数据库回填。
     *
     * @return 主键
     */
    public Long getId() {
        return id;
    }

    /**
     * 设置回填主键。
     *
     * @param id 主键
     */
    public void setId(Long id) {
        this.id = id;
    }

    /**
     * 用户主键。
     *
     * @return 用户主键
     */
    public long getUserId() {
        return userId;
    }

    /**
     * 会话标题。
     *
     * @return 标题
     */
    public String getTitle() {
        return title;
    }

    /**
     * 线程号（前端 conversationId）。
     *
     * @return 线程号
     */
    public String getThreadId() {
        return threadId;
    }

    /**
     * 行程标识。
     *
     * @return 行程标识
     */
    public String getTripId() {
        return tripId;
    }
}

