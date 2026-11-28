package com.travelagent.travelplanner.itinerary.infrastructure.persistence;

import java.util.Map;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 规划任务 Mapper。 */
@Mapper
public interface PlanningTaskMapper {

    /**
     * 插入规划任务。
     *
     * @param row 字段集合，成功后写入主键
     * @return 插入行数
     */
    @Insert("""
            INSERT INTO planning_tasks (
                task_id, itinerary_id, owner_id, task_type, status, step, progress,
                message, payload_json, create_time, update_time
            )
            VALUES (
                #{taskId}, #{itineraryId}, #{ownerId}, #{taskType}, #{status}, #{step}, #{progress},
                #{message}, #{payloadJson}, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
            )
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Map<String, Object> row);

    /**
     * 按任务 UUID 查询。
     *
     * @param taskId 任务 UUID
     * @return 任务行
     */
    @Select("""
            SELECT id, task_id AS taskId, itinerary_id AS itineraryId, owner_id AS ownerId,
                   task_type AS taskType, status, step, progress, message,
                   result_itinerary_id AS resultItineraryId, failure_reason AS failureReason,
                   create_time AS createTime, update_time AS updateTime
            FROM planning_tasks
            WHERE task_id = #{taskId}
            LIMIT 1
            """)
    PlanningTaskRow findByTaskId(@Param("taskId") String taskId);

    /**
     * 更新任务进度。
     *
     * @param row 含 taskId、status、step、progress、message、resultItineraryId、failureReason
     * @return 更新行数
     */
    @Update("""
            UPDATE planning_tasks
            SET status = #{status},
                step = #{step},
                progress = #{progress},
                message = #{message},
                result_itinerary_id = #{resultItineraryId},
                failure_reason = #{failureReason},
                update_time = CURRENT_TIMESTAMP(6)
            WHERE task_id = #{taskId}
            """)
    int updateProgress(Map<String, Object> row);
}
