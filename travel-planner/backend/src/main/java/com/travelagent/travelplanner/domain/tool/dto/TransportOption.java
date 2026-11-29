package com.travelagent.travelplanner.domain.tool.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 大交通班次，对应《需求文档》FR-3.3 的返回字段。
 *
 * @param transportType 交通类型，AIR / RAIL / TRAIN
 * @param code 班次号，例如 MU5101、G13
 * @param operator 承运方，例如航空公司或铁路局
 * @param fromStation 出发站点名称
 * @param toStation 到达站点名称
 * @param departTime 出发时刻
 * @param arriveTime 到达时刻
 * @param durationMinutes 全程耗时，分钟
 * @param lowestPrice 最低票价，元
 * @param seatClass 该价格对应的舱位或席别
 * @param transferCount 换乘次数，直达为 0
 */
public record TransportOption(
        String transportType,
        String code,
        String operator,
        String fromStation,
        String toStation,
        LocalDateTime departTime,
        LocalDateTime arriveTime,
        int durationMinutes,
        BigDecimal lowestPrice,
        String seatClass,
        int transferCount) {
}
