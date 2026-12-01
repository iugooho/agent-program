-- 用户画像：行为埋点、兴趣特征与画像快照。
--
-- 设计约定：
-- 1. user_events 是原始流水，只追加不改写，按 (user_id, create_time) 建索引供近 N 天统计；
-- 2. user_interest_features 是实时特征：一条 (user_id, target_type, target_id) 记录该用户
--    对某个对象的累计行为与得分，写入时在同一事务内自增，读画像时直接按分数排序；
-- 3. user_profiles 是画像快照，保存总事件数与最近活跃时间，便于后台按活跃度筛选；
-- 4. 行为权重、半衰期、单日上限都在 app.profile.* 配置里，不写死在 SQL。

CREATE TABLE user_events (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    user_id     BIGINT       NOT NULL,
    event_type  VARCHAR(20)  NOT NULL,
    target_type VARCHAR(20)  NOT NULL,
    target_id   VARCHAR(64)  NOT NULL,
    target_name VARCHAR(200) NULL,
    dwell_ms    INT          NULL,
    client_time TIMESTAMP(6) NULL,
    create_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_user_events_user
        FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT ck_user_events_type
        CHECK (event_type IN ('VIEW', 'CLICK', 'LIKE', 'FAVORITE', 'SHARE', 'DWELL'))
);

CREATE INDEX idx_user_events_user_time ON user_events (user_id, create_time);
CREATE INDEX idx_user_events_type_time ON user_events (event_type, create_time);

CREATE TABLE user_interest_features (
    user_id        BIGINT        NOT NULL,
    target_type    VARCHAR(20)   NOT NULL,
    target_id      VARCHAR(64)   NOT NULL,
    target_name    VARCHAR(200)  NULL,
    click_count    INT           NOT NULL DEFAULT 0,
    like_count     INT           NOT NULL DEFAULT 0,
    favorite_count INT           NOT NULL DEFAULT 0,
    share_count    INT           NOT NULL DEFAULT 0,
    dwell_ms       BIGINT        NOT NULL DEFAULT 0,
    score          DECIMAL(12,3) NOT NULL DEFAULT 0,
    last_event_at  TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    create_time    TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    update_time    TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (user_id, target_type, target_id),
    CONSTRAINT fk_user_interest_features_user
        FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
);

CREATE INDEX idx_user_interest_features_score ON user_interest_features (user_id, score);

CREATE TABLE user_profiles (
    user_id       BIGINT       NOT NULL,
    total_events  INT          NOT NULL DEFAULT 0,
    last_event_at TIMESTAMP(6) NULL,
    create_time   TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    update_time   TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (user_id),
    CONSTRAINT fk_user_profiles_user
        FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
);
