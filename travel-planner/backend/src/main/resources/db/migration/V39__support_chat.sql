-- 用户与管理员之间的实时客服会话。
--
-- 两类数据分开存：
-- 1. support_conversation 一个用户同时只有一条进行中会话（第二个入口直接复用），
--    管理员接管后记 assignee_id，未读按两侧各存一个计数，列表页不必每次 COUNT。
-- 2. support_message 是消息本体，client_msg_id 用来做前端重发去重——
--    网络抖动导致同一条消息发两遍时，靠唯一索引挡掉第二次，而不是在应用层比对内容。
--
-- 双库兼容：H2(MODE=MySQL) 与 MySQL 8 都支持 AUTO_INCREMENT 与 CREATE INDEX（同 V36）。

CREATE TABLE support_conversation (
    id               BIGINT      NOT NULL AUTO_INCREMENT,
    user_id          BIGINT      NOT NULL,
    assignee_id      BIGINT      NULL,
    status           VARCHAR(20) NOT NULL DEFAULT 'OPEN',
    last_message_at  DATETIME    NULL,
    unread_for_user  INT         NOT NULL DEFAULT 0,
    unread_for_admin INT         NOT NULL DEFAULT 0,
    create_time      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
);

-- 用户侧按「我的进行中会话」查，后台按最后消息时间倒序排。
CREATE INDEX idx_support_conv_user ON support_conversation (user_id, status);
CREATE INDEX idx_support_conv_last ON support_conversation (last_message_at);

CREATE TABLE support_message (
    id              BIGINT        NOT NULL AUTO_INCREMENT,
    conversation_id BIGINT        NOT NULL,
    sender_id       BIGINT        NOT NULL,
    sender_role     VARCHAR(20)   NOT NULL,
    content         VARCHAR(2000) NOT NULL,
    content_type    VARCHAR(20)   NOT NULL DEFAULT 'TEXT',
    client_msg_id   VARCHAR(64)   NULL,
    create_time     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
);

-- 增量拉取用 (conversation_id, id) 走索引，比按时间戳稳（同一秒可能有多条）。
CREATE INDEX idx_support_msg_conv ON support_message (conversation_id, id);
CREATE UNIQUE INDEX uk_support_msg_client ON support_message (conversation_id, client_msg_id);