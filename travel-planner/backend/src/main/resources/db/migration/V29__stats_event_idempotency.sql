-- 埋点事件加唯一标识：MQ 消息重投、或"投递超时后本地兜底再写一次"，都会造成同一条埋点落库两次。
-- event_id 由应用生成，唯一索引保证重复的那条被数据库挡掉；历史数据没有 event_id，允许为空（唯一索引允许多个 NULL）。
ALTER TABLE stats_event ADD COLUMN event_id VARCHAR(64) NULL;

CREATE UNIQUE INDEX uk_stats_event_event_id ON stats_event (event_id);
