package com.travelagent.travelplanner.tool.infrastructure.search;

import com.travelagent.travelplanner.tool.application.SearchService;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 基于 MySQL 8 FULLTEXT + ngram 的检索实现。
 *
 * <p>为什么用 ngram：中文没有空格分词，默认分词器会把整句当一个词，
 * 建表时已用 {@code WITH PARSER ngram} 建索引，所以这里可以直接
 * {@code MATCH ... AGAINST}。检索失败（索引缺失、方言差异）一律降级为空结果并记警告，
 * 不把存储层的异常抛给工具调用方。</p>
 */
@Service
@Primary
public class MySqlSearchService implements SearchService {

    private static final Logger log = LoggerFactory.getLogger(MySqlSearchService.class);

    private static final int MAX_LIMIT = 50;

    private final SearchMapper searchMapper;

    /**
     * 构造检索服务。
     *
     * @param searchMapper 检索语句 Mapper
     */
    public MySqlSearchService(SearchMapper searchMapper) {
        this.searchMapper = searchMapper;
    }

    /**
     * 按关键词检索景点主键。
     *
     * @param keyword 关键词
     * @param city 城市过滤
     * @param limit 条数上限
     * @return 命中主键
     */
    @Override
    public List<Long> searchAttractionIds(String keyword, String city, int limit) {
        String normalized = normalize(keyword);
        if (normalized == null) {
            return List.of();
        }
        try {
            return searchMapper.searchAttractionIds(normalized, blankToNull(city), clampLimit(limit));
        } catch (RuntimeException ex) {
            log.warn("景点全文检索失败，降级为空结果: keyword={}, cause={}", normalized, ex.getMessage());
            return List.of();
        }
    }

    /**
     * 按关键词检索住宿主键。
     *
     * @param keyword 关键词
     * @param city 城市过滤
     * @param limit 条数上限
     * @return 命中主键
     */
    @Override
    public List<Long> searchHotelIds(String keyword, String city, int limit) {
        String normalized = normalize(keyword);
        if (normalized == null) {
            return List.of();
        }
        try {
            return searchMapper.searchHotelIds(normalized, blankToNull(city), clampLimit(limit));
        } catch (RuntimeException ex) {
            log.warn("住宿全文检索失败，降级为空结果: keyword={}, cause={}", normalized, ex.getMessage());
            return List.of();
        }
    }

    /**
     * 检索实现依赖数据库，恒返回可用。
     *
     * @return true
     */
    @Override
    public boolean available() {
        return true;
    }

    private static String normalize(String keyword) {
        if (keyword == null) {
            return null;
        }
        String trimmed = keyword.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed;
    }

    private static String blankToNull(String city) {
        if (city == null || city.isBlank()) {
            return null;
        }
        return city.trim();
    }

    private static int clampLimit(int limit) {
        if (limit <= 0) {
            return 10;
        }
        return Math.min(limit, MAX_LIMIT);
    }

    /**
     * 检索语句定义。
     */
    @Mapper
    public interface SearchMapper {

        /**
         * 按名称与地址检索景点。
         *
         * @param keyword 关键词
         * @param city 城市过滤
         * @param limit 条数上限
         * @return 景点主键
         */
        @Select("""
                <script>
                SELECT id FROM attractions
                WHERE MATCH(name, address) AGAINST (#{keyword} IN BOOLEAN MODE)
                <if test="city != null">
                    AND city = #{city}
                </if>
                ORDER BY MATCH(name, address) AGAINST (#{keyword} IN BOOLEAN MODE) DESC
                LIMIT #{limit}
                </script>
                """)
        List<Long> searchAttractionIds(
                @Param("keyword") String keyword,
                @Param("city") String city,
                @Param("limit") int limit);

        /**
         * 按名称与位置检索住宿。
         *
         * @param keyword 关键词
         * @param city 城市过滤
         * @param limit 条数上限
         * @return 住宿主键
         */
        @Select("""
                <script>
                SELECT id FROM hotels
                WHERE MATCH(name, location) AGAINST (#{keyword} IN BOOLEAN MODE)
                <if test="city != null">
                    AND city = #{city}
                </if>
                ORDER BY MATCH(name, location) AGAINST (#{keyword} IN BOOLEAN MODE) DESC
                LIMIT #{limit}
                </script>
                """)
        List<Long> searchHotelIds(
                @Param("keyword") String keyword,
                @Param("city") String city,
                @Param("limit") int limit);
    }
}
