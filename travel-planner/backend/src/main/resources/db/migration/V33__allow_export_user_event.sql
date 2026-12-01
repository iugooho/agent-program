-- 导出成稿也需要进入用户行为流水，前端会以 EXPORT 类型上报。
-- 旧约束只允许浏览/点击/点赞/收藏/分享/停留，导致导出整笔事务回滚。

ALTER TABLE user_events DROP CONSTRAINT ck_user_events_type;

ALTER TABLE user_events ADD CONSTRAINT ck_user_events_type
    CHECK (event_type IN ('VIEW', 'CLICK', 'LIKE', 'FAVORITE', 'SHARE', 'DWELL', 'EXPORT'));
