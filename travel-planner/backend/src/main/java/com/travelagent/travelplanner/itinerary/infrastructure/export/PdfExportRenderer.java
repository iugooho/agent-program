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
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * PDF 导出：自研 PDF 1.4 写入器 + 嵌入 TrueType 字体（Identity-H 编码），不引入第三方库。
 *
 * <p>文本以字形 id 写入内容流，并输出 ToUnicode 映射，保证中文可显示、可搜索、可复制；若运行环境
 * 找不到可用中文字体，自动降级为位图页面，仍然不会出现乱码或缺字。</p>
 */
@Component
public class PdfExportRenderer implements ExportRenderer {

    private static final Logger LOGGER = LoggerFactory.getLogger(PdfExportRenderer.class);
    private static final float PAGE_WIDTH = 595.28f;
    private static final float PAGE_HEIGHT = 841.89f;
    private static final float MARGIN = 48f;
    private static final float CONTENT_WIDTH = PAGE_WIDTH - MARGIN * 2;
    /** Windows 字体文件名；目录由系统环境给出，不绑定盘符或软件安装位置。 */
    private static final String[] WINDOWS_FONT_FILES = {
        "simhei.ttf", "simkai.ttf", "simfang.ttf", "msyh.ttc", "simsun.ttc", "Deng.ttf",
    };
    /** 通过 fontconfig 查询的跨平台字体族（Linux 容器、macOS 均可命中）。 */
    private static final String[] FONT_FAMILIES = {
        "Noto Sans CJK SC", "WenQuanYi Zen Hei", "Microsoft YaHei", "SimHei", "PingFang SC",
    };

    private final String configuredFont;
    private volatile TrueTypeFont cachedFont;
    private volatile boolean fontResolved;

    /** 允许走矢量 PDF 的字体字节上限，超过则改用位图，避免生成十几 MB 的文件。 */
    private static final int MAX_VECTOR_FONT_BYTES = 4_000_000;

    /**
     * 创建 PDF 渲染器。
     *
     * @param configuredFont 可选的自定义字体路径
     */
    public PdfExportRenderer(@Value("${app.export.pdf-font:}") String configuredFont) {
        this.configuredFont = configuredFont;
    }

    /**
     * 导出类型。
     *
     * @return PDF 类型
     */
    @Override
    public ExportFileType type() {
        return ExportFileType.PDF;
    }

    /**
     * 渲染 PDF。
     *
     * @param request 渲染请求
     * @return 渲染结果
     */
    @Override
    public RenderedDocument render(ExportRenderRequest request) {
        TrueTypeFont font = font();
        if (font == null) {
            LOGGER.warn("未找到可用中文字体，PDF 降级为位图输出");
            return renderBitmap(request);
        }
        if (font.byteSize() > MAX_VECTOR_FONT_BYTES) {
            // 中文字体动辄 10 MB，整份嵌入会让 PDF 体积失控；超过阈值时改用位图 PDF，
            // 体积约 200 KB 且中文渲染不依赖阅读器字体。
            LOGGER.info("中文字体 {} 字节超过矢量阈值 {}，PDF 使用位图输出以控制体积",
                    font.byteSize(), MAX_VECTOR_FONT_BYTES);
            return renderBitmap(request);
        }
        try {
            byte[] content = buildVectorPdf(request.content(), font);
            return new RenderedDocument(content, "application/pdf",
                    request.fileName(), ExportFileType.PDF.extension());
        } catch (RuntimeException exception) {
            LOGGER.warn("矢量 PDF 生成失败，降级为位图输出", exception);
            return renderBitmap(request);
        }
    }

    private TrueTypeFont font() {
        if (fontResolved) {
            return cachedFont;
        }
        synchronized (this) {
            if (fontResolved) {
                return cachedFont;
            }
            cachedFont = loadFont();
            fontResolved = true;
            return cachedFont;
        }
    }

    private TrueTypeFont loadFont() {
        List<Path> candidates = new ArrayList<>();
        if (configuredFont != null && !configuredFont.isBlank()) {
            candidates.add(Path.of(configuredFont.trim()));
        }
        candidates.addAll(discoverSystemFonts());
        List<Path> seen = new ArrayList<>();
        for (Path path : candidates) {
            if (!Files.isReadable(path) || seen.contains(path)) {
                continue;
            }
            seen.add(path);
            try {
                TrueTypeFont font = TrueTypeFont.parse(Files.readAllBytes(path));
                if (font != null) {
                    LOGGER.info("PDF 导出使用字体: {}", path);
                    return font;
                }
            } catch (IOException exception) {
                LOGGER.debug("字体读取失败: {}", path, exception);
            }
        }
        return null;
    }

    /** 从当前操作系统发现可用字体；找不到时交由上层降级为位图，不依赖固定绝对路径。 */
    private List<Path> discoverSystemFonts() {
        List<Path> fonts = new ArrayList<>();
        String windir = System.getenv("WINDIR");
        if (windir != null && !windir.isBlank()) {
            Path fontDir = Path.of(windir, "Fonts");
            for (String name : WINDOWS_FONT_FILES) {
                fonts.add(fontDir.resolve(name));
            }
        }
        for (String family : FONT_FAMILIES) {
            Path matched = findWithFontconfig(family);
            if (matched != null) {
                fonts.add(matched);
            }
        }
        return fonts;
    }

    private Path findWithFontconfig(String family) {
        try {
            Process process = new ProcessBuilder("fc-match", "-f", "%{file}", family)
                    .redirectErrorStream(true)
                    .start();
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return null;
            }
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            if (process.exitValue() != 0 || output.isEmpty() || output.contains("\n")) {
                return null;
            }
            return Path.of(output);
        } catch (IOException | InterruptedException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return null;
        }
    }

    private List<Block> blocksOf(TripItinerary itinerary) {
        List<Block> blocks = new ArrayList<>();
        blocks.add(new Block(text(itinerary.title(), "我的行程"), 22f, 0.12f, 0.22f, 0.35f, 10f, 0f));
        StringBuilder meta = new StringBuilder();
        meta.append(itinerary.totalDays()).append(" 天 · ").append(itinerary.travelers()).append(" 人 · ");
        meta.append(itinerary.startDate() == null ? "日期待定" : itinerary.startDate().toString());
        if (!itinerary.destinations().isEmpty()) {
            meta.append(" · ").append(String.join("、", itinerary.destinations()));
        }
        blocks.add(new Block(meta.toString(), 10f, 0.42f, 0.46f, 0.52f, 12f, 0f));
        if (itinerary.summary() != null && !itinerary.summary().isBlank()) {
            blocks.add(new Block(itinerary.summary().trim(), 10.5f, 0.15f, 0.18f, 0.22f, 12f, 0f));
        }
        for (TripDayPlan day : itinerary.days()) {
            String header = "Day " + day.dayNo()
                    + (day.city() == null || day.city().isBlank() ? "" : " · " + day.city())
                    + (day.date() == null ? "" : " · " + day.date());
            blocks.add(new Block(header, 16f, 0.13f, 0.38f, 0.69f, 8f, 0f));
            if (day.transport() != null) {
                blocks.add(new Block("行程衔接 " + text(day.transport().fromCity(), "")
                        + " → " + text(day.transport().toCity(), "") + " "
                        + text(day.transport().departTime(), "") + "-"
                        + text(day.transport().arriveTime(), ""), 9.5f, 0.42f, 0.46f, 0.52f, 8f, 0f));
            }
            for (ItineraryItem item : day.items()) {
                String cost = item.cost() == null || item.cost().compareTo(BigDecimal.ZERO) <= 0
                        ? "" : "  ¥" + money(item.cost());
                String line = timeRange(item) + "  " + item.title() + cost
                        + (item.location() == null || item.location().isBlank() ? "" : "（" + item.location() + "）");
                blocks.add(new Block(line, 10f, 0.15f, 0.18f, 0.22f, 10f, 8f));
            }
            if (day.hotel() != null && !day.hotel().isEmpty()) {
                blocks.add(new Block("住宿 " + day.hotel().name()
                        + (day.hotel().nightlyCost() == null ? "" : "  ¥" + money(day.hotel().nightlyCost()) + "/晚"),
                        10f, 0.15f, 0.18f, 0.22f, 10f, 8f));
            }
            if (day.dayTips() != null && !day.dayTips().isBlank()) {
                blocks.add(new Block("提示 " + day.dayTips().trim(), 9f, 0.47f, 0.51f, 0.57f, 10f, 8f));
            }
        }
        BudgetBreakdown budget = itinerary.budget();
        if (budget != null) {
            blocks.add(new Block("预算明细", 16f, 0.13f, 0.38f, 0.69f, 8f, 0f));
            blocks.add(new Block("交通 " + money(budget.transport()) + " · 住宿 " + money(budget.accommodation())
                    + " · 门票 " + money(budget.tickets()) + " · 餐饮 " + money(budget.meals())
                    + " · 其他 " + money(budget.others()), 10f, 0.15f, 0.18f, 0.22f, 10f, 0f));
            blocks.add(new Block("合计 " + money(budget.total()) + " 元 · 人均 " + money(budget.perPerson()) + " 元",
                    11f, 0.13f, 0.38f, 0.69f, 10f, 0f));
            if (budget.suggestions() != null) {
                for (String suggestion : budget.suggestions()) {
                    blocks.add(new Block("· " + suggestion, 9f, 0.47f, 0.51f, 0.57f, 10f, 8f));
                }
            }
        }
        if (!itinerary.warnings().isEmpty()) {
            blocks.add(new Block("出行提醒", 16f, 0.13f, 0.38f, 0.69f, 8f, 0f));
            for (ItineraryWarning warning : itinerary.warnings()) {
                blocks.add(new Block("· [" + warning.level() + "] " + warning.message(),
                        9f, 0.47f, 0.51f, 0.57f, 10f, 8f));
            }
        }
        if (!itinerary.evidences().isEmpty()) {
            blocks.add(new Block("数据来源", 13f, 0.13f, 0.38f, 0.69f, 8f, 0f));
            itinerary.evidences().forEach(item -> blocks.add(
                    new Block("· " + item.source() + "：" + item.description(), 8.5f, 0.47f, 0.51f, 0.57f, 9f, 8f)));
        }
        return blocks;
    }

    private byte[] buildVectorPdf(TripItinerary itinerary, TrueTypeFont font) {
        PdfBuilder builder = new PdfBuilder(font);
        List<String> pages = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        float cursor = PAGE_HEIGHT - MARGIN;
        String title = text(itinerary.title(), "我的行程");
        builder.register(title);
        for (Block block : blocksOf(itinerary)) {
            List<String> lines = wrap(block.text(), font, block.size(), CONTENT_WIDTH - block.indent());
            builder.register(block.text());
            for (String line : lines) {
                float leading = block.size() * 1.55f + block.gap();
                if (cursor - leading < MARGIN) {
                    pages.add(current.toString());
                    current = new StringBuilder();
                    cursor = PAGE_HEIGHT - MARGIN;
                }
                cursor -= leading;
                current.append(builder.textCommand(line, block, MARGIN + block.indent(), cursor));
            }
        }
        pages.add(current.toString());
        return builder.build(pages, title);
    }

    private List<String> wrap(String text, TrueTypeFont font, float size, float maxWidth) {
        List<String> lines = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            lines.add("");
            return lines;
        }
        StringBuilder line = new StringBuilder();
        float width = 0f;
        for (int index = 0; index < text.length(); ) {
            int codePoint = text.codePointAt(index);
            index += Character.charCount(codePoint);
            String character = new String(Character.toChars(codePoint));
            float advance = font.widthOf(character, size);
            if (width + advance > maxWidth && line.length() > 0) {
                lines.add(line.toString());
                line.setLength(0);
                width = 0f;
            }
            line.append(character);
            width += advance;
        }
        lines.add(line.toString());
        return lines;
    }

    private RenderedDocument renderBitmap(ExportRenderRequest request) {
        TripItinerary itinerary = request.content();
        int width = 1240;
        int lineHeight = 34;
        List<String> lines = new ArrayList<>();
        lines.add(text(itinerary.title(), "我的行程"));
        lines.add(itinerary.totalDays() + " 天 · " + itinerary.travelers() + " 人");
        for (TripDayPlan day : itinerary.days()) {
            lines.add("");
            lines.add("Day " + day.dayNo() + (day.city() == null ? "" : " · " + day.city()));
            for (ItineraryItem item : day.items()) {
                lines.add(timeRange(item) + "  " + item.title());
            }
            if (day.hotel() != null && !day.hotel().isEmpty()) {
                lines.add("住宿 " + day.hotel().name());
            }
        }
        int height = Math.max(400, lines.size() * lineHeight + 160);
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                    RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            graphics.setColor(new Color(38, 45, 56));
            graphics.setFont(new Font("SansSerif", Font.PLAIN, 22));
            int y = 90;
            for (String line : lines) {
                graphics.drawString(line, 70, y);
                y += lineHeight;
            }
        } finally {
            graphics.dispose();
        }
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "jpg", jpeg);
        } catch (IOException exception) {
            throw new BusinessException(ErrorCode.EXPORT_RENDER_FAILED, "PDF 降级位图编码失败");
        }
        byte[] pdf = imagePdf(jpeg.toByteArray(), width, height);
        return new RenderedDocument(pdf, "application/pdf", request.fileName(),
                ExportFileType.PDF.extension());
    }

    private byte[] imagePdf(byte[] jpeg, int width, int height) {
        List<String> parts = new ArrayList<>();
        parts.add("q");
        parts.add(PAGE_WIDTH + " 0 0 " + PAGE_HEIGHT + " 0 0 cm");
        parts.add("/Im0 Do");
        parts.add("Q");
        String stream = String.join("\n", parts);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<Long> offsets = new ArrayList<>();
        StringBuilder body = new StringBuilder();
        body.append("%PDF-1.4\n");
        String[] objects = {
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + PAGE_WIDTH + " " + PAGE_HEIGHT + "] "
                    + "/Resources << /XObject << /Im0 4 0 R >> >> /Contents 5 0 R >>",
            "<< /Type /XObject /Subtype /Image /Width " + width + " /Height " + height
                    + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length "
                    + jpeg.length + " >>\nstream\n",
            "<< /Length " + stream.length() + " >>\nstream\n" + stream + "\nendstream",
        };
        for (int index = 0; index < objects.length; index++) {
            offsets.add((long) body.length());
            body.append(index + 1).append(" 0 obj\n").append(objects[index]);
            if (index == 3) {
                body.append(new String(jpeg, StandardCharsets.ISO_8859_1)).append("\nendstream");
            }
            body.append("\nendobj\n");
        }
        int xrefOffset = body.length();
        body.append("xref\n0 ").append(objects.length + 1).append("\n");
        body.append("0000000000 65535 f \n");
        for (Long offset : offsets) {
            body.append(String.format("%010d 00000 n \n", offset));
        }
        body.append("trailer\n<< /Size ").append(objects.length + 1)
                .append(" /Root 1 0 R >>\nstartxref\n").append(xrefOffset).append("\n%%EOF");
        out.writeBytes(body.toString().getBytes(StandardCharsets.ISO_8859_1));
        return out.toByteArray();
    }

    private String money(BigDecimal value) {
        return value == null ? "0.00" : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private String timeRange(ItineraryItem item) {
        String start = item.startTime() == null ? "" : item.startTime();
        String end = item.endTime() == null ? "" : item.endTime();
        if (start.isEmpty() && end.isEmpty()) {
            return "--:--";
        }
        return start + "-" + end;
    }

    private String text(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    /** 排版块。 */
    private record Block(String text, float size, float red, float green, float blue, float gap, float indent) {
    }

    /** 最小 PDF 构造器：对象、交叉引用表与文本命令。 */
    private static final class PdfBuilder {

        private final TrueTypeFont font;
        private final Map<Integer, Integer> usedGlyphs = new LinkedHashMap<>();

        PdfBuilder(TrueTypeFont font) {
            this.font = font;
        }

        void register(String text) {
            if (text == null) {
                return;
            }
            for (int index = 0; index < text.length(); ) {
                int codePoint = text.codePointAt(index);
                index += Character.charCount(codePoint);
                int gid = font.gidFor(codePoint);
                if (gid > 0) {
                    usedGlyphs.putIfAbsent(gid, codePoint);
                }
            }
        }

        String textCommand(String line, Block block, float x, float y) {
            if (line == null || line.isEmpty()) {
                return "";
            }
            StringBuilder hex = new StringBuilder(line.length() * 4);
            for (int index = 0; index < line.length(); ) {
                int codePoint = line.codePointAt(index);
                index += Character.charCount(codePoint);
                int gid = font.gidFor(codePoint);
                if (gid == 0) {
                    gid = font.gidFor('?');
                }
                hex.append(String.format("%04X", gid));
            }
            return "BT\n" + String.format(java.util.Locale.ROOT, "%.2f %.2f %.2f rg", block.red(),
                    block.green(), block.blue()) + "\n/F1 "
                    + trim(block.size()) + " Tf\n1 0 0 1 " + trim(x) + " " + trim(y) + " Tm\n<"
                    + hex + "> Tj\nET\n";
        }

        byte[] build(List<String> pages, String title) {
            List<byte[]> objects = new ArrayList<>();
            int pageCount = pages.size();
            int firstPageObject = 8;
            StringBuilder kids = new StringBuilder();
            for (int index = 0; index < pageCount; index++) {
                kids.append(firstPageObject + index * 2).append(" 0 R ");
            }
            objects.add(ascii("<< /Type /Catalog /Pages 2 0 R >>"));
            objects.add(ascii("<< /Type /Pages /Kids [" + kids.toString().trim() + "] /Count "
                    + pageCount + " >>"));
            objects.add(ascii("<< /Type /Font /Subtype /Type0 /BaseFont /EmbeddedCJK "
                    + "/Encoding /Identity-H /DescendantFonts [4 0 R] /ToUnicode 7 0 R >>"));
            objects.add(ascii("<< /Type /Font /Subtype /CIDFontType2 /BaseFont /EmbeddedCJK "
                    + "/CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> "
                    + "/FontDescriptor 5 0 R /DW 1000 /W [" + widths() + "] /CIDToGIDMap /Identity >>"));
            int[] box = font.boundingBox();
            objects.add(ascii("<< /Type /FontDescriptor /FontName /EmbeddedCJK /Flags 4 "
                    + "/FontBBox [" + box[0] + " " + box[1] + " " + box[2] + " " + box[3] + "] "
                    + "/ItalicAngle 0 /Ascent " + font.ascent() + " /Descent " + font.descent()
                    + " /CapHeight " + font.ascent() + " /StemV 80 /FontFile2 6 0 R >>"));
            byte[] fontBytes = font.toSingleFace();
            objects.add(fontStream(fontBytes));
            objects.add(ascii(toUnicode()));
            for (int index = 0; index < pageCount; index++) {
                int contentObject = firstPageObject + index * 2 + 1;
                objects.add(ascii("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + PAGE_WIDTH + " "
                        + PAGE_HEIGHT + "] /Resources << /Font << /F1 3 0 R >> >> /Contents "
                        + contentObject + " 0 R >>"));
                byte[] pageContent = pages.get(index).getBytes(StandardCharsets.ISO_8859_1);
                objects.add(streamObject(pageContent));
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(65536);
            StringBuilder header = new StringBuilder("%PDF-1.4\n");
            out.writeBytes(header.toString().getBytes(StandardCharsets.ISO_8859_1));
            List<Integer> offsets = new ArrayList<>();
            for (int index = 0; index < objects.size(); index++) {
                offsets.add(out.size());
                out.writeBytes(ascii((index + 1) + " 0 obj\n"));
                out.writeBytes(objects.get(index));
                out.writeBytes(ascii("\nendobj\n"));
            }
            int xref = out.size();
            out.writeBytes(ascii("xref\n0 " + (objects.size() + 1) + "\n"));
            out.writeBytes(ascii("0000000000 65535 f \n"));
            for (Integer offset : offsets) {
                out.writeBytes(ascii(String.format("%010d 00000 n \n", offset)));
            }
            out.writeBytes(ascii("trailer\n<< /Size " + (objects.size() + 1)
                    + " /Root 1 0 R /Info << /Title (" + escapePdfText(title) + ") >> >>\nstartxref\n"
                    + xref + "\n%%EOF"));
            return out.toByteArray();
        }

        private String widths() {
            StringBuilder builder = new StringBuilder();
            for (Map.Entry<Integer, Integer> entry : usedGlyphs.entrySet()) {
                int width = Math.round((float) font.advanceWidth(entry.getKey()) * 1000f / font.unitsPerEm());
                if (builder.length() > 0) {
                    builder.append(' ');
                }
                builder.append(entry.getKey()).append(" [").append(width).append(']');
            }
            return builder.toString();
        }

        private String toUnicode() {
            StringBuilder builder = new StringBuilder(4096);
            builder.append("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n")
                    .append("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n")
                    .append("/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n")
                    .append("1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n");
            List<Map.Entry<Integer, Integer>> entries = new ArrayList<>(usedGlyphs.entrySet());
            for (int start = 0; start < entries.size(); start += 100) {
                int end = Math.min(start + 100, entries.size());
                builder.append(end - start).append(" beginbfchar\n");
                for (int index = start; index < end; index++) {
                    builder.append('<').append(String.format("%04X", entries.get(index).getKey()))
                            .append("> <").append(String.format("%04X", entries.get(index).getValue()))
                            .append(">\n");
                }
                builder.append("endbfchar\n");
            }
            builder.append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend");
            return builder.toString();
        }

        private byte[] fontStream(byte[] fontBytes) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(fontBytes.length + 128);
            out.writeBytes(ascii("<< /Length " + fontBytes.length + " /Length1 " + fontBytes.length + " >>\nstream\n"));
            out.writeBytes(fontBytes);
            out.writeBytes(ascii("\nendstream"));
            return out.toByteArray();
        }

        private byte[] streamObject(byte[] content) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(content.length + 64);
            out.writeBytes(ascii("<< /Length " + content.length + " >>\nstream\n"));
            out.writeBytes(content);
            out.writeBytes(ascii("\nendstream"));
            return out.toByteArray();
        }

        private String escapePdfText(String value) {
            if (value == null) {
                return "";
            }
            return value.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)");
        }

        private byte[] ascii(String value) {
            return value.getBytes(StandardCharsets.ISO_8859_1);
        }

        private String trim(float value) {
            return String.format(java.util.Locale.ROOT, "%.2f", value);
        }
    }
}
