package com.travelagent.travelplanner.tool.application;

/**
 * 拼写纠正结果。
 *
 * @param original  用户原始输入
 * @param corrected 是否发生了纠正
 * @param suggestion 建议写法；{@code corrected} 为 false 时等于 original
 * @param reason    判定依据：{@code no_hit}（原词无命中）、{@code fuzzy}（模糊命中）
 */
public record CorrectionResult(String original, boolean corrected, String suggestion, String reason) {

    /** 无需纠正。 */
    public static CorrectionResult unchanged(String term) {
        return new CorrectionResult(term, false, term, "exact");
    }

    /** 已纠正。 */
    public static CorrectionResult fix(String term, String suggestion, String reason) {
        return new CorrectionResult(term, true, suggestion, reason);
    }
}
