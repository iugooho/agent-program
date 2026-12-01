-- 异步规划上线后，历史 TRIP_GENERATED 只有次数、没有耗时；工具调用也没有进入统计表。
-- 这里从 agent_traces 回填已有成功成稿的总耗时，并补一条信息采集工具调用。

UPDATE stats_event e
SET e.duration_ms = (
    SELECT SUM(t.duration_ms)
    FROM messages m
    JOIN conversations c ON c.id = m.conversation_id
    JOIN agent_traces t ON t.run_id = c.latest_run_id AND t.kind = 'agent'
    WHERE CONCAT('backfill-trip-', m.id) = e.event_id
)
WHERE e.event_type = 'TRIP_GENERATED'
  AND e.event_id LIKE 'backfill-trip-%'
  AND e.duration_ms IS NULL;

INSERT INTO stats_event (
    event_id, event_type, user_id, duration_ms, success, degraded, dim_key, create_time
)
SELECT CONCAT('backfill-tool-', m.id),
       'TOOL_CALLED',
       c.user_id,
       COALESCE((
           SELECT SUM(t.duration_ms)
           FROM agent_traces t
           WHERE t.run_id = c.latest_run_id
             AND t.agent_name = 'research'
       ), 0),
       TRUE,
       CASE WHEN EXISTS (
           SELECT 1
           FROM agent_traces t
           WHERE t.run_id = c.latest_run_id
             AND t.status = 'degraded'
       ) THEN TRUE ELSE FALSE END,
       'research.collect',
       COALESCE(m.create_time, c.create_time)
FROM messages m
JOIN conversations c ON c.id = m.conversation_id
WHERE m.role = 'ASSISTANT'
  AND m.content LIKE '行程已生成%';
