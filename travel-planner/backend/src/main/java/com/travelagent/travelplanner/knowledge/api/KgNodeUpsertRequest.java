package com.travelagent.travelplanner.knowledge.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 新建 / 修改节点。字段都可空，只有名字必填。
 *
 * @param nodeKey 业务键；新建时留空则自动生成 {@code ent:名称}
 * @param name 显示名
 * @param type 类型
 * @param province 省级行政区
 * @param city 城市
 * @param district 片区
 * @param lat 纬度
 * @param lng 经度
 * @param description 描述
 * @param aliases 别名，写进 jsonb 列
 */
public record KgNodeUpsertRequest(
        String nodeKey,
        @NotBlank @Size(max = 120) String name,
        @Size(max = 40) String type,
        @Size(max = 40) String province,
        @Size(max = 60) String city,
        @Size(max = 60) String district,
        Double lat,
        Double lng,
        @Size(max = 500) String description,
        java.util.List<String> aliases) {
}
