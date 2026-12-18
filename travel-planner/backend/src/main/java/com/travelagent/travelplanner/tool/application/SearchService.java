package com.travelagent.travelplanner.tool.application;

import java.util.List;

/**
 * 全文检索能力。
 *
 * <p>当前唯一实现走 MySQL 8 的 FULLTEXT + ngram；上层工具只依赖本接口。</p>
 */
public interface SearchService {

    /**
     * 按关键词检索景点主键。
     *
     * @param keyword 关键词，空白时返回空列表
     * @param city 城市过滤，为 null 表示不限
     * @param limit 条数上限
     * @return 命中景点主键，按相关度倒序
     */
    List<Long> searchAttractionIds(String keyword, String city, int limit);

    /**
     * 按关键词检索住宿主键。
     *
     * @param keyword 关键词，空白时返回空列表
     * @param city 城市过滤，为 null 表示不限
     * @param limit 条数上限
     * @return 命中住宿主键，按相关度倒序
     */
    List<Long> searchHotelIds(String keyword, String city, int limit);

    /**
     * 判断当前后端是否已接入外部搜索能力。
     *
     * @return 数据库检索可用返回 true
     */
    boolean available();
}
