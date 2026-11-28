package com.travelagent.travelplanner.itinerary.domain.plan;

import java.time.LocalDateTime;

/**
 * 导出文件记录。
 *
 * @param id 主键
 * @param taskId 生成该文件的异步任务标识
 * @param itineraryId 行程主键
 * @param itineraryVersion 行程版本号
 * @param ownerId 所有者主键
 * @param type 文件类型
 * @param storagePath 存储路径
 * @param fileName 下载文件名
 * @param contentType 内容类型
 * @param sizeBytes 文件字节数
 * @param checksum SHA-256 校验值
 * @param downloadToken 临时下载令牌
 * @param status 导出状态
 * @param errorMessage 失败原因
 * @param expiresAt 下载地址过期时间
 * @param createTime 创建时间
 */
public record ExportFile(
        long id,
        String taskId,
        long itineraryId,
        int itineraryVersion,
        long ownerId,
        ExportFileType type,
        String storagePath,
        String fileName,
        String contentType,
        long sizeBytes,
        String checksum,
        String downloadToken,
        ExportStatus status,
        String errorMessage,
        LocalDateTime expiresAt,
        LocalDateTime createTime) {

    /**
     * 判断文件是否可下载。
     *
     * @param now 当前时间
     * @return true 表示已完成且未过期
     */
    public boolean downloadable(LocalDateTime now) {
        return status == ExportStatus.SUCCEEDED
                && storagePath != null
                && (expiresAt == null || expiresAt.isAfter(now));
    }
}
