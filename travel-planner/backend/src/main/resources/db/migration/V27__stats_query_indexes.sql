-- 大屏查询的索引补齐（V5）。
--
-- 1. stats_event 的读法全部是 WHERE create_time >= ? AND create_time < ?（分组汇总、榜单、环节耗时）。
--    V4 建的是 (event_type, create_time) 复合索引，create_time 在第二列，
--    只有「先按 event_type 等值过滤」时才能用；summarizeEvents 没有 event_type 条件，
--    实际会退化成全表扫描。补一条只含 create_time 的索引，让时间范围能走索引。
--
-- 2. summarizeUsers 用 SUM(CASE WHEN create_time ...) 统计新增用户，过滤条件在聚合函数里，
--    MySQL 同样用不上索引条件，只能扫全表；补 create_time 索引后至少能缩小扫描范围。
--    （last_login_time 的索引 V2 已经建过，不重复建。）

CREATE INDEX idx_stats_event_create_time ON stats_event (create_time);

CREATE INDEX idx_users_create_time ON users (create_time);
