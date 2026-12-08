-- 检索词也要进画像。
--
-- 用户搜了「成都 火锅」却一条都没点，这个信号以前完全丢失：VIEW 只能说明
-- 他来过页面，CLICK 需要他真的点开某条结果。把检索词单独记成 SEARCH，
-- 对象类型用 KEYWORD，画像就能拿到「想吃什么、想去哪」的原始意图。
--
-- V33 的约束只放开了 EXPORT，这里再补一次，不动已有数据。

ALTER TABLE user_events DROP CONSTRAINT ck_user_events_type;

ALTER TABLE user_events ADD CONSTRAINT ck_user_events_type
    CHECK (event_type IN ('VIEW', 'SEARCH', 'CLICK', 'LIKE', 'FAVORITE', 'SHARE', 'DWELL', 'EXPORT'));