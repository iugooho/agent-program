package com.travelagent.travelplanner.support.infrastructure.persistence;

/**
 * 新建会话用的插入参数。
 *
 * <p>{@code id} 为主键，插入后由 MyBatis 回填；{@code userId} 为用户主键。</p>
 */
public class SupportConversationInsert {

    private Long id;

    private final long userId;

    /**
     * 构造插入参数。
     *
     * @param userId 用户主键
     */
    public SupportConversationInsert(long userId) {
        this.userId = userId;
    }

    /**
     * 取主键。
     *
     * @return 主键
     */
    public Long getId() {
        return id;
    }

    /**
     * 回填主键。
     *
     * @param id 主键
     */
    public void setId(Long id) {
        this.id = id;
    }

    /**
     * 取用户主键。
     *
     * @return 用户主键
     */
    public long getUserId() {
        return userId;
    }
}
