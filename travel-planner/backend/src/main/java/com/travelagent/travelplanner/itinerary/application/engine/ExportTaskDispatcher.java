package com.travelagent.travelplanner.itinerary.application.engine;

/** 异步任务派发端口。本地实现使用线程池，生产可切换为 RabbitMQ 生产者。 */
public interface ExportTaskDispatcher {

    /**
     * 异步执行任务。
     *
     * @param taskId 任务标识
     */
    void dispatch(String taskId);
}
