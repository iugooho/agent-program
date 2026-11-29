package com.travelagent.travelplanner.chat.domain;

/**
 * 规划进度的七个阶段。
 *
 * <p>顺序即 SSE 推送顺序，前端进度条按枚举声明顺序渲染，不在页面里硬编码中文。</p>
 */
public enum PlanningStage {

    /** 解析需求：由模块 C 的需求解析器完成。 */
    REQUEST_PARSING("解析需求"),

    /** 查交通：由模块 D 的交通工具完成。 */
    TRANSPORT("查交通"),

    /** 筛景点：由模块 D 的景点工具完成。 */
    ATTRACTIONS("筛景点"),

    /** 匹配酒店：由模块 D 的酒店工具完成。 */
    HOTELS("匹配酒店"),

    /** 算路线：由模块 E 的排期算法完成。 */
    ROUTE("算路线"),

    /** 查预约：由模块 D 的预约与开放时间数据完成。 */
    BOOKING("查预约"),

    /** 完成：行程版本已生成。 */
    COMPLETED("完成");

    private final String label;

    PlanningStage(String label) {
        this.label = label;
    }

    /**
     * 阶段的中文名称。
     *
     * @return 名称
     */
    public String label() {
        return label;
    }
}
