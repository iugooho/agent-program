package com.travelagent.travelplanner.tool.application;

/**
 * 检索结果集。
 *
 * @param total        命中总数
 * @param page         当前页
 * @param size         每页条数
 * @param hits         命中列表
 * @param corrected    是否发生了错别字纠正（false 表示用原始关键词检索）
 * @param correctedFrom 用户原始输入；未纠正时为空串
 * @param correctedTo  实际用于检索的词；未纠正时为空串
 * @param semantic     是否走了语义（向量）检索
 */
public record SearchResult(
        long total,
        int page,
        int size,
        java.util.List<SearchHit> hits,
        boolean corrected,
        String correctedFrom,
        String correctedTo,
        boolean semantic) {

    public SearchResult {
        hits = hits == null ? java.util.List.of() : java.util.List.copyOf(hits);
        correctedFrom = correctedFrom == null ? "" : correctedFrom;
        correctedTo = correctedTo == null ? "" : correctedTo;
    }

    /** 兼容旧调用：无纠错、非语义。 */
    public SearchResult(long total, int page, int size, java.util.List<SearchHit> hits) {
        this(total, page, size, hits, false, "", "", false);
    }

    public static SearchResult empty(int page, int size) {
        return new SearchResult(0L, page, size, java.util.List.of(), false, "", "", false);
    }

    /** 标记本次结果经过了错别字纠正。 */
    public SearchResult withCorrection(String from, String to) {
        return new SearchResult(total, page, size, hits, true, from, to, semantic);
    }

    /** 标记本次结果来自语义检索。 */
    public SearchResult withSemantic(boolean flag) {
        return new SearchResult(total, page, size, hits, corrected, correctedFrom, correctedTo, flag);
    }
}
