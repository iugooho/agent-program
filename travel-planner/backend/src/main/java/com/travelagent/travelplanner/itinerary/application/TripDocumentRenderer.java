package com.travelagent.travelplanner.itinerary.application;

import com.travelagent.travelplanner.itinerary.api.BudgetSummaryResponse;
import com.travelagent.travelplanner.itinerary.api.DayPlanResponse;
import com.travelagent.travelplanner.itinerary.api.EvidenceResponse;
import com.travelagent.travelplanner.itinerary.api.ItineraryItemResponse;
import com.travelagent.travelplanner.itinerary.api.ItineraryResponse;
import com.travelagent.travelplanner.itinerary.api.TripPlanResponse;
import com.travelagent.travelplanner.itinerary.api.TripRequestResponse;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 行程文档渲染器：把一份行程渲染成 Markdown 或可打印的 HTML。
 *
 * <p>为什么不加 PDF 依赖：项目里现在没有 PDF 库，为了一个导出功能引一堆二进制依赖不划算；
 * 导出的 HTML 自带 A4 打印样式，浏览器「打印 → 另存为 PDF」就是 PDF，排版还更好控。</p>
 */
@Component
public class TripDocumentRenderer {

    private static final DateTimeFormatter DAY_FORMAT = DateTimeFormatter.ofPattern("M 月 d 日");
    private static final DateTimeFormatter CLOCK_FORMAT = DateTimeFormatter.ofPattern("HH:mm");

    /**
     * 渲染 Markdown 文档。
     *
     * @param plan 一份完整行程
     * @return Markdown 文本
     */
    public String renderMarkdown(TripPlanResponse plan) {
        ItineraryResponse itinerary = plan.itinerary();
        TripRequestResponse request = plan.request();
        StringBuilder builder = new StringBuilder(512);
        builder.append("# ").append(text(itinerary == null ? null : itinerary.title(), "旅行计划")).append('\n');
        builder.append('\n');
        if (request != null) {
            builder.append("> ").append(text(request.departureCity(), "—")).append(" → ")
                    .append(String.join("、", nullSafe(request.destinations()))).append(" · ")
                    .append(request.days()).append(" 天 · ").append(request.travelers()).append(" 人 · 预算 ")
                    .append(money(request.budget())).append('\n');
            builder.append('\n');
        }
        if (itinerary != null) {
            builder.append("预计总费用：**").append(money(itinerary.totalBudget())).append("**\n\n");
            appendMarkdownBudget(builder, itinerary.budgetSummary());
            builder.append("## 行程安排\n\n");
            for (DayPlanResponse day : nullSafe(itinerary.days())) {
                appendMarkdownDay(builder, day);
            }
            appendMarkdownList(builder, "出行提醒", itinerary.warnings(), "- ");
            appendMarkdownEvidences(builder, itinerary.evidences());
        }
        builder.append("\n---\n\n").append("由 Travel Planner 智能体生成 · ")
                .append(LocalDate.now().format(DAY_FORMAT)).append('\n');
        return builder.toString();
    }

    /**
     * 渲染独立的 HTML 文档（自带 A4 打印样式，浏览器打印即可另存为 PDF）。
     *
     * @param plan 一份完整行程
     * @return 完整 HTML 文本
     */
    public String renderHtml(TripPlanResponse plan) {
        ItineraryResponse itinerary = plan.itinerary();
        TripRequestResponse request = plan.request();
        String title = text(itinerary == null ? null : itinerary.title(), "旅行计划");
        StringBuilder html = new StringBuilder(4096);
        html.append("""
                <!DOCTYPE html>
                <html lang="zh-CN">
                <head>
                <meta charset="UTF-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                """);
        html.append("<title>").append(escape(title)).append("</title>\n<style>\n");
        html.append(STYLE);
        html.append("</style>\n</head>\n<body>\n<main class=\"sheet\">\n");

        html.append("<section class=\"cover\">\n");
        html.append("<p class=\"eyebrow\">TRAVEL PLAN</p>\n");
        html.append("<h1>").append(escape(title)).append("</h1>\n");
        html.append("<div class=\"meta\">\n");
        if (request != null) {
            html.append(chip("route", text(request.departureCity(), "—") + " → "
                    + String.join("、", nullSafe(request.destinations()))));
            html.append(chip("days", request.days() + " 天"));
            html.append(chip("people", request.travelers() + " 人"));
            html.append(chip("budget", "预算 " + money(request.budget())));
            html.append(chip("start", request.startDate() == null ? "日期待定"
                    : request.startDate().format(DAY_FORMAT) + " 出发"));
        }
        html.append("</div>\n</section>\n");

        html.append("<section class=\"body\">\n");
        if (itinerary != null) {
            html.append("<div class=\"total\">\n<p>预计总费用</p>\n<strong>")
                    .append(escape(money(itinerary.totalBudget()))).append("</strong>\n</div>\n");
            html.append("<div class=\"budget\">\n");
            appendHtmlBudgetCard(html, "景点门票", itinerary.budgetSummary() == null
                    ? null : itinerary.budgetSummary().attractions());
            appendHtmlBudgetCard(html, "餐饮", itinerary.budgetSummary() == null
                    ? null : itinerary.budgetSummary().food());
            appendHtmlBudgetCard(html, "住宿与市内交通", itinerary.budgetSummary() == null
                    ? null : itinerary.budgetSummary().accommodationAndTransport());
            html.append("</div>\n");

            html.append("<h2 class=\"section\">行程安排</h2>\n");
            for (DayPlanResponse day : nullSafe(itinerary.days())) {
                appendHtmlDay(html, day);
            }
            appendHtmlNotes(html, itinerary);
        }
        html.append("<footer class=\"foot\">由 Travel Planner 智能体生成 · ")
                .append(escape(LocalDate.now().format(DAY_FORMAT))).append("</footer>\n");
        html.append("</section>\n</main>\n</body>\n</html>\n");
        return html.toString();
    }

    /** 页面样式：深蓝到亮蓝的封面渐变 + 卡片式行程 + A4 打印适配。 */
    private static final String STYLE = """
            :root {
              --ink: #0f172a; --muted: #64748b; --line: #e5eaf3;
              --brand: #1d4ed8; --soft: #eff6ff;
            }
            * { box-sizing: border-box; }
            body {
              margin: 0; padding: 40px 18px; background: #f1f5fb; color: var(--ink);
              font-family: "PingFang SC", "Microsoft YaHei", system-ui, -apple-system, "Segoe UI", sans-serif;
              line-height: 1.72; -webkit-print-color-adjust: exact; print-color-adjust: exact;
            }
            .sheet {
              max-width: 880px; margin: 0 auto; background: #fff; border-radius: 24px;
              box-shadow: 0 30px 80px rgb(15 23 42 / 12%); overflow: hidden;
            }
            .cover { position: relative; overflow: hidden; padding: 46px 48px 40px; color: #fff;
              background: linear-gradient(135deg, #0b2a6f 0%, #1d4ed8 52%, #38bdf8 100%); }
            .cover::after { content: ""; position: absolute; right: -110px; top: -150px; width: 380px;
              height: 380px; border-radius: 50%;
              background: radial-gradient(circle, rgb(255 255 255 / 32%), transparent 66%); }
            .eyebrow { margin: 0 0 12px; font-size: 12px; letter-spacing: .24em; opacity: .9; }
            .cover h1 { margin: 0; font-size: 34px; line-height: 1.28; letter-spacing: .4px; }
            .meta { display: flex; flex-wrap: wrap; gap: 10px; margin-top: 22px; }
            .chip { display: inline-flex; align-items: center; gap: 6px; padding: 7px 14px; font-size: 13px;
              border-radius: 999px; background: rgb(255 255 255 / 16%); border: 1px solid rgb(255 255 255 / 26%);
              backdrop-filter: blur(6px); }
            .body { padding: 34px 48px 46px; }
            .total { display: flex; align-items: baseline; gap: 14px; padding-bottom: 18px;
              border-bottom: 1px solid var(--line); }
            .total p { margin: 0; color: var(--muted); font-size: 13px; }
            .total strong { font-size: 30px; color: var(--brand); letter-spacing: .5px; }
            .budget { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; margin: 20px 0 8px; }
            .budget-card { padding: 16px 18px; border-radius: 14px; background: #f8fafc; border: 1px solid var(--line); }
            .budget-card span { display: block; color: var(--muted); font-size: 12px; }
            .budget-card strong { font-size: 19px; }
            .section { margin: 34px 0 14px; font-size: 19px; }
            .day { margin-bottom: 18px; padding: 20px 22px; border: 1px solid var(--line); border-radius: 18px;
              background: #fff; box-shadow: 0 10px 30px rgb(15 23 42 / 5%); }
            .day-head { display: flex; align-items: baseline; gap: 12px; margin-bottom: 6px; }
            .day-no { font-size: 12px; font-weight: 800; letter-spacing: .16em; color: var(--brand); }
            .day-head h3 { margin: 0; font-size: 17px; }
            .day-head .city { color: var(--muted); font-size: 13px; }
            ul.items { margin: 8px 0 0; padding: 0; list-style: none; }
            li.item { display: grid; grid-template-columns: 96px minmax(0, 1fr) auto; gap: 14px;
              padding: 13px 0; border-bottom: 1px solid var(--line); }
            li.item:last-child { border-bottom: 0; }
            .clock { font-variant-numeric: tabular-nums; color: var(--muted); font-size: 13px; padding-top: 2px; }
            .item-main strong { display: block; font-size: 15px; }
            .item-main .tag { display: inline-block; margin-top: 3px; padding: 1px 8px; font-size: 11px;
              color: var(--brand); background: var(--soft); border-radius: 999px; }
            .item-main .where { color: var(--muted); font-size: 12px; margin-left: 6px; }
            .item-main .note { color: var(--muted); font-size: 12.5px; margin: 4px 0 0; }
            .price { color: #0f766e; font-weight: 700; font-size: 14px; white-space: nowrap; }
            .day-note { margin: 12px 0 0; padding: 10px 14px; border-radius: 12px; font-size: 13px;
              color: #9a3412; background: #fff7ed; }
            .panels { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; margin-top: 30px; }
            .panel { padding: 18px 20px; border-radius: 16px; background: #f8fafc; border: 1px solid var(--line); }
            .panel h4 { margin: 0 0 8px; font-size: 14px; letter-spacing: .04em; }
            .panel p { margin: 0 0 6px; color: var(--muted); font-size: 13px; }
            .foot { margin-top: 34px; padding-top: 16px; border-top: 1px solid var(--line);
              color: var(--muted); font-size: 12px; text-align: center; }
            @media print {
              body { background: #fff; padding: 0; }
              .sheet { box-shadow: none; border-radius: 0; max-width: none; }
              .day { break-inside: avoid; box-shadow: none; }
            }
            @media (max-width: 720px) {
              .body { padding: 24px 22px 30px; }
              .budget, .panels { grid-template-columns: 1fr; }
              li.item { grid-template-columns: 80px minmax(0, 1fr); }
              .price { grid-column: 2; }
            }
            """;

    private void appendMarkdownBudget(StringBuilder builder, BudgetSummaryResponse summary) {
        if (summary == null) {
            return;
        }
        builder.append("## 预算拆分\n\n");
        builder.append("| 项目 | 金额 |\n|---|---|\n");
        builder.append("| 景点门票 | ").append(money(summary.attractions())).append(" |\n");
        builder.append("| 餐饮 | ").append(money(summary.food())).append(" |\n");
        builder.append("| 住宿与市内交通 | ").append(money(summary.accommodationAndTransport())).append(" |\n");
        builder.append("| 合计 | ").append(money(summary.total())).append(" |\n\n");
    }

    private void appendMarkdownDay(StringBuilder builder, DayPlanResponse day) {
        builder.append("### DAY ").append(day.dayNumber()).append(" · ")
                .append(day.date() == null ? "" : day.date().format(DAY_FORMAT)).append(" · ")
                .append(text(day.city(), "—")).append("\n\n");
        for (ItineraryItemResponse item : nullSafe(day.items())) {
            builder.append("- **").append(clock(item.startTime())).append('–').append(clock(item.endTime()))
                    .append("** ").append(text(item.title(), "—"))
                    .append("（").append(text(item.type(), "安排"));
            if (item.location() != null && !item.location().isBlank()) {
                builder.append(" · ").append(item.location());
            }
            builder.append("）").append(money(item.estimatedCost())).append('\n');
            if (item.notes() != null && !item.notes().isBlank()) {
                builder.append("  - ").append(item.notes()).append('\n');
            }
        }
        builder.append('\n');
        for (String note : nullSafe(day.notes())) {
            builder.append("> ").append(note).append('\n');
        }
        if (!nullSafe(day.notes()).isEmpty()) {
            builder.append('\n');
        }
    }

    private void appendMarkdownList(StringBuilder builder, String heading, List<String> values, String prefix) {
        if (values == null || values.isEmpty()) {
            return;
        }
        builder.append("## ").append(heading).append("\n\n");
        for (String value : values) {
            builder.append(prefix).append(value).append('\n');
        }
        builder.append('\n');
    }

    private void appendMarkdownEvidences(StringBuilder builder, List<EvidenceResponse> evidences) {
        if (evidences == null || evidences.isEmpty()) {
            return;
        }
        builder.append("## 数据来源\n\n");
        for (EvidenceResponse evidence : evidences) {
            builder.append("- ").append(text(evidence.source(), "—")).append(" · ")
                    .append(text(evidence.description(), "")).append('\n');
        }
        builder.append('\n');
    }

    private void appendHtmlBudgetCard(StringBuilder html, String label, BigDecimal value) {
        html.append("<div class=\"budget-card\"><span>").append(escape(label)).append("</span><strong>")
                .append(escape(money(value))).append("</strong></div>\n");
    }

    private void appendHtmlDay(StringBuilder html, DayPlanResponse day) {
        html.append("<article class=\"day\">\n<div class=\"day-head\"><span class=\"day-no\">DAY ")
                .append(day.dayNumber()).append("</span><h3>")
                .append(escape(day.date() == null ? "" : day.date().format(DAY_FORMAT)))
                .append("</h3><span class=\"city\">").append(escape(text(day.city(), ""))).append("</span></div>\n");
        html.append("<ul class=\"items\">\n");
        for (ItineraryItemResponse item : nullSafe(day.items())) {
            html.append("<li class=\"item\">\n<div class=\"clock\">").append(escape(clock(item.startTime())))
                    .append('–').append(escape(clock(item.endTime()))).append("</div>\n<div class=\"item-main\"><strong>")
                    .append(escape(text(item.title(), "—"))).append("</strong><span class=\"tag\">")
                    .append(escape(text(item.type(), "安排"))).append("</span>");
            if (item.location() != null && !item.location().isBlank()) {
                html.append("<span class=\"where\">").append(escape(item.location())).append("</span>");
            }
            if (item.notes() != null && !item.notes().isBlank()) {
                html.append("<p class=\"note\">").append(escape(item.notes())).append("</p>");
            }
            html.append("</div>\n<div class=\"price\">").append(escape(money(item.estimatedCost())))
                    .append("</div>\n</li>\n");
        }
        html.append("</ul>\n");
        for (String note : nullSafe(day.notes())) {
            html.append("<p class=\"day-note\">").append(escape(note)).append("</p>\n");
        }
        html.append("</article>\n");
    }

    private void appendHtmlNotes(StringBuilder html, ItineraryResponse itinerary) {
        html.append("<div class=\"panels\">\n<div class=\"panel\">\n<h4>出行提醒</h4>\n");
        if (nullSafe(itinerary.warnings()).isEmpty()) {
            html.append("<p>暂无特别提醒，按计划出行即可。</p>\n");
        } else {
            for (String warning : itinerary.warnings()) {
                html.append("<p>· ").append(escape(warning)).append("</p>\n");
            }
        }
        html.append("</div>\n<div class=\"panel\">\n<h4>数据来源</h4>\n");
        if (nullSafe(itinerary.evidences()).isEmpty()) {
            html.append("<p>当前使用降级数据，请在出行前复查。</p>\n");
        } else {
            for (EvidenceResponse evidence : itinerary.evidences()) {
                html.append("<p>· ").append(escape(text(evidence.source(), "—"))).append(" · ")
                        .append(escape(text(evidence.description(), ""))).append("</p>\n");
            }
        }
        html.append("</div>\n</div>\n");
    }

    private static String chip(String key, String value) {
        return "<span class=\"chip\" data-key=\"" + escape(key) + "\">" + escape(value) + "</span>\n";
    }

    private static String clock(LocalTime time) {
        return time == null ? "--:--" : time.format(CLOCK_FORMAT);
    }

    private static String money(BigDecimal value) {
        if (value == null) {
            return "¥0";
        }
        return "¥" + value.stripTrailingZeros().toPlainString();
    }

    private static String text(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static <T> List<T> nullSafe(List<T> values) {
        return values == null ? List.of() : values;
    }

    /** HTML 转义，避免行程里的用户文本把文档结构冲坏。 */
    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
