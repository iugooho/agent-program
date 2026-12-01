-- 新规划链路统一走 conversations/messages，旧统计只挂在已下线的同步规划接口上，
-- 导致历史会话和成功成稿没有进入 stats_event。这里按现有业务事实回填一次，
-- 后续由 AgentController 和 AgentRunEventService 实时写入。

INSERT INTO stats_event (
    event_id, event_type, user_id, duration_ms, success, degraded, dim_key, create_time
)
SELECT CONCAT('backfill-conversation-', c.id),
       'CONVERSATION_CREATED',
       c.user_id,
       NULL,
       TRUE,
       FALSE,
       NULL,
       c.create_time
FROM conversations c
WHERE c.trip_id IS NOT NULL
  AND c.trip_id <> '';

INSERT INTO stats_event (
    event_id, event_type, user_id, duration_ms, success, degraded, dim_key, create_time
)
SELECT CONCAT('backfill-trip-', m.id),
       'TRIP_GENERATED',
       c.user_id,
       NULL,
       TRUE,
       FALSE,
       NULL,
       COALESCE(m.create_time, c.create_time)
FROM messages m
JOIN conversations c ON c.id = m.conversation_id
WHERE m.role = 'ASSISTANT'
  AND m.content LIKE '行程已生成%';
