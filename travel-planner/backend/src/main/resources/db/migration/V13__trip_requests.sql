-- 会话与自然语言请求的落库：一行代表一次「一句话发起规划」。
--
-- 归属规则与需求文档一致：
-- 1. 一次旅行一条会话，所以 conversation_id 唯一；
-- 2. 请求原文整体存 request_json，只整份读写，不进 WHERE / ORDER BY；
-- 3. parsed_at 由模块 C 的需求解析器回写，B 只读取它来判断进度；
-- 4. 这里即「行程占位记录」，id 就是对外暴露的 tripId，行程编排（模块 E）
--    完成后由 E 关联自己的行程表，不改这张表的语义。

CREATE TABLE trip_requests (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    conversation_id BIGINT       NOT NULL,
    request_json    LONGTEXT     NOT NULL,
    parsed_at       TIMESTAMP(6) NULL,
    create_time     TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_trip_requests_conversation UNIQUE (conversation_id),
    CONSTRAINT fk_trip_requests_conversation
        FOREIGN KEY (conversation_id) REFERENCES conversations (id) ON DELETE CASCADE
);
