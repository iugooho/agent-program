package com.travelagent.travelplanner.itinerary.infrastructure.export;

import com.travelagent.travelplanner.itinerary.application.engine.ExportRenderRequest;
import com.travelagent.travelplanner.itinerary.application.engine.ExportRenderer;
import com.travelagent.travelplanner.itinerary.application.engine.RenderedDocument;
import com.travelagent.travelplanner.itinerary.domain.plan.BudgetBreakdown;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportFileType;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItem;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryWarning;
import com.travelagent.travelplanner.itinerary.domain.plan.TripDayPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * 微信长文导出：生成适合公众号/聊天窗口粘贴的 Markdown 文本。
 */
@Component
public class LongTextExportRenderer implements ExportRenderer {

    /**
     * 导出类型。
     *
     * @return 长文类型
     */
    @Override
    public ExportFileType type() {
        return ExportFileType.LONGTEXT;
    }

    /**
     * 渲染 Markdown 长文。
     *
     * @param request 渲染请求
     * @return 渲染结果
     */
    @Override
    public RenderedDocument render(ExportRenderRequest request) {
        TripItinerary itinerary = request.content();
        StringBuilder builder = new StringBuilder(2048);
        builder.append("# ").append(text(itinerary.title(), "我的行程")).append('\n').append('\n');
        if (itinerary.summary() != null && !itinerary.summary().isBlank()) {
            builder.append("> ").append(itinerary.summary().trim()).append('\n').append('\n');
        }
        builder.append("- 出行日期：").append(dateText(itinerary)).append('\n');
        builder.append("- 行程天数：").append(itinerary.totalDays()).append(" 天\n");
        builder.append("- 出行人数：").append(itinerary.travelers()).append(" 人\n");
        if (!itinerary.destinations().isEmpty()) {
            builder.append("- 目的地：").append(String.join("、", itinerary.destinations())).append('\n');
        }
        BudgetBreakdown budget = itinerary.budget();
        if (budget != null) {
            builder.append("- 预算合计：").append(money(budget.total())).append(" 元（人均 ")
                    .append(money(budget.perPerson())).append(" 元）\n");
        }
        builder.append('\n');
        for (TripDayPlan day : itinerary.days()) {
            builder.append("## Day ").append(day.dayNo());
            if (day.date() != null) {
                builder.append(" · ").append(day.date());
            }
            if (day.city() != null && !day.city().isBlank()) {
                builder.append(" · ").append(day.city());
            }
            builder.append('\n').append('\n');
            if (day.transport() != null) {
                builder.append("- 🚄 ").append(text(day.transport().mode(), "交通"))
                        .append(' ').append(text(day.transport().fromCity(), ""))
                        .append(" → ").append(text(day.transport().toCity(), ""))
                        .append(' ').append(text(day.transport().departTime(), ""))
                        .append('-').append(text(day.transport().arriveTime(), ""))
                        .append('\n');
            }
            for (ItineraryItem item : day.items()) {
                builder.append("- ").append(timeRange(item)).append(' ').append(symbol(item))
                        .append(' ').append(item.title());
                if (item.location() != null && !item.location().isBlank()) {
                    builder.append("（").append(item.location()).append("）");
                }
                if (item.cost() != null && item.cost().compareTo(BigDecimal.ZERO) > 0) {
                    builder.append(" 约 ").append(money(item.cost())).append(" 元");
                }
                builder.append('\n');
            }
            if (day.hotel() != null && !day.hotel().isEmpty()) {
                builder.append("- 🏨 住宿：").append(day.hotel().name());
                if (day.hotel().nightlyCost() != null) {
                    builder.append(" 约 ").append(money(day.hotel().nightlyCost())).append(" 元/晚");
                }
                builder.append('\n');
            }
            if (day.dayTips() != null && !day.dayTips().isBlank()) {
                builder.append('\n').append("> 提示：").append(day.dayTips().trim()).append('\n');
            }
            builder.append('\n');
        }
        if (budget != null) {
            builder.append("## 预算明细").append('\n').append('\n');
            builder.append("| 类别 | 金额 |").append('\n');
            builder.append("| --- | --- |").append('\n');
            builder.append("| 交通 | ").append(money(budget.transport())).append(" |").append('\n');
            builder.append("| 住宿 | ").append(money(budget.accommodation())).append(" |").append('\n');
            builder.append("| 门票 | ").append(money(budget.tickets())).append(" |").append('\n');
            builder.append("| 餐饮 | ").append(money(budget.meals())).append(" |").append('\n');
            builder.append("| 其他 | ").append(money(budget.others())).append(" |").append('\n');
            builder.append("| **合计** | ").append(money(budget.total())).append(" |").append('\n');
            builder.append('\n');
            if (budget.suggestions() != null && !budget.suggestions().isEmpty()) {
                builder.append("### 预算建议").append('\n').append('\n');
                budget.suggestions().forEach(item -> builder.append("- ").append(item).append('\n'));
                builder.append('\n');
            }
        }
        if (!itinerary.warnings().isEmpty()) {
            builder.append("## 出行提醒").append('\n').append('\n');
            for (ItineraryWarning warning : itinerary.warnings()) {
                builder.append("- [").append(warning.level()).append("] ").append(warning.message()).append('\n');
            }
            builder.append('\n');
        }
        if (!itinerary.evidences().isEmpty()) {
            builder.append("## 数据来源").append('\n').append('\n');
            itinerary.evidences().forEach(item -> builder.append("- ").append(item.source())
                    .append("：").append(item.description()).append('\n'));
        }
        byte[] content = builder.toString().getBytes(StandardCharsets.UTF_8);
        return new RenderedDocument(content, "text/markdown; charset=UTF-8",
                request.fileName(), ExportFileType.LONGTEXT.extension());
    }

    private String dateText(TripItinerary itinerary) {
        if (itinerary.startDate() == null) {
            return "待定";
        }
        return itinerary.startDate() + " 起";
    }

    private String timeRange(ItineraryItem item) {
        String start = item.startTime() == null ? "" : item.startTime();
        String end = item.endTime() == null ? "" : item.endTime();
        if (start.isEmpty() && end.isEmpty()) {
            return "--:--";
        }
        return start + "-" + end;
    }

    private String symbol(ItineraryItem item) {
        return switch (item.type()) {
            case ATTRACTION -> "🎫";
            case MEAL -> "🍽️";
            case TRANSPORT -> "🚗";
            case HOTEL -> "🏨";
            case REST -> "😴";
            case SHOPPING -> "🛍️";
            default -> "📍";
        };
    }

    private String money(BigDecimal value) {
        return value == null ? "0.00" : value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    private String text(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    /**
     * 便于调试的文本预览。
     *
     * @param content 渲染内容
     * @return 预览文本
     */
    public static String preview(byte[] content) {
        return new String(content, StandardCharsets.UTF_8).lines().limit(5).collect(Collectors.joining("\n"));
    }
}
