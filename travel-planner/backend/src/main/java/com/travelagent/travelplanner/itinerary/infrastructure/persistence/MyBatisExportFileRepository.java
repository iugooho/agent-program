package com.travelagent.travelplanner.itinerary.infrastructure.persistence;

import com.travelagent.travelplanner.itinerary.application.engine.ExportFileRepository;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportFile;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportFileType;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportStatus;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/**
 * 基于 MyBatis 的导出文件仓储。
 *
 * <p>删除过期文件时按批处理，避免大事务长时间持锁；调用方应先删除存储对象再删记录。</p>
 */
@Repository
public class MyBatisExportFileRepository implements ExportFileRepository {

    private final ExportFileMapper mapper;

    /**
     * 创建导出文件仓储。
     *
     * @param mapper 导出文件 Mapper
     */
    public MyBatisExportFileRepository(ExportFileMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public ExportFile insert(ExportFile file) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("taskId", file.taskId());
        row.put("itineraryId", file.itineraryId());
        row.put("itineraryVersion", file.itineraryVersion());
        row.put("ownerId", file.ownerId());
        row.put("fileType", file.type().name());
        row.put("fileName", file.fileName());
        row.put("contentType", file.contentType());
        row.put("status", file.status().name());
        mapper.insert(row);
        Object generatedId = row.get("id");
        if (!(generatedId instanceof Number id)) {
            throw new IllegalStateException("导出记录保存后未返回主键");
        }
        return findById(id.longValue())
                .orElseThrow(() -> new IllegalStateException("导出记录保存后未能查询到"));
    }

    @Override
    public Optional<ExportFile> findById(long fileId) {
        return Optional.ofNullable(mapper.findById(fileId)).map(this::toDomain);
    }

    @Override
    public Optional<ExportFile> findByTaskId(String taskId) {
        return Optional.ofNullable(mapper.findByTaskId(taskId)).map(this::toDomain);
    }

    @Override
    public Optional<ExportFile> findByDownloadToken(String downloadToken) {
        return Optional.ofNullable(mapper.findByDownloadToken(downloadToken)).map(this::toDomain);
    }

    @Override
    public void updateResult(
            long fileId,
            ExportStatus status,
            String storagePath,
            String fileName,
            String contentType,
            long sizeBytes,
            String checksum,
            String downloadToken,
            String errorMessage,
            LocalDateTime expiresAt) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", fileId);
        row.put("status", status.name());
        row.put("storagePath", storagePath);
        row.put("fileName", fileName);
        row.put("contentType", contentType);
        row.put("sizeBytes", sizeBytes);
        row.put("checksum", checksum);
        row.put("downloadToken", downloadToken);
        row.put("errorMessage", errorMessage);
        row.put("expiresAt", expiresAt);
        mapper.updateResult(row);
    }

    @Override
    public int deleteExpired(LocalDateTime now, int batchSize) {
        return mapper.deleteExpired(now, batchSize);
    }

    @Override
    public List<ExportFile> findExpired(LocalDateTime now, int batchSize) {
        return mapper.findExpired(now, batchSize).stream()
                .map(this::toDomain)
                .toList();
    }

    private ExportFile toDomain(ExportFileRow row) {
        return new ExportFile(
                row.id(),
                row.taskId(),
                row.itineraryId(),
                row.itineraryVersion(),
                row.ownerId(),
                parseType(row.fileType()),
                row.storagePath(),
                row.fileName(),
                row.contentType(),
                row.sizeBytes() == null ? 0L : row.sizeBytes(),
                row.checksum(),
                row.downloadToken(),
                parseStatus(row.status()),
                row.errorMessage(),
                row.expiresAt(),
                row.createTime());
    }

    private ExportFileType parseType(String text) {
        if (text == null || text.isBlank()) {
            return ExportFileType.WORD;
        }
        try {
            return ExportFileType.valueOf(text);
        } catch (IllegalArgumentException exception) {
            return ExportFileType.WORD;
        }
    }

    private ExportStatus parseStatus(String text) {
        if (text == null || text.isBlank()) {
            return ExportStatus.PENDING;
        }
        try {
            return ExportStatus.valueOf(text);
        } catch (IllegalArgumentException exception) {
            return ExportStatus.PENDING;
        }
    }
}
