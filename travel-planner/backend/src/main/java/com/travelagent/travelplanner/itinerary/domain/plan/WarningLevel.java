package com.travelagent.travelplanner.itinerary.domain.plan;

/** 行程告警级别。 */
public enum WarningLevel {
    /** 提示信息，不影响出行。 */
    INFO,
    /** 需要用户注意，可能影响体验。 */
    WARN,
    /** 阻断性问题，例如时间重叠。 */
    ERROR
}
