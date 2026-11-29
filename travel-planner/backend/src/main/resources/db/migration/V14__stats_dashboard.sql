-- 统计大屏迁移：汇总表 + 维度快照表 + 埋点事件表。
--
-- 设计取舍：
-- 1. MySQL 没有物化视图，大屏不能实时扫全表，所以按天预聚合成 stats_daily；
-- 2. 榜单（热门目的地、导出格式、Agent 环节耗时）按天存进 stats_dim，读的时候只做排序；
-- 3. 业务表（会话、行程、导出）还没落地，统计需要一条稳定的输入，因此单建 stats_event：
--    各模块把事件投到消息队列，消费端落库，聚合任务只读这张表，模块之间不互相依赖。

CREATE TABLE stats_daily (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    stat_date         DATE         NOT NULL,
    uv                INT          NOT NULL DEFAULT 0,
    new_user_cnt      INT          NOT NULL DEFAULT 0,
    conversation_cnt  INT          NOT NULL DEFAULT 0,
    trip_cnt          INT          NOT NULL DEFAULT 0,
    export_cnt        INT          NOT NULL DEFAULT 0,
    generate_cnt      INT          NOT NULL DEFAULT 0,
    avg_generate_ms   INT          NOT NULL DEFAULT 0,
    tool_success_rate DECIMAL(5,2) NOT NULL DEFAULT 0.00,
    degraded_cnt      INT          NOT NULL DEFAULT 0,
    conversion_rate   DECIMAL(5,2) NOT NULL DEFAULT 0.00,
    create_time       TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    update_time       TIMESTAMP(6) NOT NULL
        DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_stats_daily_date UNIQUE (stat_date)
);

CREATE TABLE stats_dim (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    stat_date   DATE         NOT NULL,
    dim_type    VARCHAR(32)  NOT NULL,
    dim_key     VARCHAR(64)  NOT NULL,
    cnt         INT          NOT NULL DEFAULT 0,
    avg_ms      INT          NOT NULL DEFAULT 0,
    create_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_stats_dim_key UNIQUE (stat_date, dim_type, dim_key)
);

CREATE TABLE stats_event (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    event_type  VARCHAR(32)  NOT NULL,
    user_id     BIGINT       NULL,
    duration_ms INT          NULL,
    success     BOOLEAN      NOT NULL DEFAULT TRUE,
    degraded    BOOLEAN      NOT NULL DEFAULT FALSE,
    dim_key     VARCHAR(64)  NULL,
    create_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id)
);

CREATE INDEX idx_stats_event_type_time ON stats_event (event_type, create_time);
CREATE INDEX idx_stats_dim_date_type ON stats_dim (stat_date, dim_type);
