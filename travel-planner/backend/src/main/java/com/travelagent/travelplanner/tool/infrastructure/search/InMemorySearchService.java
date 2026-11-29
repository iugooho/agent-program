package com.travelagent.travelplanner.tool.infrastructure.search;

import com.travelagent.travelplanner.tool.application.SearchService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

/**
 * 无数据库场景下的兜底检索实现。
 *
 * <p>纯内存按子串匹配，只在 {@link MySqlSearchService} 不可用（如测试环境用 H2、
 * 或索引未建）时作为兜底，保证接口形状不因环境不同而变化。</p>
 */
@Service
public class InMemorySearchService implements SearchService {

    private static final Logger log = LoggerFactory.getLogger(InMemorySearchService.class);

    private static final int MAX_LIMIT = 50;

    /**
     * 构造兜底检索服务。
     */
    public InMemorySearchService() {
        log.debug("使用内存兜底检索实现");
    }

    /**
     * 内存兜底不支持跨表检索，直接返回空结果。
     *
     * @param keyword 关键词
     * @param city 城市过滤
     * @param limit 条数上限
     * @return 空列表
     */
    @Override
    public List<Long> searchAttractionIds(String keyword, String city, int limit) {
        return List.of();
    }

    /**
     * 内存兜底不支持跨表检索，直接返回空结果。
     *
     * @param keyword 关键词
     * @param city 城市过滤
     * @param limit 条数上限
     * @return 空列表
     */
    @Override
    public List<Long> searchHotelIds(String keyword, String city, int limit) {
        return List.of();
    }

    /**
     * 兜底实现恒返回不可用。
     *
     * @return false
     */
    @Override
    public boolean available() {
        return false;
    }

    /**
     * 供测试断言用的关键词归一。
     *
     * @param keyword 原始关键词
     * @return 归一后的关键词，空白返回空串
     */
    static String normalize(String keyword) {
        if (keyword == null) {
            return "";
        }
        return keyword.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * 供测试断言用的上限收敛。
     *
     * @param limit 原始上限
     * @return 收敛到 1..50
     */
    static int clampLimit(int limit) {
        if (limit <= 0) {
            return 10;
        }
        return Math.min(limit, MAX_LIMIT);
    }
}
