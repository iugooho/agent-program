package com.travelagent.travelplanner.itinerary.api.trip;

import com.travelagent.travelplanner.api.ApiResponse;
import com.travelagent.travelplanner.auth.infrastructure.security.AuthenticatedUserProvider;
import com.travelagent.travelplanner.itinerary.application.engine.ItineraryApplicationService;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportFile;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTask;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 导出任务与导出文件接口：查询进度、查询文件、按临时令牌下载。
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "行程导出")
public class ExportController {

    private final ItineraryApplicationService itineraryService;
    private final AuthenticatedUserProvider currentUserProvider;

    /**
     * 创建导出控制器。
     *
     * @param itineraryService 行程应用服务
     * @param currentUserProvider 当前用户提供者
     */
    public ExportController(
            ItineraryApplicationService itineraryService,
            AuthenticatedUserProvider currentUserProvider) {
        this.itineraryService = itineraryService;
        this.currentUserProvider = currentUserProvider;
    }

    /**
     * 查询导出任务进度与下载信息。
     *
     * @param taskId 任务标识
     * @return 任务详情
     */
    @GetMapping("/export-tasks/{taskId}")
    @PreAuthorize("hasAuthority('trip.read')")
    @Operation(summary = "查询导出任务进度")
    public ApiResponse<ExportTaskResponse> task(@PathVariable String taskId) {
        long userId = currentUserProvider.require().id();
        PlanningTask task = itineraryService.task(userId, taskId);
        ExportFile file = itineraryService.fileOfTask(task);
        return ApiResponse.ok(ItineraryApiMapper.toTask(task, file, LocalDateTime.now()));
    }

    /**
     * 查询导出文件元信息与临时下载地址。
     *
     * @param fileId 文件主键
     * @return 文件详情
     */
    @GetMapping("/export-files/{fileId}")
    @PreAuthorize("hasAuthority('trip.read')")
    @Operation(summary = "查询导出文件")
    public ApiResponse<ExportFileResponse> file(@PathVariable long fileId) {
        long userId = currentUserProvider.require().id();
        ExportFile file = itineraryService.file(userId, fileId);
        return ApiResponse.ok(ItineraryApiMapper.toFile(file, LocalDateTime.now()));
    }

    /**
     * 按临时令牌下载导出文件。
     *
     * @param fileId 文件主键
     * @param token 临时下载令牌
     * @return 文件字节流
     */
    @GetMapping("/export-files/{fileId}/content")
    @PreAuthorize("permitAll()")
    @Operation(summary = "下载导出文件")
    public ResponseEntity<byte[]> download(
            @PathVariable long fileId,
            @RequestParam(name = "token", required = false) String token) {
        ItineraryApplicationService.ExportDownload download = itineraryService.download(fileId, token);
        ExportFile file = download.file();
        MediaType mediaType = MediaType.APPLICATION_OCTET_STREAM;
        try {
            mediaType = MediaType.parseMediaType(file.contentType());
        } catch (RuntimeException ignored) {
            mediaType = MediaType.APPLICATION_OCTET_STREAM;
        }
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(file.fileName() == null ? "itinerary" : file.fileName(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .contentType(mediaType)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(download.content());
    }
}
