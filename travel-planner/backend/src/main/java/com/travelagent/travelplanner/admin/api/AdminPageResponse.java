package com.travelagent.travelplanner.admin.api;

import com.travelagent.travelplanner.admin.domain.AdminModels.PageResult;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * 后台分页响应。
 *
 * @param items 当前页数据
 * @param total 总条数
 * @param page 页码，从 1 开始
 * @param size 每页条数
 * @param <T> 元素类型
 */
public record AdminPageResponse<T>(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<T> items,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long total,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int page,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int size) {

    /**
     * 由领域分页结果转换。
     *
     * @param result 领域分页结果
     * @param mapper 元素转换函数
     * @param <S> 源类型
     * @param <T> 目标类型
     * @return 响应
     */
    public static <S, T> AdminPageResponse<T> of(PageResult<S> result, java.util.function.Function<S, T> mapper) {
        return new AdminPageResponse<>(
                result.items().stream().map(mapper).toList(),
                result.total(),
                result.page(),
                result.size());
    }
}
