package com.travelagent.travelplanner.itinerary.application.engine;

import com.travelagent.travelplanner.itinerary.domain.plan.ExportFile;
import com.travelagent.travelplanner.itinerary.domain.plan.ExportStatus;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/** 导出文件持久化端口。 */
public interface ExportFileRepository {

    /**
     * 插入导出记录。
     *
     * @param file 导出记录
     * @return 带主键的记录
     */
    ExportFile insert(ExportFile file);

    /**
     * 按主键查询。
     *
     * @param fileId 主键
     * @return 导出记录
     */
    Optional<ExportFile> findById(long fileId);

    /**
     * 按任务标识查询最近一次导出记录。
     *
     * @param taskId 任务标识
     * @return 导出记录
     */
    Optional<ExportFile> findByTaskId(String taskId);

    /**
     * 更新导出状态与产物信息。
     *
     * @param fileId 主键
     * @param status 状态
     * @param storagePath 存储路径
     * @param fileName 文件名
     * @param contentType 内容类型
     * @param sizeBytes 字节数
     * @param checksum 校验值
     * @param downloadToken 下载令牌
     * @param errorMessage 失败原因
     * @param expiresAt 过期时间
     */
    void updateResult(
            long fileId,
            ExportStatus status,
            String storagePath,
            String fileName,
            String contentType,
            long sizeBytes,
            String checksum,
            String downloadToken,
            String errorMessage,
            LocalDateTime expiresAt);

    /**
     * 按令牌查询可下载文件。
     *
     * @param downloadToken 下载令牌
     * @return 导出记录
     */
    Optional<ExportFile> findByDownloadToken(String downloadToken);

    /**
     * 分批清理过期文件记录。
     *
     * @param now 当前时间
     * @param batchSize 单批行数
     * @return 清理行数
     */
    int deleteExpired(LocalDateTime now, int batchSize);

    /**
     * 查询一批已过期文件，供清理任务先删除存储对象再删记录。
     *
     * @param now 当前时间
     * @param batchSize 单批行数
     * @return 已过期文件
     */
    List<ExportFile> findExpired(LocalDateTime now, int batchSize);
}
