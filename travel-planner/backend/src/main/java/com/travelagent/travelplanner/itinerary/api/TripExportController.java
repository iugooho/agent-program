package com.travelagent.travelplanner.itinerary.api;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.itinerary.application.ExportCompletedEvent;
import com.travelagent.travelplanner.itinerary.application.TripDocumentRenderer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 行程导出接口：把刚生成（或前台正在展示）的行程渲染成文件下载。
 *
 * <p>支持两种格式：Markdown（方便二次编辑）和 HTML（自带排版，浏览器打印即可另存 PDF）。
 * 导出成功后发布 {@link ExportCompletedEvent}，由统计模块订阅记一条 EXPORT_COMPLETED，
 * 大屏的「导出次数」和「导出格式分布」就是从这条事件来的。</p>
 */
@RestController
@RequestMapping("/api/v1/trips")
@Tag(name = "行程导出", description = "把行程导出为 Markdown 或可打印的 HTML 文件")
public class TripExportController {

    private static final DateTimeFormatter FILE_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final String FORMAT_MARKDOWN = "markdown";
    private static final String FORMAT_HTML = "html";
    private static final String CHARSET = ";charset=UTF-8";

    private final TripDocumentRenderer renderer;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * 创建导出接口。
     *
     * @param renderer 行程文档渲染器
     * @param eventPublisher 事件发布器
     */
    public TripExportController(TripDocumentRenderer renderer, ApplicationEventPublisher eventPublisher) {
        this.renderer = renderer;
        this.eventPublisher = eventPublisher;
    }

    /**
     * 导出一份行程。
     *
     * @param format 导出格式：markdown / html
     * @param plan 行程内容，直接取规划接口的返回体
     * @return 文件字节流
     */
    @PostMapping("/export")
    @PreAuthorize("hasAuthority('trip.create')")
    @Operation(summary = "导出行程", description = "返回 Markdown 或 HTML 文件，HTML 自带 A4 打印样式")
    public ResponseEntity<byte[]> export(@RequestParam(defaultValue = FORMAT_MARKDOWN) String format,
                                         @RequestBody TripPlanResponse plan) {
        if (plan == null || plan.itinerary() == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "行程内容为空，无法导出");
        }
        String normalized = format.trim().toLowerCase();
        if (!FORMAT_MARKDOWN.equals(normalized) && !FORMAT_HTML.equals(normalized)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "只支持 markdown 或 html 两种导出格式");
        }
        String title = plan.itinerary().title() == null || plan.itinerary().title().isBlank()
                ? "旅行计划" : plan.itinerary().title().trim();
        boolean markdown = FORMAT_MARKDOWN.equals(normalized);
        String content = markdown ? renderer.renderMarkdown(plan) : renderer.renderHtml(plan);
        String fileName = "行程-" + safeName(title) + "-" + LocalDate.now().format(FILE_DATE)
                + (markdown ? ".md" : ".html");
        eventPublisher.publishEvent(new ExportCompletedEvent(markdown ? "Markdown" : "HTML", fileName));
        HttpHeaders headers = new HttpHeaders();
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(fileName, StandardCharsets.UTF_8).build());
        MediaType mediaType = MediaType.parseMediaType(
                (markdown ? "text/markdown" : "text/html") + CHARSET);
        headers.setContentType(mediaType);
        return new ResponseEntity<>(content.getBytes(StandardCharsets.UTF_8), headers, 200);
    }

    /** 文件名里去掉路径分隔符与空白，避免下载时文件名异常。 */
    private static String safeName(String title) {
        String cleaned = title.replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        return cleaned.length() > 32 ? cleaned.substring(0, 32) : cleaned;
    }
}
