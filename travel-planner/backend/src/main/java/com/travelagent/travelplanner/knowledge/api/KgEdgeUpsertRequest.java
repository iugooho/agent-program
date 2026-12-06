package com.travelagent.travelplanner.knowledge.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 新建 / 修改边。
 *
 * @param sourceKey 起点节点键
 * @param targetKey 终点节点键
 * @param relation 关系类型
 * @param weight 权重
 * @param km 距离
 * @param description 说明
 */
public record KgEdgeUpsertRequest(
        @NotBlank String sourceKey,
        @NotBlank String targetKey,
        @Size(max = 40) String relation,
        Double weight,
        Double km,
        @Size(max = 500) String description) {
}
