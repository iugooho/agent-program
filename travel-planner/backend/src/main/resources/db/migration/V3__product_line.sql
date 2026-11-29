-- 线路库：可上架的预置线路（运营侧），与智能体现算的行程分开存放。
-- 只做"能建、能改、能上下架、能查"四件事；行程明细仍由智能体生成，
-- 线路库保存的是"这条产品卖什么"（城市、天数、起步价、卖点）。
-- 写法与 V1/V2 一致：只用 MySQL 8 与 H2(MODE=MySQL) 都支持的语法。

CREATE TABLE IF NOT EXISTS product_line (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    code        VARCHAR(64)  NOT NULL,
    title       VARCHAR(128) NOT NULL,
    origin      VARCHAR(32)  NULL,
    cities      VARCHAR(128) NOT NULL,
    days        INT          NOT NULL DEFAULT 1,
    price       DECIMAL(10, 2) NOT NULL DEFAULT 0,
    highlights  VARCHAR(512) NULL,
    status      VARCHAR(16)  NOT NULL DEFAULT 'draft',
    audit_log   VARCHAR(512) NULL,
    update_by   VARCHAR(64)  NULL,
    create_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uk_product_line_code UNIQUE (code)
);

CREATE INDEX idx_product_line_status ON product_line (status);
