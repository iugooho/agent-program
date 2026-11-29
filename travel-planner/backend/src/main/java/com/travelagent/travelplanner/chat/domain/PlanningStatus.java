package com.travelagent.travelplanner.chat.domain;

/** 进度状态：区分「还没轮到」「正在做」「做完了」「失败了」。 */
public enum PlanningStatus {

    /** 等待上游，本阶段还没开始。 */
    WAITING("等待中"),

    /** 正在进行。 */
    RUNNING("进行中"),

    /** 已完成。 */
    COMPLETED("已完成"),

    /** 失败，需要重试或人工介入。 */
    FAILED("失败");

    private final String label;

    PlanningStatus(String label) {
        this.label = label;
    }

    /**
     * 状态的中文名称。
     *
     * @return 名称
     */
    public String label() {
        return label;
    }

    /**
     * 终态判断：完成或失败后不再推进。
     *
     * @return 终态返回 true
     */
    public boolean terminal() {
        return this == COMPLETED || this == FAILED;
    }
}
