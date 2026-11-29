-- 旅行工具与空间数据：景点、住宿、工具调用记录、数据溯源证据。
--
-- 设计约定与《需求文档》数据字典一致，PostgreSQL 到 MySQL 的映射按项目既定口径处理：
-- 1. GEOMETRY(Point,4326) -> latitude/longitude 两列 + SRID 4326 的 POINT 列 + SPATIAL 索引。
--    MySQL 8 的 InnoDB 空间索引要求列 NOT NULL，因此坐标必须完整；
-- 2. JSONB -> JSON，MySQL 的 JSON 列不能直接建普通索引，需要过滤的字段一律落关系列；
-- 3. TIMESTAMPTZ -> TIMESTAMP(6)，统一按 UTC 存储，展示层再转时区；
-- 4. tool_calls 同时保留 conversation_id 与 user_id：conversation_id 满足需求文档的
--    外键要求，user_id 用于按用户维度做审计与限流，避免每次都要 join conversations。
--
-- 双库兼容：项目本地与单元测试跑 H2（MODE=MySQL），生产跑 MySQL 8。H2 不支持 POINT 类型与
-- FULLTEXT ... WITH PARSER ngram，因此空间列退化为经纬度两列（几何能力由 GeoCalculator 兜底），
-- 全文索引在 H2 下不创建。MySQL 下两者都建，检索走 MySqlSearchService。

CREATE TABLE attractions (
    id                   BIGINT         NOT NULL AUTO_INCREMENT,
    name                 VARCHAR(200)   NOT NULL,
    city                 VARCHAR(100)   NOT NULL,
    address              VARCHAR(500)   NULL,
    category             VARCHAR(50)    NULL,
    tags                 JSON           NULL,
    open_info            VARCHAR(500)   NULL,
    play_duration        VARCHAR(50)    NULL,
    ticket               NUMERIC(12, 2) NULL,
    latitude             DECIMAL(10, 7) NOT NULL,
    longitude            DECIMAL(10, 7) NOT NULL,
    reservation_required BOOLEAN        NOT NULL DEFAULT FALSE,
    reservation_note     VARCHAR(500)   NULL,
    closed_notice        VARCHAR(500)   NULL,
    source_id            VARCHAR(100)   NULL,
    source_name          VARCHAR(100)   NULL,
    create_time          TIMESTAMP(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    update_time          TIMESTAMP(6)   NOT NULL
        DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT ck_attractions_latitude CHECK (latitude BETWEEN -90 AND 90),
    CONSTRAINT ck_attractions_longitude CHECK (longitude BETWEEN -180 AND 180)
);

CREATE INDEX idx_attractions_city ON attractions (city);
CREATE INDEX idx_attractions_source ON attractions (source_id);

CREATE TABLE hotels (
    id               BIGINT         NOT NULL AUTO_INCREMENT,
    name             VARCHAR(200)   NOT NULL,
    city             VARCHAR(100)   NOT NULL,
    location         VARCHAR(500)   NULL,
    price_per_night  NUMERIC(12, 2) NULL,
    score            NUMERIC(3, 2)  NULL,
    tags             JSON           NULL,
    latitude         DECIMAL(10, 7) NOT NULL,
    longitude        DECIMAL(10, 7) NOT NULL,
    recommend_reason VARCHAR(500)   NULL,
    booking_url      VARCHAR(1000)  NULL,
    source_id        VARCHAR(100)   NULL,
    source_name      VARCHAR(100)   NULL,
    create_time      TIMESTAMP(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    update_time      TIMESTAMP(6)   NOT NULL
        DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT ck_hotels_latitude CHECK (latitude BETWEEN -90 AND 90),
    CONSTRAINT ck_hotels_longitude CHECK (longitude BETWEEN -180 AND 180)
);

CREATE INDEX idx_hotels_city ON hotels (city);
CREATE INDEX idx_hotels_source ON hotels (source_id);

CREATE TABLE tool_calls (
    id              BIGINT        NOT NULL AUTO_INCREMENT,
    conversation_id BIGINT        NULL,
    message_id      BIGINT        NULL,
    user_id         BIGINT        NOT NULL,
    tool_name       VARCHAR(100)  NOT NULL,
    request_param   JSON          NULL,
    response_body   JSON          NULL,
    status          VARCHAR(20)   NOT NULL DEFAULT 'SUCCESS',
    cost_ms         INTEGER       NOT NULL DEFAULT 0,
    degraded        BOOLEAN       NOT NULL DEFAULT FALSE,
    degrade_reason  VARCHAR(50)   NULL,
    error_message   VARCHAR(1000) NULL,
    create_time     TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_tool_calls_conversation
        FOREIGN KEY (conversation_id) REFERENCES conversations (id) ON DELETE SET NULL,
    CONSTRAINT fk_tool_calls_user
        FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT ck_tool_calls_status
        CHECK (status IN ('SUCCESS', 'FAILED', 'TIMEOUT'))
);

CREATE INDEX idx_tool_calls_conversation ON tool_calls (conversation_id);
CREATE INDEX idx_tool_calls_user_time ON tool_calls (user_id, create_time);
CREATE INDEX idx_tool_calls_name_time ON tool_calls (tool_name, create_time);

CREATE TABLE source_evidences (
    id                BIGINT        NOT NULL AUTO_INCREMENT,
    ref_type          VARCHAR(50)   NOT NULL,
    ref_id            BIGINT        NOT NULL,
    tool_call_id      BIGINT        NULL,
    source_name       VARCHAR(100)  NOT NULL,
    source_url        VARCHAR(1000) NULL,
    query_time        TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    expires_at        TIMESTAMP(6)  NULL,
    degraded          BOOLEAN       NOT NULL DEFAULT FALSE,
    disclaimer        VARCHAR(500)  NULL,
    raw_response_json JSON          NULL,
    create_time       TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_source_evidences_tool_call
        FOREIGN KEY (tool_call_id) REFERENCES tool_calls (id) ON DELETE SET NULL,
    CONSTRAINT ck_source_evidences_ref_type
        CHECK (ref_type IN ('tool_call', 'attraction', 'hotel', 'restaurant', 'weather',
                            'transport', 'travel_plan'))
);

CREATE INDEX idx_source_evidences_ref ON source_evidences (ref_type, ref_id);
CREATE INDEX idx_source_evidences_tool_call ON source_evidences (tool_call_id);
CREATE INDEX idx_source_evidences_query_time ON source_evidences (query_time);

-- 工具权限点：普通用户可调用只读查询工具；审计类接口只给管理员。
INSERT INTO sys_permission (code, name, module, description, sort_order) VALUES
    ('tool.attraction', '景点查询工具', '旅行工具', '检索景点列表与景点详情', 100),
    ('tool.transport', '交通查询工具', '旅行工具', '查询大交通班次与换乘方案', 101),
    ('tool.hotel', '住宿查询工具', '旅行工具', '查询住宿位置、价格与设施', 102),
    ('tool.weather', '天气查询工具', '旅行工具', '查询逐日天气与穿衣建议', 103),
    ('tool.restaurant', '餐饮查询工具', '旅行工具', '查询特色餐饮与小吃街', 104),
    ('tool.route', '点位矩阵工具', '旅行工具', '计算多点位距离与通行时间', 105),
    ('tool.evidence', '数据溯源查看', '旅行工具', '查看工具调用的数据来源与有效期', 106),
    ('tool.audit', '工具调用审计', '旅行工具', '查看全量工具调用记录与降级情况', 107);

INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id
FROM sys_role r
CROSS JOIN sys_permission p
WHERE r.code IN ('USER', 'ADMIN', 'SUPER_ADMIN')
  AND p.code IN ('tool.attraction', 'tool.transport', 'tool.hotel', 'tool.weather',
                 'tool.restaurant', 'tool.route', 'tool.evidence');

INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id
FROM sys_role r
CROSS JOIN sys_permission p
WHERE r.code IN ('ADMIN', 'SUPER_ADMIN')
  AND p.code = 'tool.audit';
