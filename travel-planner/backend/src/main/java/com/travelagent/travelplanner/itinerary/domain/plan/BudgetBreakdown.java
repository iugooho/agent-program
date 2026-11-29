package com.travelagent.travelplanner.itinerary.domain.plan;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * 预算拆分结果。金额均为一行出行人的合计值。
 *
 * @param transport 交通费用
 * @param accommodation 住宿费用
 * @param tickets 门票费用
 * @param meals 餐饮费用
 * @param others 其他费用
 * @param total 合计
 * @param perPerson 人均
 * @param budgetLimit 用户预算上限，未填写时为 null
 * @param overBudget 是否超出预算
 * @param suggestions 超预算时的可替换组合建议
 */
public record BudgetBreakdown(
        BigDecimal transport,
        BigDecimal accommodation,
        BigDecimal tickets,
        BigDecimal meals,
        BigDecimal others,
        BigDecimal total,
        BigDecimal perPerson,
        BigDecimal budgetLimit,
        boolean overBudget,
        List<String> suggestions) {

    /**
     * 紧凑构造，保证金额与建议集合可用。
     */
    public BudgetBreakdown {
        transport = scale(transport);
        accommodation = scale(accommodation);
        tickets = scale(tickets);
        meals = scale(meals);
        others = scale(others);
        total = scale(total);
        perPerson = scale(perPerson);
        budgetLimit = budgetLimit == null ? null : scale(budgetLimit);
        suggestions = suggestions == null ? List.of() : List.copyOf(suggestions);
    }

    /**
     * 生成空预算。
     *
     * @param travelers 出行人数
     * @return 全为 0 的预算
     */
    public static BudgetBreakdown empty(int travelers) {
        BigDecimal zero = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        return new BudgetBreakdown(zero, zero, zero, zero, zero, zero, zero, null, false, List.of());
    }

    /**
     * 计算五类合计。
     *
     * @return 合计金额
     */
    public BigDecimal sumCategories() {
        return transport.add(accommodation).add(tickets).add(meals).add(others)
                .setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal scale(BigDecimal value) {
        return value == null
                ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
                : value.setScale(2, RoundingMode.HALF_UP);
    }
}
