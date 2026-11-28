package com.travelagent.travelplanner.itinerary.infrastructure.export;

import static org.assertj.core.api.Assertions.assertThat;

import com.travelagent.travelplanner.itinerary.application.engine.ExportRenderRequest;
import com.travelagent.travelplanner.itinerary.application.engine.RenderedDocument;
import com.travelagent.travelplanner.itinerary.domain.plan.BudgetBreakdown;
import com.travelagent.travelplanner.itinerary.domain.plan.HotelPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItem;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryItemType;
import com.travelagent.travelplanner.itinerary.domain.plan.ItineraryStatus;
import com.travelagent.travelplanner.itinerary.domain.plan.SavedItinerary;
import com.travelagent.travelplanner.itinerary.domain.plan.ToolEvidenceRef;
import com.travelagent.travelplanner.itinerary.domain.plan.TripDayPlan;
import com.travelagent.travelplanner.itinerary.domain.plan.TripItinerary;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 四类导出渲染测试。 */
class ExportRendererTest {

    private final ExportRenderRequest request = new ExportRenderRequest(saved(), "杭州两日行程-v1.docx");

    @Test
    @DisplayName("Word 导出是合法 OOXML 包并包含正文")
    void rendersWordPackage() throws Exception {
        RenderedDocument document = new WordExportRenderer().render(request);

        assertThat(document.contentType())
                .isEqualTo("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        List<String> entries = new ArrayList<>();
        String body = null;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(document.content()))) {
            ZipEntry entry = zip.getNextEntry();
            while (entry != null) {
                entries.add(entry.getName());
                if ("word/document.xml".equals(entry.getName())) {
                    body = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
                entry = zip.getNextEntry();
            }
        }
        assertThat(entries).contains("[Content_Types].xml", "word/document.xml", "word/styles.xml");
        assertThat(body).isNotNull().contains("西湖").contains("杭州两日行程");
    }

    @Test
    @DisplayName("PDF 导出以 PDF 头开始并以 EOF 结束")
    void rendersPdf() {
        RenderedDocument document = new PdfExportRenderer("").render(request);

        String head = new String(document.content(), 0, 8, StandardCharsets.ISO_8859_1);
        String tail = new String(document.content(), Math.max(0, document.content().length - 8), 8,
                StandardCharsets.ISO_8859_1);
        assertThat(head).startsWith("%PDF-1.");
        assertThat(tail).contains("%%EOF");
        assertThat(document.contentType()).isEqualTo("application/pdf");
        assertThat(document.content().length).isGreaterThan(1000);
    }

    @Test
    @DisplayName("长图导出是 PNG 字节流")
    void rendersPng() {
        RenderedDocument document = new ImageExportRenderer().render(request);

        assertThat(document.contentType()).isEqualTo("image/png");
        assertThat(document.content().length).isGreaterThan(1000);
        assertThat(document.content()[0] & 0xFF).isEqualTo(0x89);
        assertThat(document.content()[1] & 0xFF).isEqualTo(0x50);
        assertThat(document.content()[2] & 0xFF).isEqualTo(0x4E);
        assertThat(document.content()[3] & 0xFF).isEqualTo(0x47);
    }

    @Test
    @DisplayName("微信长文导出是 Markdown 文本")
    void rendersMarkdown() {
        RenderedDocument document = new LongTextExportRenderer().render(request);

        String text = new String(document.content(), StandardCharsets.UTF_8);
        assertThat(document.contentType()).contains("markdown");
        assertThat(text).contains("杭州两日行程").contains("Day 1").contains("西湖").contains("| 类别 | 金额 |");
    }

    private SavedItinerary saved() {
        ItineraryItem transport = new ItineraryItem(0L, 1, 0, ItineraryItemType.TRANSPORT, "北京到杭州高铁",
                "08:00", "12:30", "杭州东站", BigDecimal.valueOf(538), false, null);
        ItineraryItem attraction = new ItineraryItem(0L, 1, 1, ItineraryItemType.ATTRACTION, "西湖",
                "13:30", "16:00", "西湖区", BigDecimal.valueOf(60), false, "需提前预约");
        ItineraryItem dinner = new ItineraryItem(0L, 1, 2, ItineraryItemType.MEAL, "晚餐",
                "18:00", "19:00", "西湖区", BigDecimal.valueOf(100), false, null);
        HotelPlan hotel = new HotelPlan("西湖边精品酒店", "西湖区北山街", BigDecimal.valueOf(520),
                "2026-04-01", "2026-04-03", null);
        TripDayPlan first = new TripDayPlan(1, "2026-04-01", "杭州", hotel, List.of(hotel), null, null,
                List.of(transport, attraction, dinner), "当天以西湖为主，注意错峰");
        TripDayPlan second = TripDayPlan.empty(2, "2026-04-02", "杭州").withHotel(hotel);
        BudgetBreakdown budget = new BudgetBreakdown(BigDecimal.valueOf(638), BigDecimal.valueOf(520),
                BigDecimal.valueOf(60), BigDecimal.valueOf(100), BigDecimal.valueOf(50), BigDecimal.valueOf(1368),
                BigDecimal.valueOf(684), BigDecimal.valueOf(3000), false, List.of());
        TripItinerary itinerary = new TripItinerary("杭州两日行程", "西湖与灵隐寺", "2026-04-01", 2, 2,
                List.of("杭州"), List.of(first, second), budget, List.of(),
                List.of(new ToolEvidenceRef("高德地图", "距离矩阵", "2026-03-30T10:00:00")));
        return new SavedItinerary(1L, 10L, 7L, null, 1, ItineraryStatus.READY, true,
                BigDecimal.valueOf(1368), "杭州两日行程", itinerary, "token", LocalDateTime.now(),
                LocalDateTime.now());
    }
}
