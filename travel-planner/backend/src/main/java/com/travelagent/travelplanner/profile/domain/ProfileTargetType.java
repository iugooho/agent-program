package com.travelagent.travelplanner.profile.domain;

/** 行为对象类型：画像按对象聚合兴趣，不把页面、行程、景点混在一起。 */
public enum ProfileTargetType {

    /** 景点。 */
    ATTRACTION("景点"),

    /** 餐厅。菜品偏好是旅游画像里最容易失效也最容易变现的一维，单独成类。 */
    RESTAURANT("餐厅"),

    /** 酒店。 */
    HOTEL("酒店"),

    /** 行程。 */
    ITINERARY("行程"),

    /** 页面。 */
    PAGE("页面"),

    /** 检索词。用户搜了但没点，也能说明他想要什么。 */
    KEYWORD("关键词");

    private final String label;

    ProfileTargetType(String label) {
        this.label = label;
    }

    /**
     * 对象类型的中文名称。
     *
     * @return 名称
     */
    public String label() {
        return label;
    }
}
