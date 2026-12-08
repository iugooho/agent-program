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
 * @param category  实体类别：attraction / restaurant / hotel；三类混排时前端据此显示角标
 * @param price     参考价格：景点是门票、酒店是每晚均价、餐厅是人均；未知为 null
 * @param rating    评分（0~5），未知为 null
 * @param imageUrl  缩略图地址，未知为 null（前端回退到生成的渐变封面）
 */
public record SearchHit(
        long id,
        String title,
        String city,
        String summary,
        double score,
        java.util.Map<String, java.util.List<String>> highlights,
        String sourceName,
        boolean degraded,
        String category,
        Double price,
        Double rating,
        String imageUrl) {

    /** 兼容旧调用：不带类别与价格。 */
    public SearchHit(
            long id,
            String title,
            String city,
            String summary,
            double score,
            java.util.Map<String, java.util.List<String>> highlights,
            String sourceName,
            boolean degraded) {
        this(id, title, city, summary, score, highlights, sourceName, degraded, null, null, null, null);
    }

    /** 兼容旧调用：不带图片。 */
    public SearchHit(
            long id,
            String title,
            String city,
            String summary,
            double score,
            java.util.Map<String, java.util.List<String>> highlights,
            String sourceName,
            boolean degraded,
            String category,
            Double price,
            Double rating) {
        this(id, title, city, summary, score, highlights, sourceName, degraded,
                category, price, rating, null);
    }
}
