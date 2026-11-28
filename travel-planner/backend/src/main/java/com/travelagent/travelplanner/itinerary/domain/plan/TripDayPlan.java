package com.travelagent.travelplanner.itinerary.domain.plan;

import java.util.ArrayList;
import java.util.List;

/**
 * 单日行程。
 *
 * @param dayNo 天序号，从 1 开始
 * @param date 出行日期，格式 yyyy-MM-dd
 * @param city 当日所在城市
 * @param hotel 当晚住宿快照
 * @param hotelCandidates 可替换的住宿候选
 * @param transport 当天城际交通
 * @param intensity 当天强度
 * @param items 当天明细，按顺序排列
 * @param dayTips 当天提示
 */
public record TripDayPlan(
        int dayNo,
        String date,
        String city,
        HotelPlan hotel,
        List<HotelPlan> hotelCandidates,
        TransportPlan transport,
        IntensityLevel intensity,
        List<ItineraryItem> items,
        String dayTips) {

    /**
     * 紧凑构造，保证集合字段非空。
     */
    public TripDayPlan {
        hotelCandidates = hotelCandidates == null ? List.of() : List.copyOf(hotelCandidates);
        items = items == null ? List.of() : List.copyOf(items);
        intensity = intensity == null ? IntensityLevel.BALANCED : intensity;
    }

    /**
     * 创建只含日期与城市的空天。
     *
     * @param dayNo 天序号
     * @param date 日期
     * @param city 城市
     * @return 单日行程
     */
    public static TripDayPlan empty(int dayNo, String date, String city) {
        return new TripDayPlan(dayNo, date, city, null, List.of(), null, IntensityLevel.BALANCED, List.of(), null);
    }

    /**
     * 返回替换明细后的新天。
     *
     * @param newItems 新明细
     * @return 新天
     */
    public TripDayPlan withItems(List<ItineraryItem> newItems) {
        return new TripDayPlan(dayNo, date, city, hotel, hotelCandidates, transport, intensity, newItems, dayTips);
    }

    /**
     * 返回替换住宿后的新天。
     *
     * @param newHotel 新住宿
     * @return 新天
     */
    public TripDayPlan withHotel(HotelPlan newHotel) {
        return new TripDayPlan(dayNo, date, city, newHotel, hotelCandidates, transport, intensity, items, dayTips);
    }

    /**
     * 返回替换交通后的新天。
     *
     * @param newTransport 新交通
     * @return 新天
     */
    public TripDayPlan withTransport(TransportPlan newTransport) {
        return new TripDayPlan(dayNo, date, city, hotel, hotelCandidates, newTransport, intensity, items, dayTips);
    }

    /**
     * 返回替换每日强度后的新天。
     *
     * @param newIntensity 新强度
     * @return 新天
     */
    public TripDayPlan withIntensity(IntensityLevel newIntensity) {
        return new TripDayPlan(dayNo, date, city, hotel, hotelCandidates, transport, newIntensity, items, dayTips);
    }

    /**
     * 返回替换提示后的新天。
     *
     * @param newTips 新提示
     * @return 新天
     */
    public TripDayPlan withTips(String newTips) {
        return new TripDayPlan(dayNo, date, city, hotel, hotelCandidates, transport, intensity, items, newTips);
    }

    /**
     * 统计当天景点数量。
     *
     * @return 景点数量
     */
    public int attractionCount() {
        return (int) items.stream().filter(item -> item.type() == ItineraryItemType.ATTRACTION).count();
    }

    /**
     * 统计当天活动时长（分钟）。
     *
     * @return 活动时长
     */
    public int activeMinutes() {
        return items.stream().mapToInt(ItineraryItem::durationMinutes).sum();
    }

    /**
     * 返回重排顺序后的明细列表。
     *
     * @return 顺序连续的明细
     */
    public List<ItineraryItem> resequenced() {
        List<ItineraryItem> result = new ArrayList<>(items.size());
        int seq = 1;
        for (ItineraryItem item : items) {
            result.add(item.moveTo(dayNo, seq));
            seq++;
        }
        return List.copyOf(result);
    }
}
