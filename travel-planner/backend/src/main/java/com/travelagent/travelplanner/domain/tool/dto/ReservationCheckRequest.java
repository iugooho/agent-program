package com.travelagent.travelplanner.domain.tool.dto;

import java.time.LocalDate;

/**
 * 预约条件校验入参，对应工具 {@code check_reservation}。
 *
 * <p>《需求文档》FR-3.2 要求提示"预约要求"与"临时闭园"，工具层负责把景点规则与
 * 到访日期、人数、证件条件对上，返回是否可以按计划前往。</p>
 *
 * @param attractionId 景点主键
 * @param visitDate 到访日期，必填
 * @param visitorCount 出行人数
 * @param hasIdCard 是否携带身份证件
 */
public record ReservationCheckRequest(
        Long attractionId,
        LocalDate visitDate,
        Integer visitorCount,
        boolean hasIdCard) {

    /**
     * 规范化构造。
     */
    public ReservationCheckRequest {
        visitorCount = visitorCount == null || visitorCount <= 0 ? 1 : visitorCount;
    }
}
