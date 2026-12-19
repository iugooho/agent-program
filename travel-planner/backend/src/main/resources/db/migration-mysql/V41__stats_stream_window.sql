-- Flink 实时窗口结果表。业务埋点仍由 RabbitMQ 异步写 stats_event；
-- Kafka -> Flink 独立产出按事件类型的滚动窗口指标，本表是流处理作业的 MySQL sink。
CREATE TABLE stats_stream_window (
    window_start   BIGINT       NOT NULL COMMENT '窗口起点 epoch 毫秒',
    window_end     BIGINT       NOT NULL COMMENT '窗口终点 epoch 毫秒',
    event_type     VARCHAR(64)  NOT NULL COMMENT '埋点事件类型',
    total_count    BIGINT       NOT NULL COMMENT '事件总数',
    success_count  BIGINT       NOT NULL COMMENT '成功事件数',
    degraded_count BIGINT       NOT NULL COMMENT '降级事件数',
    distinct_users BIGINT       NOT NULL COMMENT '去重用户数',
    avg_duration_ms DOUBLE      NULL COMMENT '平均耗时毫秒',
    updated_at     TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (window_start, event_type),
    KEY idx_stream_window_end (window_end)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
