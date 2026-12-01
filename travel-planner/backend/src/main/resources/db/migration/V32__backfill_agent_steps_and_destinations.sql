-- 异步规划轨迹此前只写 agent_traces，没有进入大屏 event 表。
-- 这里回填智能体环节耗时，并尽量从历史成稿标题中提取目的地城市。

INSERT INTO stats_event (
    event_id, event_type, user_id, duration_ms, success, degraded, dim_key, create_time
)
SELECT CONCAT('backfill-agent-step-', t.id),
       'AGENT_STEP',
       c.user_id,
       t.duration_ms,
       CASE WHEN t.status IN ('ok', 'degraded') THEN TRUE ELSE FALSE END,
       CASE WHEN t.status = 'degraded' THEN TRUE ELSE FALSE END,
       t.agent_name,
       t.create_time
FROM agent_traces t
LEFT JOIN conversations c ON c.latest_run_id = t.run_id
WHERE t.kind = 'agent';

UPDATE stats_event e
SET e.dim_key = (
    SELECT CASE
        WHEN LOCATE('《', m.content) > 0
             AND LOCATE(' ', m.content, LOCATE('《', m.content) + 1) > 0
        THEN SUBSTRING(
            m.content,
            LOCATE('《', m.content) + 1,
            LOCATE(' ', m.content, LOCATE('《', m.content) + 1) - LOCATE('《', m.content) - 1
        )
        WHEN LOCATE('《', m.content) > 0
             AND LOCATE('》', m.content, LOCATE('《', m.content) + 1) > 0
        THEN SUBSTRING(
            m.content,
            LOCATE('《', m.content) + 1,
            LOCATE('》', m.content, LOCATE('《', m.content) + 1) - LOCATE('《', m.content) - 1
        )
        ELSE NULL
    END
    FROM messages m
    WHERE CONCAT('backfill-trip-', m.id) = e.event_id
)
WHERE e.event_type = 'TRIP_GENERATED'
  AND e.event_id LIKE 'backfill-trip-%'
  AND e.dim_key IS NULL;
