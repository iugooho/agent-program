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
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.springframework.stereotype.Component;

/**
 * Word 导出：直接生成最小可用的 OOXML（docx）包。
 *
 * <p>不依赖 POI 或 docx4j：docx 本质是一个 zip，包含内容类型声明、关系文件与正文 XML。这里只写
 * 排版必需的部件，保证 Word / WPS / LibreOffice 均可打开且中文不乱码。</p>
 */
@Component
public class WordExportRenderer implements ExportRenderer {

    private static final String CONTENT_TYPES = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/word/document.xml"
                        ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
              <Override PartName="/word/styles.xml"
                        ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
            </Types>
            """;

    private static final String ROOT_RELS = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1"
                Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument"
                Target="word/document.xml"/>
            </Relationships>
            """;

    private static final String DOC_RELS = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1"
                Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles"
                Target="styles.xml"/>
            </Relationships>
            """;

    private static final String STYLES = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:docDefaults>
                <w:rPrDefault>
                  <w:rPr>
                    <w:rFonts w:ascii="Microsoft YaHei" w:eastAsia="Microsoft YaHei"
                              w:hAnsi="Microsoft YaHei"/>
                    <w:sz w:val="21"/>
                  </w:rPr>
                </w:rPrDefault>
              </w:docDefaults>
            </w:styles>
            """;

    /**
     * 导出类型。
     *
     * @return Word 类型
     */
    @Override
    public ExportFileType type() {
        return ExportFileType.WORD;
    }

    /**
     * 渲染 docx。
     *
     * @param request 渲染请求
     * @return 渲染结果
     */
    @Override
    public RenderedDocument render(ExportRenderRequest request) {
        TripItinerary itinerary = request.content();
        String document = documentXml(itinerary);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(16384);
        try (ZipOutputStream zip = new ZipOutputStream(buffer, StandardCharsets.UTF_8)) {
            put(zip, "[Content_Types].xml", CONTENT_TYPES);
            put(zip, "_rels/.rels", ROOT_RELS);
            put(zip, "word/_rels/document.xml.rels", DOC_RELS);
            put(zip, "word/styles.xml", STYLES);
            put(zip, "word/document.xml", document);
        } catch (IOException exception) {
            throw new BusinessException(ErrorCode.EXPORT_RENDER_FAILED, "Word 文件打包失败");
        }
        return new RenderedDocument(buffer.toByteArray(),
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                request.fileName(), ExportFileType.WORD.extension());
    }

    private void put(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private String documentXml(TripItinerary itinerary) {
        StringBuilder body = new StringBuilder(8192);
        body.append(paragraph(text(itinerary.title(), "我的行程"), 36, true, "1F3864"));
        StringBuilder meta = new StringBuilder();
        meta.append(itinerary.totalDays()).append(" 天 · ").append(itinerary.travelers()).append(" 人 · ");
        meta.append(itinerary.startDate() == null ? "日期待定" : itinerary.startDate().toString());
        if (!itinerary.destinations().isEmpty()) {
            meta.append(" · ").append(String.join("、", itinerary.destinations()));
        }
        body.append(paragraph(meta.toString(), 20, false, "5A6472"));
        if (itinerary.summary() != null && !itinerary.summary().isBlank()) {
            body.append(paragraph(itinerary.summary().trim(), 21, false, "262D38"));
        }
        for (TripDayPlan day : itinerary.days()) {
            String header = "Day " + day.dayNo()
                    + (day.city() == null || day.city().isBlank() ? "" : " · " + day.city())
                    + (day.date() == null ? "" : " · " + day.date());
            body.append(paragraph(header, 28, true, "2060B0"));
            if (day.transport() != null) {
                body.append(paragraph("行程衔接 " + text(day.transport().fromCity(), "")
                        + " → " + text(day.transport().toCity(), "") + " "
                        + text(day.transport().departTime(), "") + "-" + text(day.transport().arriveTime(), ""),
                        20, false, "5A6472"));
            }
            if (!day.items().isEmpty()) {
                body.append(tableHeader());
                for (ItineraryItem item : day.items()) {
                    body.append(tableRow(new String[] {
                        timeRange(item),
                        item.title(),
                        item.location() == null ? "" : item.location(),
                        item.cost() == null || item.cost().compareTo(BigDecimal.ZERO) <= 0
                                ? "-" : money(item.cost()) + " 元",
                    }));
                }
                body.append(tableFooter());
            }
            if (day.hotel() != null && !day.hotel().isEmpty()) {
                body.append(paragraph("住宿：" + day.hotel().name()
                        + (day.hotel().nightlyCost() == null ? "" : "（" + money(day.hotel().nightlyCost()) + " 元/晚）"),
                        21, false, "262D38"));
            }
            if (day.dayTips() != null && !day.dayTips().isBlank()) {
                body.append(paragraph("提示：" + day.dayTips().trim(), 19, false, "788291"));
            }
        }
        BudgetBreakdown budget = itinerary.budget();
        if (budget != null) {
            body.append(paragraph("预算明细", 28, true, "2060B0"));
            body.append(tableHeader());
            body.append(tableRow(new String[] {"交通", money(budget.transport()) + " 元", "", ""}));
            body.append(tableRow(new String[] {"住宿", money(budget.accommodation()) + " 元", "", ""}));
            body.append(tableRow(new String[] {"门票", money(budget.tickets()) + " 元", "", ""}));
            body.append(tableRow(new String[] {"餐饮", money(budget.meals()) + " 元", "", ""}));
            body.append(tableRow(new String[] {"其他", money(budget.others()) + " 元", "", ""}));
            body.append(tableRow(new String[] {"合计", money(budget.total()) + " 元", "人均",
                money(budget.perPerson()) + " 元"}));
            body.append(tableFooter());
            if (budget.suggestions() != null) {
                for (String suggestion : budget.suggestions()) {
                    body.append(paragraph("· " + suggestion, 19, false, "788291"));
                }
            }
        }
        if (!itinerary.warnings().isEmpty()) {
            body.append(paragraph("出行提醒", 28, true, "2060B0"));
            for (ItineraryWarning warning : itinerary.warnings()) {
                body.append(paragraph("· [" + warning.level() + "] " + warning.message(), 19, false, "788291"));
            }
        }
        if (!itinerary.evidences().isEmpty()) {
            body.append(paragraph("数据来源", 24, true, "2060B0"));
            itinerary.evidences().forEach(item -> body.append(
                    paragraph("· " + item.source() + "：" + item.description(), 18, false, "788291")));
        }
        body.append(paragraph("导出时间 " + LocalDateTime.now().withNano(0), 18, false, "9AA3AF"));
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                + "<w:body>" + body + "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>"
                + "<w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\"/></w:sectPr>"
                + "</w:body></w:document>";
    }

    private String paragraph(String content, int halfPointSize, boolean bold, String color) {
        return "<w:p><w:pPr><w:spacing w:after=\"120\"/></w:pPr><w:r><w:rPr>"
                + "<w:sz w:val=\"" + halfPointSize + "\"/><w:szCs w:val=\"" + halfPointSize + "\"/>"
                + (bold ? "<w:b/>" : "")
                + "<w:color w:val=\"" + color + "\"/>"
                + "</w:rPr><w:t xml:space=\"preserve\">" + escape(content) + "</w:t></w:r></w:p>";
    }

    private String tableHeader() {
        return "<w:tbl><w:tblPr><w:tblW w:w=\"0\" w:type=\"auto\"/><w:tblBorders>"
                + "<w:top w:val=\"single\" w:sz=\"4\" w:color=\"D8DEE7\"/>"
                + "<w:left w:val=\"single\" w:sz=\"4\" w:color=\"D8DEE7\"/>"
                + "<w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"D8DEE7\"/>"
                + "<w:right w:val=\"single\" w:sz=\"4\" w:color=\"D8DEE7\"/>"
                + "<w:insideH w:val=\"single\" w:sz=\"4\" w:color=\"D8DEE7\"/>"
                + "<w:insideV w:val=\"single\" w:sz=\"4\" w:color=\"D8DEE7\"/>"
                + "</w:tblBorders></w:tblPr>";
    }

    private String tableFooter() {
        return "</w:tbl>" + paragraph("", 12, false, "000000");
    }

    private String tableRow(String[] cells) {
        StringBuilder builder = new StringBuilder();
        builder.append("<w:tr>");
        for (String cell : cells) {
            builder.append("<w:tc><w:tcPr><w:tcW w:w=\"0\" w:type=\"auto\"/></w:tcPr><w:p><w:r><w:rPr>")
                    .append("<w:sz w:val=\"19\"/><w:szCs w:val=\"19\"/></w:rPr>")
                    .append("<w:t xml:space=\"preserve\">").append(escape(cell))
                    .append("</w:t></w:r></w:p></w:tc>");
        }
        builder.append("</w:tr>");
        return builder.toString();
    }

    private String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("\r", "")
                .replace("\n", " ");
    }

    private String money(BigDecimal value) {
        return value == null ? "0.00" : value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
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
}
