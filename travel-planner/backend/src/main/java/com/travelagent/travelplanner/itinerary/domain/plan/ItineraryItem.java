package com.travelagent.travelplanner.itinerary.domain.plan;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/**
 * 行程明细项。
 *
 * @param id 持久化主键，未落库时为 0
 * @param dayNo 所属天序号，从 1 开始
 * @param seq 天内顺序，从 1 开始
 * @param type 明细类型
 * @param title 标题
 * @param startTime 开始时间，格式 HH:mm
 * @param endTime 结束时间，格式 HH:mm
 * @param location 地点描述
 * @param cost 单人费用
 * @param fixed 是否为用户锁定项，重算时不可移动
 * @param notes 备注
 */
public record ItineraryItem(
        long id,
        int dayNo,
        int seq,
        ItineraryItemType type,
        String title,
        String startTime,
        String endTime,
        String location,
        BigDecimal cost,
        boolean fixed,
        String notes) {

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");

    /**
     * 创建未落库的明细项。
     *
     * @param dayNo 天序号
     * @param seq 天内顺序
     * @param type 类型
     * @param title 标题
     * @param startTime 开始时间
     * @param endTime 结束时间
     * @param cost 费用
     * @return 明细项
     */
    public static ItineraryItem of(
            int dayNo,
            int seq,
            ItineraryItemType type,
            String title,
            String startTime,
            String endTime,
            BigDecimal cost) {
        return new ItineraryItem(0L, dayNo, seq, type, title, startTime, endTime, null, cost, false, null);
    }

    /**
     * 返回同时调整天序号与顺序的新明细项。
     *
     * @param newDayNo 新的天序号
     * @param newSeq 新的顺序
     * @return 新明细项
     */
    public ItineraryItem moveTo(int newDayNo, int newSeq) {
        return new ItineraryItem(id, newDayNo, newSeq, type, title, startTime, endTime, location, cost, fixed, notes);
    }

    /**
     * 返回替换时间区间的新明细项。
     *
     * @param newStartTime 新的开始时间
     * @param newEndTime 新的结束时间
     * @return 新明细项
     */
    public ItineraryItem withTime(String newStartTime, String newEndTime) {
        return new ItineraryItem(id, dayNo, seq, type, title, newStartTime, newEndTime, location, cost, fixed, notes);
    }

    /**
     * 返回追加备注的新明细项。
     *
     * @param newNotes 新备注
     * @return 新明细项
     */
    public ItineraryItem withNotes(String newNotes) {
        return new ItineraryItem(id, dayNo, seq, type, title, startTime, endTime, location, cost, fixed, newNotes);
    }

    /**
     * 把开始时间换算为当天分钟数。
     *
     * @return 分钟数，时间缺失或格式错误时返回 -1
     */
    public int startMinutes() {
        return toMinutes(startTime);
    }

    /**
     * 把结束时间换算为当天分钟数。
     *
     * @return 分钟数，时间缺失或格式错误时返回 -1
     */
    public int endMinutes() {
        return toMinutes(endTime);
    }

    /**
     * 返回当天持续分钟数。
     *
     * @return 持续分钟数，时间不完整时返回 0
     */
    public int durationMinutes() {
        int start = startMinutes();
        int end = endMinutes();
        if (start < 0 || end < 0 || end <= start) {
            return 0;
        }
        return end - start;
    }

    /**
     * 判断两项时间是否重叠。
     *
     * @param other 另一项
     * @return true 表示时间区间重叠
     */
    public boolean overlaps(ItineraryItem other) {
        int start = startMinutes();
        int end = endMinutes();
        int otherStart = other.startMinutes();
        int otherEnd = other.endMinutes();
        if (start < 0 || end < 0 || otherStart < 0 || otherEnd < 0) {
            return false;
        }
        return start < otherEnd && otherStart < end;
    }

    /**
     * 把 HH:mm 文本换算为分钟数。
     *
     * @param time 时间文本
     * @return 分钟数，无法解析时返回 -1
     */
    public static int toMinutes(String time) {
        if (time == null || time.isBlank()) {
            return -1;
        }
        try {
            return LocalTime.parse(time.trim(), TIME_FORMAT).getHour() * 60
                    + LocalTime.parse(time.trim(), TIME_FORMAT).getMinute();
        } catch (RuntimeException exception) {
            return -1;
        }
    }

    /**
     * 把分钟数格式化为 HH:mm 文本。
     *
     * @param minutes 分钟数
     * @return 时间文本，越界时截断到当天边界
     */
    public static String formatMinutes(int minutes) {
        int clamped = Math.min(Math.max(minutes, 0), 24 * 60 - 1);
        return String.format("%02d:%02d", clamped / 60, clamped % 60);
    }

    /**
     * 空费用常量。
     *
     * @return 0 费用
     */
    public static BigDecimal zeroCost() {
        return BigDecimal.ZERO.setScale(2);
    }
}
