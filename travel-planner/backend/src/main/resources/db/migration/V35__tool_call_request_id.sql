-- 工具调用日志：补 request_id 列，把日志行与数据库记录串起来。
--
-- 背景：A 的 RequestIdFilter 已为每个请求生成 requestId 并写入 MDC，日志 pattern
-- 里就有 [requestId=xxx]。但 tool_calls 表没有这一列，导致「日志里看到一次慢调用」
-- 与「库里是哪一行」对不上，只能按时间猜。
--
-- 兼容性：H2（本地/单测，MODE=MySQL）与 MySQL 8 都支持 ADD COLUMN + CREATE INDEX。
-- request_id 允许为空：工具可能由定时任务或智能体内部触发，没有 HTTP 请求上下文。

ALTER TABLE tool_calls ADD COLUMN request_id VARCHAR(64) NULL;

CREATE INDEX idx_tool_calls_request ON tool_calls (request_id);
