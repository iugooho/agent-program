package com.travelagent.travelplanner.profile.domain;

/**
 * 用户行为类型与默认权重。
 *
 * <p>权重只影响兴趣得分；停留时长按分钟折算，具体上限在 {@code app.profile} 配置里。</p>
 */
public enum UserEventType {

    /** 浏览页面或对象。 */
    VIEW("浏览", 0.5),

    /** 提交检索词。比浏览强，因为它带着明确的目的地或口味意图。 */
    SEARCH("搜索", 1.5),

    /** 点击。 */
    CLICK("点击", 1.0),

    /** 点赞。 */
    LIKE("点赞", 3.0),

    /** 收藏。 */
    FAVORITE("收藏", 5.0),

    /** 分享。 */
    SHARE("分享", 4.0),

    /** 导出成稿。 */
    EXPORT("导出", 2.0),

    /** 停留时长，按分钟折算。 */
    DWELL("停留", 0.0);

    private final String label;
    private final double weight;

    UserEventType(String label, double weight) {
        this.label = label;
        this.weight = weight;
    }

    /**
     * 行为的中文名称。
     *
     * @return 名称
     */
    public String label() {
        return label;
    }

    /**
     * 单次行为的默认得分权重。
     *
     * @return 权重
     */
    public double weight() {
        return weight;
    }
}
