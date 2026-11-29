package com.travelagent.travelplanner.itinerary.domain.plan;

import java.util.List;

/**
 * 一次手动编辑请求，携带客户端版本号用于乐观锁。
 *
 * @param expectedVersion 客户端持有的版本号
 * @param operations 操作列表，按提交顺序执行
 * @param notes 编辑备注
 */
public record ItineraryPatchCommand(int expectedVersion, List<ItineraryPatch> operations, String notes) {

    /**
     * 紧凑构造，保证操作列表非空。
     */
    public ItineraryPatchCommand {
        operations = operations == null ? List.of() : List.copyOf(operations);
    }
}
