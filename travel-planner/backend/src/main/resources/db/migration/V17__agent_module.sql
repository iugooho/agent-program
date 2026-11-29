-- 智能体模块的持久化：轨迹表 + Prompt 配置表。
-- 归属：成员 C 提供 DDL，由 A 在 V2 里合并发布。若 A 的 V2 已用掉这个编号，请把本文件改名后并入，
-- 不要手工改库，也不要修改已执行过的脚本。
-- 写法与 V1 一致：只用 MySQL 8 与 H2(MODE=MySQL) 都支持的语法（AUTO_INCREMENT / CURRENT_TIMESTAMP / TEXT）。

CREATE TABLE IF NOT EXISTS agent_traces (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    run_id           VARCHAR(64)  NOT NULL,
    trip_id          VARCHAR(64)  NOT NULL,
    planning_task_id BIGINT       NULL,
    trip_request_id  BIGINT       NULL,
    agent_name       VARCHAR(64)  NOT NULL,
    round            INT          NOT NULL DEFAULT 1,
    status           VARCHAR(16)  NOT NULL,
    duration_ms      INT          NOT NULL DEFAULT 0,
    input_digest     CHAR(16)     NULL,
    output_digest    CHAR(16)     NULL,
    error_msg        VARCHAR(512) NULL,
    create_time      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uk_trace_run_agent UNIQUE (run_id, agent_name, round)
);

CREATE INDEX idx_trace_run ON agent_traces (run_id);
CREATE INDEX idx_trace_trip ON agent_traces (trip_id);

CREATE TABLE IF NOT EXISTS admin_prompt_config (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    config_key      VARCHAR(64)  NOT NULL,
    style_tag       VARCHAR(32)  NOT NULL DEFAULT 'default',
    prompt_template TEXT         NOT NULL,
    version         INT          NOT NULL DEFAULT 1,
    is_active       TINYINT      NOT NULL DEFAULT 1,
    audit_log       VARCHAR(512) NULL,
    update_by       VARCHAR(64)  NULL,
    create_time     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uk_prompt_key_version UNIQUE (config_key, style_tag, version)
);
