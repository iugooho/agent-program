package com.travelagent.travelplanner.itinerary.infrastructure.export;

import com.travelagent.travelplanner.itinerary.application.engine.ExportFileRepository;
import com.travelagent.travelplanner.itinerary.application.engine.ExportFileStorage;
import com.travelagent.travelplanner.itinerary.application.engine.ExportRenderRequest;
import com.travelagent.travelplanner.itinerary.application.engine.ExportRenderer;
import com.travelagent.travelplanner.itinerary.application.engine.ItineraryRepository;
import com.travelagent.travelplanner.itinerary.application.engine.PlanningTaskRepository;
import com.travelagent.travelplanner.itinerary.application.engine.RenderedDocument;
import com.travelagent.travelplanner.itinerary.application.engine.StoredFile;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportFile;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportStatus;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTask;
import com.travelagent.travelplanner.itinerary.domain.plan.PlanningTaskStatus;
import com.travelagent.travelplanner.itinerary.domain.plan.SavedItinerary;
import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 导出任务执行器：渲染 → 落存储 → 回写任务与文件状态。
 *
 * <p>该类不感知线程模型，由 {@code ExportTaskDispatcher} 的实现决定同步还是异步调用。</p>
 */
@Component
public class ExportTaskExecutor {

    private static final Logger LOGGER = LoggerFactory.getLogger(ExportTaskExecutor.class);

    private final PlanningTaskRepository planningTaskRepository;
    private final ExportFileRepository exportFileRepository;
    private final ItineraryRepository itineraryRepository;
    private final ExportFileStorage storage;
    private final Map<com.travelagent.travelplanner.itinerary.domain.plan.ExportFileType, ExportRenderer> renderers;
    private final long retentionHours;

    /**
     * 创建执行器。
     *
     * @param planningTaskRepository 任务仓储
     * @param exportFileRepository 导出文件仓储
     * @param itineraryRepository 行程仓储
     * @param storage 文件存储
     * @param renderers 全部渲染器
     * @param retentionHours 文件保留小时数
     */
    public ExportTaskExecutor(
            PlanningTaskRepository planningTaskRepository,
            ExportFileRepository exportFileRepository,
            ItineraryRepository itineraryRepository,
            ExportFileStorage storage,
            List<ExportRenderer> renderers,
            @Value("${app.export.retention-hours:168}") long retentionHours) {
        this.planningTaskRepository = planningTaskRepository;
        this.exportFileRepository = exportFileRepository;
        this.itineraryRepository = itineraryRepository;
        this.storage = storage;
        this.retentionHours = retentionHours;
        Map<com.travelagent.travelplanner.itinerary.domain.plan.ExportFileType, ExportRenderer> registry =
                new EnumMap<>(com.travelagent.travelplanner.itinerary.domain.plan.ExportFileType.class);
        for (ExportRenderer renderer : renderers) {
            registry.put(renderer.type(), renderer);
        }
        this.renderers = Map.copyOf(registry);
    }

    /**
     * 执行一个导出任务。
     *
     * @param taskId 任务标识
     */
    public void execute(String taskId) {
        PlanningTask task = planningTaskRepository.findByTaskId(taskId).orElse(null);
        if (task == null) {
            LOGGER.warn("导出任务不存在: {}", taskId);
            return;
        }
        ExportFile file = exportFileRepository.findByTaskId(taskId).orElse(null);
        if (file == null) {
            planningTaskRepository.updateProgress(
                    taskId, "FAILED", 100, PlanningTaskStatus.FAILED, "导出记录缺失", null, "导出记录缺失");
            return;
        }
        try {
            planningTaskRepository.updateProgress(
                    taskId, "LOAD", 30, PlanningTaskStatus.RUNNING, "读取行程", null, null);
            SavedItinerary itinerary = itineraryRepository.findById(task.itineraryId())
                    .orElseThrow(() -> new IllegalStateException("行程不存在"));
            ExportRenderer renderer = renderers.get(file.type());
            if (renderer == null) {
                throw new IllegalStateException("不支持的导出类型: " + file.type());
            }
            planningTaskRepository.updateProgress(
                    taskId, "RENDER", 55, PlanningTaskStatus.RUNNING, "渲染文件", null, null);
            RenderedDocument document = renderer.render(new ExportRenderRequest(itinerary, file.fileName()));
            planningTaskRepository.updateProgress(
                    taskId, "STORE", 80, PlanningTaskStatus.RUNNING, "写入存储", null, null);
            String relativePath = "export/" + file.ownerId() + "/" + taskId + "/" + document.fileName();
            StoredFile stored = storage.store(relativePath, document.content());
            LocalDateTime expiresAt = LocalDateTime.now().plusHours(retentionHours);
            exportFileRepository.updateResult(
                    file.id(), ExportStatus.SUCCEEDED, stored.path(), document.fileName(),
                    document.contentType(), stored.sizeBytes(), stored.checksum(),
                    UUID.randomUUID().toString().replace("-", ""), null, expiresAt);
            planningTaskRepository.updateProgress(
                    taskId, "DONE", 100, PlanningTaskStatus.SUCCEEDED, "导出完成",
                    itinerary.id(), null);
        } catch (RuntimeException exception) {
            LOGGER.warn("导出任务失败: {}", taskId, exception);
            String reason = exception.getMessage() == null ? "导出失败" : exception.getMessage();
            exportFileRepository.updateResult(
                    file.id(), ExportStatus.FAILED, file.storagePath(), file.fileName(),
                    file.contentType(), 0L, null, null, reason, null);
            planningTaskRepository.updateProgress(
                    taskId, "FAILED", 100, PlanningTaskStatus.FAILED, reason, null, reason);
        }
    }
}
