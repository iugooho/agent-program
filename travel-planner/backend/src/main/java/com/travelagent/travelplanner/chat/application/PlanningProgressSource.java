package com.travelagent.travelplanner.chat.application;

import com.travelagent.travelplanner.chat.domain.PlanningProgress;
import java.util.Optional;

/**
 * 规划进度数据源端口。
 *
 * <p>七段进度本质上属于智能体与行程引擎的状态，B 只负责通道。这里用端口隔离：
 * 当前由 {@code TripRequestProgressSource} 依据 trip_requests 的真实字段给快照，
 * 等模块 C/E 的 planning_tasks 就绪，注册一个实现同一接口的 Bean 即可替换，
 * SSE 接口和前端都不用改。</p>
 */
public interface PlanningProgressSource {

    /**
     * 查询一次规划请求的进度快照。
     *
     * @param tripId 请求主键
     * @return 进度快照，请求不存在时为空
     */
    Optional<PlanningProgress> progress(long tripId);
}
