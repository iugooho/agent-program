package com.travelagent.travelplanner.tool.infrastructure.persistence;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.util.List;

/**
 * 景点与住宿的空间数据访问。
 *
 * <p>距离计算一律用 MySQL 的 {@code ST_Distance_Sphere}，与 {@code GeoCalculator} 的球面公式
 * 口径一致，避免"库里筛一遍、内存再算一遍"出现两套结果。全文检索用 ngram 索引，
 * 按 {@code MATCH ... AGAINST} 走，不引 Elasticsearch。</p>
 */
@Mapper
public interface SpatialQueryMapper {

    /**
     * 按城市与关键词检索景点。
     *
     * @param city 城市名，为空表示不限
     * @param keyword 名称或地址关键词，为空表示不限
     * @param limit 条数上限
     * @return 景点行
     */
    @Select("""
            <script>
            SELECT id, name, city, address, category, CAST(tags AS CHAR) AS tags,
                   open_info, play_duration, ticket, latitude, longitude,
                   reservation_required, reservation_note, closed_notice,
                   source_id, source_name
            FROM attractions
            <where>
                <if test="city != null and city != ''">
                    city = #{city}
                </if>
                <if test="keyword != null and keyword != ''">
                    AND MATCH(name, address) AGAINST (#{keyword} IN BOOLEAN MODE)
                </if>
            </where>
            ORDER BY id
            LIMIT #{limit}
            </script>
            """)
    List<AttractionRow> searchAttractions(
            @Param("city") String city,
            @Param("keyword") String keyword,
            @Param("limit") int limit);

    /**
     * 按主键取景点。
     *
     * @param id 主键
     * @return 景点行，不存在返回空
     */
    @Select("""
            SELECT id, name, city, address, category, CAST(tags AS CHAR) AS tags,
                   open_info, play_duration, ticket, latitude, longitude,
                   reservation_required, reservation_note, closed_notice,
                   source_id, source_name
            FROM attractions
            WHERE id = #{id}
            """)
    AttractionRow findAttraction(@Param("id") long id);

    /**
     * 按中心点与半径检索景点。
     *
     * @param latitude 中心纬度
     * @param longitude 中心经度
     * @param radiusMeters 半径，米
     * @param limit 条数上限
     * @return 景点行，按距离升序
     */
    @Select("""
            SELECT id, name, city, address, category, CAST(tags AS CHAR) AS tags,
                   open_info, play_duration, ticket, latitude, longitude,
                   reservation_required, reservation_note, closed_notice,
                   source_id, source_name
            FROM attractions
            WHERE ST_Distance_Sphere(
                      location, ST_SRID(POINT(#{longitude}, #{latitude}), 4326)) <= #{radiusMeters}
            ORDER BY ST_Distance_Sphere(
                      location, ST_SRID(POINT(#{longitude}, #{latitude}), 4326))
            LIMIT #{limit}
            """)
    List<AttractionRow> findAttractionsNearby(
            @Param("latitude") BigDecimal latitude,
            @Param("longitude") BigDecimal longitude,
            @Param("radiusMeters") int radiusMeters,
            @Param("limit") int limit);

    /**
     * 按城市与预算检索住宿。
     *
     * @param city 城市名，为空表示不限
     * @param maxPrice 每晚预算上限，为空表示不限
     * @param limit 条数上限
     * @return 住宿行，按价格升序
     */
    @Select("""
            <script>
            SELECT id, name, city, location, price_per_night, score, CAST(tags AS CHAR) AS tags,
                   latitude, longitude, recommend_reason, booking_url, source_id, source_name
            FROM hotels
            <where>
                <if test="city != null and city != ''">
                    city = #{city}
                </if>
                <if test="maxPrice != null">
                    AND price_per_night &lt;= #{maxPrice}
                </if>
            </where>
            ORDER BY price_per_night
            LIMIT #{limit}
            </script>
            """)
    List<HotelRow> searchHotels(
            @Param("city") String city,
            @Param("maxPrice") BigDecimal maxPrice,
            @Param("limit") int limit);

    /**
     * 按中心点与半径检索住宿。
     *
     * @param latitude 中心纬度
     * @param longitude 中心经度
     * @param radiusMeters 半径，米
     * @param limit 条数上限
     * @return 住宿行，按距离升序
     */
    @Select("""
            SELECT id, name, city, location, price_per_night, score, CAST(tags AS CHAR) AS tags,
                   latitude, longitude, recommend_reason, booking_url, source_id, source_name
            FROM hotels
            WHERE ST_Distance_Sphere(
                      point, ST_SRID(POINT(#{longitude}, #{latitude}), 4326)) <= #{radiusMeters}
            ORDER BY ST_Distance_Sphere(
                      point, ST_SRID(POINT(#{longitude}, #{latitude}), 4326))
            LIMIT #{limit}
            """)
    List<HotelRow> findHotelsNearby(
            @Param("latitude") BigDecimal latitude,
            @Param("longitude") BigDecimal longitude,
            @Param("radiusMeters") int radiusMeters,
            @Param("limit") int limit);

    /**
     * 计算两点球面距离。
     *
     * @param lat1 起点纬度
     * @param lon1 起点经度
     * @param lat2 终点纬度
     * @param lon2 终点经度
     * @return 距离，米
     */
    @Select("""
            SELECT ST_Distance_Sphere(
                       ST_SRID(POINT(#{lon1}, #{lat1}), 4326),
                       ST_SRID(POINT(#{lon2}, #{lat2}), 4326))
            """)
    Double distanceMeters(
            @Param("lat1") BigDecimal lat1,
            @Param("lon1") BigDecimal lon1,
            @Param("lat2") BigDecimal lat2,
            @Param("lon2") BigDecimal lon2);
}
