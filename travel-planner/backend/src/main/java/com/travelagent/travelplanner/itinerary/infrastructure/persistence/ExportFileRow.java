package com.travelagent.travelplanner.itinerary.infrastructure.persistence;

import java.time.LocalDateTime;

/**
 * 导出文件行。
 *
 * @param id 主键
 * @param taskId 任务 UUID
 * @param itineraryId 行程主键
 * @param itineraryVersion 行程版本
 * @param ownerId 所有者
 * @param fileType 文件类型
 * @param storagePath 存储路径
 * @param fileName 文件名
 * @param contentType 内容类型
 * @param sizeBytes 字节数
 * @param checksum 校验和
 * @param downloadToken 下载令牌
 * @param status 状态
 * @param errorMessage 失败原因
 * @param expiresAt 过期时间
 * @param createTime 创建时间
 */
public record ExportFileRow(
        long id,
        String taskId,
        long itineraryId,
        int itineraryVersion,
        long ownerId,
        String fileType,
        String storagePath,
        String fileName,
        String contentType,
        Long sizeBytes,
        String checksum,
        String downloadToken,
        String status,
        String errorMessage,
        LocalDateTime expiresAt,
        LocalDateTime createTime) {
}
