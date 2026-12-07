package com.travelagent.travelplanner.tool.application;

/**
 * 单条命中。
 *
 * @param id        文档主键（即业务表主键）
 * @param title     标题（景点名 / 酒店名）
 * @param city      城市
 * @param summary   摘要（地址 / 位置描述）
 * @param score     相关性得分
 * @param highlights 高亮片段，key 为字段名，value 为已带 &lt;em&gt; 标记的片段数组
 * @param sourceName 数据来源名称
 * @param degraded  是否走了降级路径（ES 不可用时由 MySQL 回填）
 */
public record SearchHit(
        long id,
        String title,
        String city,
        String summary,
        double score,
        java.util.Map<String, java.util.List<String>> highlights,
        String sourceName,
        boolean degraded) {
}
