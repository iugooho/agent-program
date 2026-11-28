package com.travelagent.travelplanner.domain.tool.dto;

import java.time.LocalDate;

/**
 * 景点详情查询入参，对应工具 {@code get_attraction_detail}。
 *
 * <p>《需求文档》FR-3.2 要求返回门票、开放时间、预约要求、建议游玩时长与临时闭园提示，
 * 其中预约与闭园都依赖具体出行日期，所以日期是必填。</p>
 *
 * @param attractionId 景点主键
 * @param visitDate 计划到访日期，必填
 */
public record AttractionDetailRequest(Long attractionId, LocalDate visitDate) {
}
