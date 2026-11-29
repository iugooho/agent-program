package com.travelagent.travelplanner.itinerary.domain.plan;

/** 每日游玩强度，用于把行程节奏匹配到用户偏好。 */
public enum IntensityLevel {
    /** 休闲：每天 1 至 2 个景点。 */
    RELAXED(2, 240),
    /** 均衡：每天 2 至 3 个景点。 */
    BALANCED(3, 360),
    /** 徒步高强度：每天 3 至 4 个景点。 */
    INTENSE(4, 480);

    private final int maxAttractions;
    private final int maxActiveMinutes;

    IntensityLevel(int maxAttractions, int maxActiveMinutes) {
        this.maxAttractions = maxAttractions;
        this.maxActiveMinutes = maxActiveMinutes;
    }

    /**
     * 获取单日可安排的景点数量上限。
     *
     * @return 景点数量上限
     */
    public int maxAttractions() {
        return maxAttractions;
    }

    /**
     * 获取单日可安排的活动时长上限（分钟）。
     *
     * @return 时长上限
     */
    public int maxActiveMinutes() {
        return maxActiveMinutes;
    }

    /**
     * 把用户填写的风格文案解析为强度。
     *
     * @param styles 用户选择的风格标签
     * @return 强度，无法识别时返回均衡
     */
    public static IntensityLevel fromStyles(Iterable<String> styles) {
        for (String style : styles) {
            if (style == null) {
                continue;
            }
            String normalized = style.trim();
            if (normalized.contains("亲子") || normalized.contains("休闲") || normalized.contains("慢")) {
                return RELAXED;
            }
            if (normalized.contains("徒步") || normalized.contains("特种兵") || normalized.contains("高强度")) {
                return INTENSE;
            }
        }
        return BALANCED;
    }
}
