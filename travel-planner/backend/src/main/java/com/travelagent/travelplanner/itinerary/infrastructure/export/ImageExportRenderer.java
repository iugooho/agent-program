package com.travelagent.travelplanner.itinerary.infrastructure.export;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.itinerary.application.engine.ExportRenderRequest;
import com.travelagent.travelplanner.itinerary.application.engine.ExportRenderer;
import com.travelagent.travelplanner.itinerary.application.engine.RenderedDocument;
import com.travelagent.travelplanner.itinerary.domain.plan.BudgetBreakdown;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportFileType;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItem;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryWarning;
import com.travelagent.travelplanner.itinerary.domain.plan.TripDayPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import org.springframework.stereotype.Component;

/**
 * 长图导出：把行程渲染成一张纵向 PNG，便于微信直接转发。
 *
 * <p>只依赖 JDK 自带的 AWT 与 ImageIO，无需额外图形库；运行在 headless 模式下也可用。</p>
 */
@Component
public class ImageExportRenderer implements ExportRenderer {

    private static final int WIDTH = 1080;
    private static final int MARGIN = 56;
    private static final int CONTENT_WIDTH = WIDTH - MARGIN * 2;
    private static final Color BACKGROUND = new Color(248, 249, 251);
    private static final Color CARD = Color.WHITE;
    private static final Color PRIMARY = new Color(32, 96, 176);
    private static final Color TEXT = new Color(38, 45, 56);
    private static final Color MUTED = new Color(120, 130, 145);
    private static final Color DIVIDER = new Color(228, 232, 238);

    /**
     * 导出类型。
     *
     * @return 长图类型
     */
    @Override
    public ExportFileType type() {
        return ExportFileType.IMAGE;
    }

    /**
     * 渲染 PNG 长图。
     *
     * @param request 渲染请求
     * @return 渲染结果
     */
    @Override
    public RenderedDocument render(ExportRenderRequest request) {
        TripItinerary itinerary = request.content();
        List<RenderLine> lines = layout(itinerary);
        int height = 0;
        for (RenderLine line : lines) {
            height += line.height();
        }
        height = Math.min(Math.max(height + MARGIN * 2, 1200), 16000);
        BufferedImage image = new BufferedImage(WIDTH, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                    RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setColor(BACKGROUND);
            graphics.fillRect(0, 0, WIDTH, height);
            int y = MARGIN;
            for (RenderLine line : lines) {
                line.paint(graphics, y);
                y += line.height();
            }
        } finally {
            graphics.dispose();
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", output);
        } catch (IOException exception) {
            throw new BusinessException(ErrorCode.EXPORT_RENDER_FAILED, "长图编码失败");
        }
        return new RenderedDocument(output.toByteArray(), "image/png",
                request.fileName(), ExportFileType.IMAGE.extension());
    }

    private List<RenderLine> layout(TripItinerary itinerary) {
        List<RenderLine> lines = new ArrayList<>();
        lines.add(new TextLine(text(itinerary.title(), "我的行程"), 44, Font.BOLD, PRIMARY, 30));
        String meta = itinerary.totalDays() + " 天 · " + itinerary.travelers() + " 人 · "
                + (itinerary.startDate() == null ? "日期待定" : itinerary.startDate().toString());
        lines.add(new TextLine(meta, 26, Font.PLAIN, MUTED, 22));
        if (!itinerary.destinations().isEmpty()) {
            lines.add(new TextLine("目的地：" + String.join("、", itinerary.destinations()),
                    26, Font.PLAIN, TEXT, 22));
        }
        lines.add(new SpaceLine(16));
        BudgetBreakdown budget = itinerary.budget();
        if (budget != null) {
            lines.add(new CardLine("预算合计 " + money(budget.total()) + " 元",
                    "人均 " + money(budget.perPerson()) + " 元 · 交通 " + money(budget.transport())
                            + " / 住宿 " + money(budget.accommodation()) + " / 门票 " + money(budget.tickets())
                            + " / 餐饮 " + money(budget.meals()) + " / 其他 " + money(budget.others())));
        }
        for (TripDayPlan day : itinerary.days()) {
            String header = "Day " + day.dayNo()
                    + (day.city() == null || day.city().isBlank() ? "" : " · " + day.city())
                    + (day.date() == null ? "" : " · " + day.date());
            lines.add(new TextLine(header, 32, Font.BOLD, PRIMARY, 26));
            if (day.transport() != null) {
                lines.add(new TextLine("行程衔接 " + text(day.transport().fromCity(), "")
                        + " → " + text(day.transport().toCity(), "") + " "
                        + text(day.transport().departTime(), "") + "-" + text(day.transport().arriveTime(), ""),
                        24, Font.PLAIN, MUTED, 20));
            }
            for (ItineraryItem item : day.items()) {
                String cost = item.cost() == null || item.cost().compareTo(BigDecimal.ZERO) <= 0
                        ? ""
                        : "  ¥" + money(item.cost());
                lines.add(new ItemLine(timeRange(item), item.title() + cost));
            }
            if (day.hotel() != null && !day.hotel().isEmpty()) {
                lines.add(new TextLine("住宿 " + day.hotel().name()
                        + (day.hotel().nightlyCost() == null ? "" : "  ¥" + money(day.hotel().nightlyCost()) + "/晚"),
                        24, Font.PLAIN, TEXT, 22));
            }
            if (day.dayTips() != null && !day.dayTips().isBlank()) {
                lines.add(new TipLine(day.dayTips()));
            }
            lines.add(new SpaceLine(14));
        }
        if (!itinerary.warnings().isEmpty()) {
            lines.add(new TextLine("出行提醒", 30, Font.BOLD, PRIMARY, 24));
            for (ItineraryWarning warning : itinerary.warnings()) {
                lines.add(new TextLine("· " + warning.message(), 22, Font.PLAIN, MUTED, 20));
            }
        }
        if (!itinerary.evidences().isEmpty()) {
            lines.add(new SpaceLine(10));
            String sources = itinerary.evidences().get(0).source();
            lines.add(new TextLine("数据来源：" + sources + " 等 " + itinerary.evidences().size() + " 项",
                    20, Font.PLAIN, MUTED, 18));
        }
        return lines;
    }

    private static Font font(int size, int style) {
        return new Font("SansSerif", style, size);
    }

    private static String money(BigDecimal value) {
        return value == null ? "0.00" : value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    private static String timeRange(ItineraryItem item) {
        String start = item.startTime() == null ? "" : item.startTime();
        String end = item.endTime() == null ? "" : item.endTime();
        if (start.isEmpty() && end.isEmpty()) {
            return "--:--";
        }
        return start + "-" + end;
    }

    private static String text(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    /** 可绘制的一行。 */
    private interface RenderLine {

        int height();

        void paint(Graphics2D graphics, int top);
    }

    /** 单行文本。 */
    private record TextLine(String text, int fontSize, int style, Color color, int height)
            implements RenderLine {

        @Override
        public void paint(Graphics2D graphics, int top) {
            graphics.setFont(font(fontSize, style));
            graphics.setColor(color);
            List<String> segments = wrap(text, graphics, CONTENT_WIDTH);
            int offset = top + fontSize;
            for (String segment : segments) {
                graphics.drawString(segment, MARGIN, offset);
                offset += fontSize + 8;
            }
        }

        @Override
        public int height() {
            return height;
        }
    }

    /** 卡片式摘要行。 */
    private record CardLine(String title, String detail) implements RenderLine {

        @Override
        public int height() {
            return 108;
        }

        @Override
        public void paint(Graphics2D graphics, int top) {
            graphics.setColor(CARD);
            graphics.fillRoundRect(MARGIN, top, CONTENT_WIDTH, 88, 16, 16);
            graphics.setColor(PRIMARY);
            graphics.setFont(font(30, Font.BOLD));
            graphics.drawString(title, MARGIN + 24, top + 40);
            graphics.setColor(MUTED);
            graphics.setFont(font(20, Font.PLAIN));
            graphics.drawString(detail, MARGIN + 24, top + 70);
        }
    }

    /** 时间 + 标题的明细行。 */
    private record ItemLine(String time, String title) implements RenderLine {

        @Override
        public int height() {
            return 44;
        }

        @Override
        public void paint(Graphics2D graphics, int top) {
            graphics.setColor(PRIMARY);
            graphics.setFont(font(22, Font.BOLD));
            graphics.drawString(time, MARGIN, top + 28);
            graphics.setColor(TEXT);
            graphics.setFont(font(24, Font.PLAIN));
            graphics.drawString(title, MARGIN + 190, top + 28);
            graphics.setColor(DIVIDER);
            graphics.drawLine(MARGIN, top + 40, MARGIN + CONTENT_WIDTH, top + 40);
        }
    }

    /** 提示块。 */
    private record TipLine(String text) implements RenderLine {

        @Override
        public int height() {
            return 60;
        }

        @Override
        public void paint(Graphics2D graphics, int top) {
            graphics.setColor(new Color(240, 244, 250));
            graphics.fillRoundRect(MARGIN, top, CONTENT_WIDTH, 48, 12, 12);
            graphics.setColor(MUTED);
            graphics.setFont(font(20, Font.PLAIN));
            graphics.drawString(text, MARGIN + 16, top + 30);
        }
    }

    /** 竖直留白。 */
    private record SpaceLine(int height) implements RenderLine {

        @Override
        public void paint(Graphics2D graphics, int top) {
            // 留白无需绘制
        }
    }

    private static List<String> wrap(String text, Graphics2D graphics, int maxWidth) {
        List<String> result = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return result;
        }
        StringBuilder current = new StringBuilder();
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            current.append(character);
            if (graphics.getFontMetrics().stringWidth(current.toString()) > maxWidth) {
                current.deleteCharAt(current.length() - 1);
                result.add(current.toString());
                current.setLength(0);
                current.append(character);
            }
        }
        if (current.length() > 0) {
            result.add(current.toString());
        }
        return result;
    }

    /**
     * 预览用的文本摘要，便于测试断言内容一致。
     *
     * @param itinerary 行程
     * @return 关键文本
     */
    public static String digest(TripItinerary itinerary) {
        return new String(text(itinerary.title(), "我的行程").getBytes(StandardCharsets.UTF_8),
                StandardCharsets.UTF_8);
    }
}
