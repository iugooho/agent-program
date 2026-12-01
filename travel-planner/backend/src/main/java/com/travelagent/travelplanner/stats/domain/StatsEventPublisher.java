package com.travelagent.travelplanner.stats.domain;

/** 埋点出口：优先走消息队列，队列不可用时直接落库，业务侧只认这个接口。 */
public interface StatsEventPublisher {

    /**
     * 投递一条埋点事件。
     *
     * @param event 事件
     */
    void publish(StatsModels.Event event);

    /**
     * 读取投递侧的运行状态，供大屏展示。
     *
     * @return 投递统计
     */
    StatsMqMetrics metrics();
}
