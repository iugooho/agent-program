-- E 板块：行程引擎与导出。
-- 覆盖行程版本表、按天/按项明细表、导出文件表、规划任务表。
-- JSON 形态的行程快照统一使用 LONGTEXT 存储：MySQL 8 与本地 H2(MODE=MySQL) 双兼容，
-- 且按方案约定只看整份读写，不参与 WHERE/ORDER BY/GROUP BY。

CREATE TABLE itineraries (
    id                BIGINT        NOT NULL AUTO_INCREMENT,
    trip_request_id   BIGINT        NOT NULL,
    owner_id          BIGINT        NOT NULL,
    department_id     BIGINT        NULL,
    version           INT           NOT NULL DEFAULT 1,
    total_cost        DECIMAL(12, 2) NOT NULL DEFAULT 0.00,
    status            VARCHAR(20)   NOT NULL DEFAULT 'DRAFT',
    is_current        TINYINT(1)    NOT NULL DEFAULT 1,
    current_flag      TINYINT       GENERATED ALWAYS AS (
        CASE WHEN is_current = 1 THEN 1 ELSE NULL END
    ),
    title             VARCHAR(120)  NOT NULL,
    destinations      VARCHAR(255)  NOT NULL DEFAULT '',
    start_date        DATE          NULL,
    total_days        INT           NOT NULL DEFAULT 1,
    itinerary_json    LONGTEXT      NOT NULL,
    share_token       VARCHAR(64)   NULL,
    create_time       TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    update_time       TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_itineraries_request_version UNIQUE (trip_request_id, version),
    CONSTRAINT uk_itineraries_current UNIQUE (trip_request_id, current_flag),
    CONSTRAINT uk_itineraries_share_token UNIQUE (share_token)
);

CREATE INDEX idx_itineraries_owner ON itineraries (owner_id, id);

CREATE INDEX idx_itineraries_department ON itineraries (department_id);

CREATE INDEX idx_itineraries_status ON itineraries (status, update_time);

CREATE TABLE itinerary_days (
    id                   BIGINT        NOT NULL AUTO_INCREMENT,
    itinerary_id         BIGINT        NOT NULL,
    version              INT           NOT NULL,
    day_no               INT           NOT NULL,
    trip_date            DATE          NULL,
    city                 VARCHAR(80)   NULL,
    hotel_name           VARCHAR(120)  NULL,
    hotel_address        VARCHAR(255)  NULL,
    hotel_nightly_cost   DECIMAL(12, 2) NULL,
    day_tips             VARCHAR(500)  NULL,
    intensity            VARCHAR(20)   NOT NULL DEFAULT 'BALANCED',
    create_time          TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_itinerary_days_no UNIQUE (itinerary_id, day_no, version)
);

CREATE INDEX idx_itinerary_days_itinerary ON itinerary_days (itinerary_id);

CREATE TABLE itinerary_items (
    id                BIGINT        NOT NULL AUTO_INCREMENT,
    itinerary_id      BIGINT        NOT NULL,
    itinerary_day_id  BIGINT        NOT NULL,
    version           INT           NOT NULL,
    day_no            INT           NOT NULL,
    seq_no            INT           NOT NULL,
    item_type         VARCHAR(20)   NOT NULL,
    title             VARCHAR(120)  NOT NULL,
    start_time        VARCHAR(5)    NULL,
    end_time          VARCHAR(5)    NULL,
    location          VARCHAR(255)  NULL,
    cost              DECIMAL(12, 2) NOT NULL DEFAULT 0.00,
    is_fixed          TINYINT(1)    NOT NULL DEFAULT 0,
    notes             VARCHAR(500)  NULL,
    create_time       TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_itinerary_items_itinerary
        FOREIGN KEY (itinerary_id) REFERENCES itineraries (id) ON DELETE CASCADE
);

CREATE INDEX idx_itinerary_items_itinerary ON itinerary_items (itinerary_id, day_no, seq_no);

CREATE INDEX idx_itinerary_items_day ON itinerary_items (itinerary_day_id);

CREATE TABLE export_files (
    id              BIGINT        NOT NULL AUTO_INCREMENT,
    task_id         VARCHAR(36)   NULL,
    itinerary_id    BIGINT        NOT NULL,
    itinerary_version INT         NOT NULL DEFAULT 1,
    owner_id        BIGINT        NOT NULL,
    file_type       VARCHAR(20)   NOT NULL,
    storage_path    VARCHAR(500)  NULL,
    file_name       VARCHAR(200)  NULL,
    content_type    VARCHAR(100)  NULL,
    size_bytes      BIGINT        NOT NULL DEFAULT 0,
    checksum        VARCHAR(64)   NULL,
    download_token  VARCHAR(64)   NULL,
    status          VARCHAR(20)   NOT NULL DEFAULT 'PENDING',
    error_message   VARCHAR(500)  NULL,
    expires_at      TIMESTAMP(6)  NULL,
    create_time     TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    update_time     TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id)
);

CREATE INDEX idx_export_files_itinerary ON export_files (itinerary_id, id);

CREATE INDEX idx_export_files_owner ON export_files (owner_id, id);

CREATE INDEX idx_export_files_status ON export_files (status, expires_at);

CREATE INDEX idx_export_files_task ON export_files (task_id);

CREATE TABLE planning_tasks (
    id                  BIGINT        NOT NULL AUTO_INCREMENT,
    task_id             VARCHAR(36)   NOT NULL,
    itinerary_id        BIGINT        NULL,
    owner_id            BIGINT        NOT NULL,
    task_type           VARCHAR(20)   NOT NULL,
    status              VARCHAR(20)   NOT NULL DEFAULT 'PENDING',
    step                VARCHAR(40)   NOT NULL DEFAULT 'QUEUED',
    progress            INT           NOT NULL DEFAULT 0,
    message             VARCHAR(500)  NULL,
    payload_json        LONGTEXT      NULL,
    result_itinerary_id BIGINT        NULL,
    failure_reason      VARCHAR(500)  NULL,
    create_time         TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    update_time         TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_planning_tasks_task_id UNIQUE (task_id)
);

CREATE INDEX idx_planning_tasks_owner ON planning_tasks (owner_id, id);

CREATE INDEX idx_planning_tasks_itinerary ON planning_tasks (itinerary_id, id);

CREATE INDEX idx_planning_tasks_status ON planning_tasks (status, update_time);
