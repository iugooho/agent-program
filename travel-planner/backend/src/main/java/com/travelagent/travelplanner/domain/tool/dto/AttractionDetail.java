package com.travelagent.travelplanner.domain.tool.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 景点详情，对应《需求文档》FR-3.2。
 *
 * <p>比摘要多出预约要求、临时闭园提示与交通指引。闭园与预约信息属于会变的实时事实，
 * 调用方必须连同 {@code provenance} 一起展示，不得只取 {@code data}。</p>
 *
 * @param attractionId 景点主键
 * @param name 景点名称
 * @param city 所在城市
 * @param address 详细地址
 * @param category 分类
 * @param tags 标签
 * @param latitude 纬度，WGS84
 * @param longitude 经度，WGS84
 * @param ticketPrice 门票价格，元
 * @param openInfo 开放时间描述
 * @param suggestedHours 建议游玩时长，小时
 * @param reservationRequired 是否需要提前预约
 * @param reservationNote 预约说明，例如"需提前 1 天在官方小程序实名预约"
 * @param closedNotice 临时闭园或限流提示，正常时为空
 * @param visitDate 本次查询对应的到访日期
 * @param tips 游览提示
 */
public record AttractionDetail(
        Long attractionId,
        String name,
        String city,
        String address,
        String category,
        List<String> tags,
        BigDecimal latitude,
        BigDecimal longitude,
        BigDecimal ticketPrice,
        String openInfo,
        BigDecimal suggestedHours,
        boolean reservationRequired,
        String reservationNote,
        String closedNotice,
        LocalDate visitDate,
        List<String> tips) {

    /**
     * 规范化构造。
     */
    public AttractionDetail {
        tags = tags == null ? List.of() : List.copyOf(tags);
        tips = tips == null ? List.of() : List.copyOf(tips);
    }
}
