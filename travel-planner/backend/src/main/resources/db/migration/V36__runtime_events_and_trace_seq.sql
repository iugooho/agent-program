-- 运行事件采集打通（P0-1 / P0-2 / P0-3 / P1-8）：
-- 1. agent_traces 修复唯一键：旧键 (run_id, agent_name, round) 会把同一轮里连续两次
--    工具调用（例如连续两次 get_city_weather）的第二次整行吞掉。改为按事件唯一标识去重，
--    并补 seq/attempt/request_id/reason_code/error_code，保证每次工具尝试都独立留痕。
-- 2. stats_event 补结构化降级原因列：reason_code/reason_text/error_code/source/
--    fallback_action/run_id/trip_id/request_id/attempt，原因不再只存在于日志文本里。
-- 3. 新建 runtime_events 统一运行事件表：Python agent_core 的工具/Agent 事件与 Java
--    tool_calls 都写一份规范化事件，后台“运行日志”一个接口查全量，traceId/requestId/
--    runId/tripId/toolCallId 互相关联。
-- 4. 新增运行日志权限点 runtime.log.read / runtime.log.detail / runtime.replay，
--    只授予 ADMIN、SUPER_ADMIN。
--
-- 双库兼容：H2(MODE=MySQL) 与 MySQL 8 都支持 ADD COLUMN / CREATE INDEX /
-- ALTER TABLE ... DROP CONSTRAINT（与 V2、V33 同一写法）。

-- ============ 1. agent_traces：唯一键修复 + 关联字段 ============
ALTER TABLE agent_traces ADD COLUMN event_id VARCHAR(64) NULL;
ALTER TABLE agent_traces ADD COLUMN seq BIGINT NULL;
ALTER TABLE agent_traces ADD COLUMN attempt INT NOT NULL DEFAULT 1;
ALTER TABLE agent_traces ADD COLUMN request_id VARCHAR(64) NULL;
ALTER TABLE agent_traces ADD COLUMN reason_code VARCHAR(64) NULL;
ALTER TABLE agent_traces ADD COLUMN error_code VARCHAR(64) NULL;

-- 旧唯一键是“同一 run + Agent + 轮次只能有一行”，同一轮重复调用必然撞键被吞，先删掉。
ALTER TABLE agent_traces DROP CONSTRAINT uk_trace_run_agent;

-- event_id 由应用生成（Python 帧用 run_id:seq，Java 侧用来源前缀+主键），
-- 唯一索引只挡真正的重复投递；历史行 event_id 为 NULL，唯一索引允许多个 NULL。
CREATE UNIQUE INDEX uk_trace_event_id ON agent_traces (event_id);
CREATE INDEX idx_trace_run_seq ON agent_traces (run_id, seq);
CREATE INDEX idx_trace_request ON agent_traces (request_id);

-- ============ 2. stats_event：结构化降级原因 ============
ALTER TABLE stats_event ADD COLUMN reason_code VARCHAR(64) NULL;
ALTER TABLE stats_event ADD COLUMN reason_text VARCHAR(512) NULL;
ALTER TABLE stats_event ADD COLUMN error_code VARCHAR(64) NULL;
ALTER TABLE stats_event ADD COLUMN event_source VARCHAR(64) NULL;
ALTER TABLE stats_event ADD COLUMN fallback_action VARCHAR(128) NULL;
ALTER TABLE stats_event ADD COLUMN run_id VARCHAR(64) NULL;
ALTER TABLE stats_event ADD COLUMN trip_id VARCHAR(64) NULL;
ALTER TABLE stats_event ADD COLUMN request_id VARCHAR(64) NULL;
ALTER TABLE stats_event ADD COLUMN attempt INT NULL;

CREATE INDEX idx_stats_event_run ON stats_event (run_id);
CREATE INDEX idx_stats_event_reason ON stats_event (reason_code);

-- ============ 3. runtime_events：统一运行事件表 ============
CREATE TABLE runtime_events (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    event_id        VARCHAR(64)  NULL,
    event_source    VARCHAR(32)  NOT NULL,
    event_type      VARCHAR(32)  NOT NULL,
    status          VARCHAR(20)  NOT NULL,
    run_id          VARCHAR(64)  NULL,
    trip_id         VARCHAR(64)  NULL,
    user_id         BIGINT       NULL,
    trace_id        BIGINT       NULL,
    tool_call_id    BIGINT       NULL,
    request_id      VARCHAR(64)  NULL,
    agent_name      VARCHAR(64)  NULL,
    tool_name       VARCHAR(100) NULL,
    round           INT          NULL,
    seq             BIGINT       NULL,
    attempt         INT          NOT NULL DEFAULT 1,
    reason_code     VARCHAR(64)  NULL,
    reason_text     VARCHAR(512) NULL,
    error_code      VARCHAR(64)  NULL,
    source_name     VARCHAR(64)  NULL,
    fallback_action VARCHAR(128) NULL,
    city            VARCHAR(100) NULL,
    adcode          VARCHAR(20)  NULL,
    duration_ms     INT          NOT NULL DEFAULT 0,
    detail          VARCHAR(1000) NULL,
    create_time     TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_runtime_event_id UNIQUE (event_id)
);

CREATE INDEX idx_runtime_time ON runtime_events (create_time);
CREATE INDEX idx_runtime_run ON runtime_events (run_id);
CREATE INDEX idx_runtime_trip ON runtime_events (trip_id);
CREATE INDEX idx_runtime_user_time ON runtime_events (user_id, create_time);
CREATE INDEX idx_runtime_tool_time ON runtime_events (tool_name, create_time);
CREATE INDEX idx_runtime_status_time ON runtime_events (status, create_time);
CREATE INDEX idx_runtime_reason ON runtime_events (reason_code);
CREATE INDEX idx_runtime_trace ON runtime_events (trace_id);
CREATE INDEX idx_runtime_tool_call ON runtime_events (tool_call_id);

-- ============ 4. 运行日志权限点 ============
INSERT INTO sys_permission (
    code, name, module, description, sort_order, built_in, type, status, risk_level
) VALUES
    ('runtime.log.read', '查看运行日志', '运行运维', '查询 Agent、工具、外部数据源的运行事件与降级记录', 120, TRUE, 'MENU', 'ACTIVE', 'LOW'),
    ('runtime.log.detail', '查看运行事件详情', '运行运维', '查看单条运行事件的结构化原因与关联标识', 121, TRUE, 'BUTTON', 'ACTIVE', 'LOW'),
    ('runtime.replay', '回放运行时间线', '运行运维', '按 runId 查看同一次运行的完整事件时间线', 122, TRUE, 'BUTTON', 'ACTIVE', 'LOW');

INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id
FROM sys_role r
CROSS JOIN sys_permission p
WHERE r.code IN ('ADMIN', 'SUPER_ADMIN')
  AND p.code IN ('runtime.log.read', 'runtime.log.detail', 'runtime.replay');
