package com.travelagent.travelplanner.domain.tool.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * 预约校验结果，对应《需求文档》FR-3.2 的预约与闭园提示。
 *
 * @param attractionId 景点主键
 * @param attractionName 景点名称
 * @param visitDate 到访日期
 * @param visitable 按当前条件是否可以前往
 * @param reservationRequired 是否需要预约
 * @param reservationChannel 预约渠道说明，无需预约时为空
 * @param reasons 不可前往或需要注意的原因
 * @param notices 其他提示，例如"周一闭馆""旺季限流"
 */
public record ReservationCheckResult(
        Long attractionId,
        String attractionName,
        LocalDate visitDate,
        boolean visitable,
        boolean reservationRequired,
        String reservationChannel,
        List<String> reasons,
        List<String> notices) {

    /**
     * 规范化构造。
     */
    public ReservationCheckResult {
        reasons = reasons == null ? List.of() : List.copyOf(reasons);
        notices = notices == null ? List.of() : List.copyOf(notices);
    }
}
