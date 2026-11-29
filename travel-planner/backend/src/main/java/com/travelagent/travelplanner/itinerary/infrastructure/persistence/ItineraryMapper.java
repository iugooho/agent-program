package com.travelagent.travelplanner.itinerary.infrastructure.persistence;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 行程主表、按天与按项明细的 Mapper。 */
@Mapper
public interface ItineraryMapper {

    /**
     * 插入行程版本行。
     *
     * @param row 字段集合，成功后写入主键
     * @return 插入行数
     */
    @Insert("""
            INSERT INTO itineraries (
                trip_request_id, owner_id, department_id, version, total_cost, status,
                is_current, title, destinations, start_date, total_days, itinerary_json,
                share_token, create_time, update_time
            )
            VALUES (
                #{tripRequestId}, #{ownerId}, #{departmentId}, #{version}, #{totalCost}, #{status},
                #{isCurrent}, #{title}, #{destinations}, #{startDate}, #{totalDays}, #{itineraryJson},
                #{shareToken}, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6)
            )
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(Map<String, Object> row);

    /**
     * 以乐观锁就地更新行程内容并递增版本号。
     *
     * @param row 含 id、expectedVersion、totalCost、status、itineraryJson
     * @return 更新行数，0 表示版本已变化
     */
    @Update("""
            UPDATE itineraries
            SET version = version + 1,
                total_cost = #{totalCost},
                status = #{status},
                itinerary_json = #{itineraryJson},
                update_time = CURRENT_TIMESTAMP(6)
            WHERE id = #{id} AND version = #{expectedVersion}
            """)
    int updateWithVersion(Map<String, Object> row);

    /**
     * 把某需求下的当前版本标记为非当前。
     *
     * @param row 含 id、expectedVersion
     * @return 更新行数，0 表示已被并发修改
     */
    @Update("""
            UPDATE itineraries
            SET is_current = 0, update_time = CURRENT_TIMESTAMP(6)
            WHERE id = #{id} AND version = #{expectedVersion} AND is_current = 1
            """)
    int closeCurrent(Map<String, Object> row);

    /**
     * 把指定行程行标记为当前版本。
     *
     * @param itineraryId 行程主键
     * @return 更新行数
     */
    @Update("""
            UPDATE itineraries
            SET is_current = 1, update_time = CURRENT_TIMESTAMP(6)
            WHERE id = #{itineraryId}
            """)
    int markCurrent(@Param("itineraryId") long itineraryId);

    /**
     * 更新分享令牌。
     *
     * @param itineraryId 行程主键
     * @param shareToken 分享令牌
     * @return 更新行数
     */
    @Update("""
            UPDATE itineraries
            SET share_token = #{shareToken}, update_time = CURRENT_TIMESTAMP(6)
            WHERE id = #{itineraryId}
            """)
    int updateShareToken(
            @Param("itineraryId") long itineraryId,
            @Param("shareToken") String shareToken);

    /**
     * 按主键查询。
     *
     * @param itineraryId 行程主键
     * @return 行程行
     */
    @Select("""
            SELECT id, trip_request_id AS tripRequestId, owner_id AS ownerId,
                   department_id AS departmentId, version, status,
                   is_current AS isCurrent, total_cost AS totalCost,
                   title, destinations, start_date AS startDate, total_days AS totalDays,
                   itinerary_json AS itineraryJson, share_token AS shareToken,
                   create_time AS createTime, update_time AS updateTime
            FROM itineraries
            WHERE id = #{itineraryId}
            LIMIT 1
            """)
    ItineraryRow findById(@Param("itineraryId") long itineraryId);

    /**
     * 按需求查询当前版本。
     *
     * @param tripRequestId 需求主键
     * @return 行程行
     */
    @Select("""
            SELECT id, trip_request_id AS tripRequestId, owner_id AS ownerId,
                   department_id AS departmentId, version, status,
                   is_current AS isCurrent, total_cost AS totalCost,
                   title, destinations, start_date AS startDate, total_days AS totalDays,
                   itinerary_json AS itineraryJson, share_token AS shareToken,
                   create_time AS createTime, update_time AS updateTime
            FROM itineraries
            WHERE trip_request_id = #{tripRequestId} AND is_current = 1
            LIMIT 1
            """)
    ItineraryRow findCurrentByRequest(@Param("tripRequestId") long tripRequestId);

    /**
     * 按分享令牌查询。
     *
     * @param shareToken 分享令牌
     * @return 行程行
     */
    @Select("""
            SELECT id, trip_request_id AS tripRequestId, owner_id AS ownerId,
                   department_id AS departmentId, version, status,
                   is_current AS isCurrent, total_cost AS totalCost,
                   title, destinations, start_date AS startDate, total_days AS totalDays,
                   itinerary_json AS itineraryJson, share_token AS shareToken,
                   create_time AS createTime, update_time AS updateTime
            FROM itineraries
            WHERE share_token = #{shareToken}
            LIMIT 1
            """)
    ItineraryRow findByShareToken(@Param("shareToken") String shareToken);

    /**
     * 查询同一需求下的全部版本。
     *
     * @param tripRequestId 需求主键
     * @return 版本行，按版本号倒序
     */
    @Select("""
            SELECT version, status, is_current AS isCurrent, total_cost AS totalCost,
                   title, NULL AS editor, create_time AS createTime
            FROM itineraries
            WHERE trip_request_id = #{tripRequestId}
            ORDER BY version DESC
            """)
    List<ItineraryVersionRow> findByRequest(@Param("tripRequestId") long tripRequestId);

    /**
     * 查询某行程行的历史版本（同需求同所有者）。
     *
     * @param itineraryId 行程主键
     * @return 版本行，按版本号倒序
     */
    @Select("""
            SELECT version, status, is_current AS isCurrent, total_cost AS totalCost,
                   title, NULL AS editor, create_time AS createTime
            FROM itineraries
            WHERE trip_request_id = (SELECT trip_request_id FROM itineraries WHERE id = #{itineraryId})
            ORDER BY version DESC
            """)
    List<ItineraryVersionRow> findVersions(@Param("itineraryId") long itineraryId);

    /**
     * keyset 分页查询可见行程。
     *
     * @param userId 当前用户主键
     * @param allData 是否全部数据
     * @param selfAllowed 是否允许本人数据
     * @param departmentIds 可见部门主键
     * @param keyword 关键词
     * @param cursor 游标
     * @param limit 页大小
     * @return 行程摘要行
     */
    @Select("""
            <script>
            SELECT id, title, destinations, start_date AS startDate, total_days AS totalDays,
                   total_cost AS totalCost, status, version, share_token AS shareToken,
                   update_time AS updateTime
            FROM itineraries
            <where>
                <if test="!allData">
                    <choose>
                        <when test="departmentIds != null and departmentIds.size() > 0">
                            (
                            <if test="selfAllowed">owner_id = #{userId} OR </if>
                            department_id IN
                            <foreach collection="departmentIds" item="departmentId"
                                     open="(" separator="," close=")">
                                #{departmentId}
                            </foreach>
                            )
                        </when>
                        <otherwise>
                            <choose>
                                <when test="selfAllowed">owner_id = #{userId}</when>
                                <otherwise>1 = 0</otherwise>
                            </choose>
                        </otherwise>
                    </choose>
                </if>
                <if test="keyword != null and keyword != ''">
                    AND (title LIKE CONCAT('%', #{keyword}, '%')
                         OR destinations LIKE CONCAT('%', #{keyword}, '%'))
                </if>
                <if test="cursor != null">
                    AND id &lt; #{cursor}
                </if>
            </where>
            ORDER BY id DESC
            LIMIT #{limit}
            </script>
            """)
    List<ItinerarySummaryRow> search(
            @Param("userId") long userId,
            @Param("allData") boolean allData,
            @Param("selfAllowed") boolean selfAllowed,
            @Param("departmentIds") Set<Long> departmentIds,
            @Param("keyword") String keyword,
            @Param("cursor") Long cursor,
            @Param("limit") int limit);

    /**
     * 删除行程主行。
     *
     * @param itineraryId 行程主键
     * @return 删除行数
     */
    @Delete("DELETE FROM itineraries WHERE id = #{itineraryId}")
    int delete(@Param("itineraryId") long itineraryId);

    /**
     * 查询同一需求下的全部行程版本主键，用于整体删除一条行程。
     *
     * @param tripRequestId 需求主键
     * @return 行程主键列表
     */
    @Select("SELECT id FROM itineraries WHERE trip_request_id = #{tripRequestId} ORDER BY id")
    List<Long> findIdsByRequest(@Param("tripRequestId") long tripRequestId);

    /**
     * 删除某版本的按天明细。
     *
     * @param itineraryId 行程主键
     * @param version 版本号
     * @return 删除行数
     */
    @Delete("""
            DELETE FROM itinerary_days
            WHERE itinerary_id = #{itineraryId} AND version = #{version}
            """)
    int deleteDays(
            @Param("itineraryId") long itineraryId,
            @Param("version") int version);

    /**
     * 删除某版本的全部明细项。
     *
     * @param itineraryId 行程主键
     * @param version 版本号
     * @return 删除行数
     */
    @Delete("""
            DELETE FROM itinerary_items
            WHERE itinerary_id = #{itineraryId} AND version = #{version}
            """)
    int deleteItems(
            @Param("itineraryId") long itineraryId,
            @Param("version") int version);

    /**
     * 插入按天明细。
     *
     * @param row 字段集合，成功后写入主键
     * @return 插入行数
     */
    @Insert("""
            INSERT INTO itinerary_days (
                itinerary_id, version, day_no, trip_date, city,
                hotel_name, hotel_address, hotel_nightly_cost, day_tips, intensity, create_time
            )
            VALUES (
                #{itineraryId}, #{version}, #{dayNo}, #{tripDate}, #{city},
                #{hotelName}, #{hotelAddress}, #{hotelNightlyCost}, #{dayTips}, #{intensity},
                CURRENT_TIMESTAMP(6)
            )
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertDay(Map<String, Object> row);

    /**
     * 插入行程明细项。
     *
     * @param row 字段集合
     * @return 插入行数
     */
    @Insert("""
            INSERT INTO itinerary_items (
                itinerary_id, itinerary_day_id, version, day_no, seq_no, item_type, title,
                start_time, end_time, location, cost, is_fixed, notes
            )
            VALUES (
                #{itineraryId}, #{itineraryDayId}, #{version}, #{dayNo}, #{seqNo}, #{itemType}, #{title},
                #{startTime}, #{endTime}, #{location}, #{cost}, #{fixed}, #{notes}
            )
            """)
    int insertItem(Map<String, Object> row);

    /**
     * 查询某版本的全部明细项，用于回读校验。
     *
     * @param itineraryId 行程主键
     * @param version 版本号
     * @return 明细行
     */
    @Select("""
            SELECT id, itinerary_id AS itineraryId, itinerary_day_id AS itineraryDayId,
                   version, day_no AS dayNo, seq_no AS seqNo, item_type AS itemType, title,
                   start_time AS startTime, end_time AS endTime, location, cost,
                   is_fixed AS fixed, notes
            FROM itinerary_items
            WHERE itinerary_id = #{itineraryId} AND version = #{version}
            ORDER BY day_no ASC, seq_no ASC
            """)
    List<ItineraryItemRow> findItems(
            @Param("itineraryId") long itineraryId,
            @Param("version") int version);

    /**
     * 查询某版本的全部按天明细。
     *
     * @param itineraryId 行程主键
     * @param version 版本号
     * @return 按天明细行
     */
    @Select("""
            SELECT id, itinerary_id AS itineraryId, version, day_no AS dayNo,
                   trip_date AS tripDate, city, hotel_name AS hotelName,
                   hotel_address AS hotelAddress, hotel_nightly_cost AS hotelNightlyCost,
                   day_tips AS dayTips, intensity
            FROM itinerary_days
            WHERE itinerary_id = #{itineraryId} AND version = #{version}
            ORDER BY day_no ASC
            """)
    List<ItineraryDayRow> findDays(
            @Param("itineraryId") long itineraryId,
            @Param("version") int version);

    /**
     * 查询某需求下的最大版本号。
     *
     * @param tripRequestId 需求主键
     * @return 最大版本号，无行时为 null
     */
    @Select("""
            SELECT MAX(version) FROM itineraries WHERE trip_request_id = #{tripRequestId}
            """)
    Integer findMaxVersion(@Param("tripRequestId") long tripRequestId);

    /**
     * 查询某需求下指定版本行的主键。
     *
     * @param tripRequestId 需求主键
     * @param version 版本号
     * @return 行程主键，不存在时为 null
     */
    @Select("""
            SELECT id FROM itineraries
            WHERE trip_request_id = #{tripRequestId} AND version = #{version}
            LIMIT 1
            """)
    Long findIdByRequestAndVersion(
            @Param("tripRequestId") long tripRequestId,
            @Param("version") int version);

    /**
     * 删除某行程的全部按项明细（所有版本）。
     *
     * @param itineraryId 行程主键
     * @return 删除行数
     */
    @Delete("DELETE FROM itinerary_items WHERE itinerary_id = #{itineraryId}")
    int deleteAllItems(@Param("itineraryId") long itineraryId);

    /**
     * 删除某行程的全部按天明细（所有版本）。
     *
     * @param itineraryId 行程主键
     * @return 删除行数
     */
    @Delete("DELETE FROM itinerary_days WHERE itinerary_id = #{itineraryId}")
    int deleteAllDays(@Param("itineraryId") long itineraryId);
}
