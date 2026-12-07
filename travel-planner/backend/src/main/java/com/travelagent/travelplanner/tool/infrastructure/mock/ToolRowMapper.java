package com.travelagent.travelplanner.tool.infrastructure.mock;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.domain.tool.ToolDegradeReason;
import com.travelagent.travelplanner.domain.tool.ToolProvenance;
import com.travelagent.travelplanner.domain.tool.dto.AttractionDetail;
import com.travelagent.travelplanner.domain.tool.dto.AttractionSummary;
import com.travelagent.travelplanner.domain.tool.dto.GeoPoint;
import com.travelagent.travelplanner.domain.tool.dto.HotelItem;
import com.travelagent.travelplanner.tool.infrastructure.persistence.AttractionRow;
import com.travelagent.travelplanner.tool.infrastructure.persistence.HotelRow;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 行对象到领域模型的转换，以及「库里查到了」时的来源标注。
 *
 * <p>这一层把持久化层与工具层解耦：工具只认 {@code AttractionRow} / {@code HotelRow}，
 * 由这里统一处理 JSON 标签解析、时长文案换算、来源标注与免责文案。</p>
 */
final class ToolRowMapper {

    /** 时长文案里的小时数，例如 "2-3小时" 取 3、"4-6小时" 取 6。 */
    private static final Pattern HOURS = Pattern.compile("(\\d+(?:\\.\\d+)?)");

    /** "1天" 折算的小时数。 */
    private static final BigDecimal HOURS_PER_DAY = BigDecimal.valueOf(8);

    private static final ObjectMapper JSON = new ObjectMapper();

    private ToolRowMapper() {
    }

    /**
     * 景点行转摘要。
     *
     * @param row 数据库行
     * @return 景点摘要
     */
    static AttractionSummary toSummary(AttractionRow row) {
        return new AttractionSummary(
                row.id(),
                row.name(),
                row.city(),
                row.address(),
                row.category(),
                tags(row.tags()),
                row.latitude(),
                row.longitude(),
                row.ticket() == null ? null : row.ticket().setScale(2, RoundingMode.HALF_UP),
                suggestedHours(row.playDuration()),
                row.openInfo());
    }

    /**
     * 景点行转详情。
     *
     * @param row 数据库行
     * @param visitDate 到访日期
     * @return 景点详情
     */
    static AttractionDetail toDetail(AttractionRow row, LocalDate visitDate) {
        boolean reservationRequired = Boolean.TRUE.equals(row.reservationRequired());
        List<String> tips = new ArrayList<>();
        if (row.closedNotice() != null && !row.closedNotice().isBlank()) {
            tips.add(row.closedNotice());
        }
        if (reservationRequired) {
            tips.add("建议出行前 1-7 天在官方渠道确认预约名额");
        }
        if (visitDate != null && visitDate.getDayOfWeek().getValue() == 1) {
            tips.add("当日为周一，请确认是否例行闭馆");
        }
        return new AttractionDetail(
                row.id(),
                row.name(),
                row.city(),
                row.address(),
                row.category(),
                tags(row.tags()),
                row.latitude(),
                row.longitude(),
                row.ticket() == null ? null : row.ticket().setScale(2, RoundingMode.HALF_UP),
                row.openInfo(),
                suggestedHours(row.playDuration()),
                reservationRequired,
                row.reservationNote(),
                row.closedNotice(),
                visitDate,
                tips);
    }

    /**
     * 住宿行转条目。
     *
     * @param row 数据库行
     * @return 住宿条目
     */
    static HotelItem toHotel(HotelRow row) {
        return new HotelItem(
                row.id(),
                row.name(),
                row.city(),
                row.location(),
                row.pricePerNight(),
                row.score(),
                tags(row.tags()),
                row.latitude(),
                row.longitude(),
                row.recommendReason(),
                row.bookingUrl());
    }

    /**
     * 景点行转点位，供距离矩阵使用。
     *
     * @param row 数据库行
     * @return 点位
     */
    static GeoPoint toPoint(AttractionRow row) {
        return new GeoPoint(
                "attraction:" + row.id(), row.name(), row.latitude(), row.longitude());
    }

    /**
     * 行对象对应的来源标注：未降级，来源名取库里的 {@code source_name}。
     *
     * @param sourceName 库里记录的数据源名称，可能为空
     * @param queryTime 查询时刻
     * @param ttl 有效期时长
     * @return 来源标注
     */
    static ToolProvenance databaseProvenance(String sourceName, Instant queryTime, Duration ttl) {
        String name = sourceName == null || sourceName.isBlank() ? "本地数据库" : sourceName;
        return ToolProvenance.fresh(name, queryTime, queryTime.plus(ttl));
    }

    /**
     * 带价格免责文案的来源标注，住宿必须用它。
     *
     * @param sourceName 库里记录的数据源名称
     * @param queryTime 查询时刻
     * @param ttl 有效期时长
     * @return 来源标注
     */
    static ToolProvenance databasePricedProvenance(
            String sourceName, Instant queryTime, Duration ttl) {
        String name = sourceName == null || sourceName.isBlank() ? "本地数据库" : sourceName;
        return ToolProvenance.priced(name, null, queryTime, queryTime.plus(ttl));
    }

    /**
     * 回落到演示数据时的来源标注。
     *
     * @param fallbackReason 为什么回落
     * @return 来源标注
     */
    static ToolProvenance fallbackProvenance(ToolDegradeReason reason) {
        return ToolProvenance.degraded("本地演示数据", reason, Instant.now());
    }

    /**
     * 标签 JSON 转列表，解析失败按空列表处理。
     *
     * @param raw JSON 原文
     * @return 标签列表
     */
    static List<String> tags(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            return JSON.readValue(raw, new TypeReference<List<String>>() { });
        } catch (Exception ex) {
            return List.of();
        }
    }

    /**
     * 时长文案换算成小时。
     *
     * <p>"2-3小时" 取上限 3；"1天" 折 8 小时；纯数字按小时；无法识别时返回空。</p>
     *
     * @param text 时长文案
     * @return 小时数，可能为空
     */
    static BigDecimal suggestedHours(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        if (text.contains("天")) {
            return HOURS_PER_DAY;
        }
        Matcher matcher = HOURS.matcher(text);
        BigDecimal last = null;
        while (matcher.find()) {
            last = new BigDecimal(matcher.group(1));
        }
        return last;
    }

    /**
     * 取第一条来源名，用于同一批行的来源标注。
     *
     * @param rows 行列表
     * @return 来源名，列表为空时为 empty
     */
    static Optional<String> firstSourceName(List<AttractionRow> rows) {
        return rows.stream()
                .map(AttractionRow::sourceName)
                .filter(name -> name != null && !name.isBlank())
                .findFirst();
    }
}
