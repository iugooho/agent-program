package com.travelagent.travelplanner.itinerary.infrastructure.persistence;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 导出文件 Mapper。 */
@Mapper
public interface ExportFileMapper {

    /**
     * 插入导出文件记录。
     *
     * @param row 字段集合，成功后写入主键
     * @return 插入行数
     */
    @Insert("""
            INSERT INTO export_files (
                task_id, itinerary_id, itinerary_version, owner_id, file_type,
                file_name, content_type, status, create_time, update_time
            )
            VALUES (
                #{taskId}, #{itineraryId}, #{itineraryVersion}, #{ownerId}, #{fileType},
                #{fileName}, #{contentType}, #{status}, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
            )
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Map<String, Object> row);

    /**
     * 按主键查询。
     *
     * @param fileId 文件主键
     * @return 文件行
     */
    @Select("""
            SELECT id, task_id AS taskId, itinerary_id AS itineraryId,
                   itinerary_version AS itineraryVersion, owner_id AS ownerId,
                   file_type AS fileType, storage_path AS storagePath, file_name AS fileName,
                   content_type AS contentType, size_bytes AS sizeBytes, checksum,
                   download_token AS downloadToken, status, error_message AS errorMessage,
                   expires_at AS expiresAt, create_time AS createTime
            FROM export_files
            WHERE id = #{fileId}
            LIMIT 1
            """)
    ExportFileRow findById(@Param("fileId") long fileId);

    /**
     * 按任务 UUID 查询。
     *
     * @param taskId 任务 UUID
     * @return 文件行
     */
    @Select("""
            SELECT id, task_id AS taskId, itinerary_id AS itineraryId,
                   itinerary_version AS itineraryVersion, owner_id AS ownerId,
                   file_type AS fileType, storage_path AS storagePath, file_name AS fileName,
                   content_type AS contentType, size_bytes AS sizeBytes, checksum,
                   download_token AS downloadToken, status, error_message AS errorMessage,
                   expires_at AS expiresAt, create_time AS createTime
            FROM export_files
            WHERE task_id = #{taskId}
            ORDER BY id DESC
            LIMIT 1
            """)
    ExportFileRow findByTaskId(@Param("taskId") String taskId);

    /**
     * 按下载令牌查询。
     *
     * @param downloadToken 下载令牌
     * @return 文件行
     */
    @Select("""
            SELECT id, task_id AS taskId, itinerary_id AS itineraryId,
                   itinerary_version AS itineraryVersion, owner_id AS ownerId,
                   file_type AS fileType, storage_path AS storagePath, file_name AS fileName,
                   content_type AS contentType, size_bytes AS sizeBytes, checksum,
                   download_token AS downloadToken, status, error_message AS errorMessage,
                   expires_at AS expiresAt, create_time AS createTime
            FROM export_files
            WHERE download_token = #{downloadToken}
            LIMIT 1
            """)
    ExportFileRow findByDownloadToken(@Param("downloadToken") String downloadToken);

    /**
     * 回写渲染结果。
     *
     * @param row 含 id、status、storagePath、fileName、contentType、sizeBytes、checksum、
     *            downloadToken、errorMessage、expiresAt
     * @return 更新行数
     */
    @Update("""
            UPDATE export_files
            SET status = #{status},
                storage_path = #{storagePath},
                file_name = #{fileName},
                content_type = #{contentType},
                size_bytes = #{sizeBytes},
                checksum = #{checksum},
                download_token = #{downloadToken},
                error_message = #{errorMessage},
                expires_at = #{expiresAt},
                update_time = CURRENT_TIMESTAMP(6)
            WHERE id = #{id}
            """)
    int updateResult(Map<String, Object> row);

    /**
     * 分批删除过期文件记录。
     *
     * @param now 当前时间
     * @param batchSize 单批条数
     * @return 删除行数
     */
    @Delete("""
            DELETE FROM export_files
            WHERE expires_at IS NOT NULL AND expires_at < #{now}
            LIMIT #{batchSize}
            """)
    int deleteExpired(
            @Param("now") LocalDateTime now,
            @Param("batchSize") int batchSize);

    /**
     * 查询已过期文件，供清理任务删除存储对象。
     *
     * @param now 当前时间
     * @param batchSize 单批条数
     * @return 文件行
     */
    @Select("""
            SELECT id, task_id AS taskId, itinerary_id AS itineraryId,
                   itinerary_version AS itineraryVersion, owner_id AS ownerId,
                   file_type AS fileType, storage_path AS storagePath, file_name AS fileName,
                   content_type AS contentType, size_bytes AS sizeBytes, checksum,
                   download_token AS downloadToken, status, error_message AS errorMessage,
                   expires_at AS expiresAt, create_time AS createTime
            FROM export_files
            WHERE expires_at IS NOT NULL AND expires_at < #{now}
            ORDER BY expires_at ASC
            LIMIT #{batchSize}
            """)
    List<ExportFileRow> findExpired(
            @Param("now") LocalDateTime now,
            @Param("batchSize") int batchSize);
}
