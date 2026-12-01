-- 企业后台配套表：管理员操作审计日志 + 审核记录（F：企业后台与交付）。
--
-- 背景：hbtest 主干上已有的 sys_auth_audit_log（V7）记录的是「认证与权限变更」，
-- 不等于「管理员在后台做了什么」的全量操作流水；也没有审核流转表，所以
-- /api/v1/admin/reviews 一直无表可查。本迁移只新增两张表 + 三个权限点，
-- 不改动任何既有表结构。
--
-- 版本号说明：通用迁移已用到 V22（request_id_audit），MySQL 专用迁移占用 V23
-- （mysql_spatial_and_fulltext_indexes），V24 是智能体轨迹（agent_trace_output_text），
-- 两套版本号共用同一序列，故本脚本取 V25。

CREATE TABLE admin_audit_log (
    id          BIGINT        NOT NULL AUTO_INCREMENT,
    actor_id    BIGINT        NULL,
    actor_name  VARCHAR(50)   NULL,
    actor_role  VARCHAR(30)   NULL,
    action      VARCHAR(120)  NOT NULL,
    target_type VARCHAR(50)   NULL,
    target_id   VARCHAR(64)   NULL,
    detail      VARCHAR(1000) NULL,
    http_method VARCHAR(10)   NULL,
    path        VARCHAR(255)  NULL,
    status_code INT           NULL,
    client_ip   VARCHAR(64)   NULL,
    create_time TIMESTAMP(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id)
);

CREATE INDEX idx_admin_audit_create_time ON admin_audit_log (create_time);
CREATE INDEX idx_admin_audit_actor ON admin_audit_log (actor_id, create_time);
CREATE INDEX idx_admin_audit_action ON admin_audit_log (action, create_time);

CREATE TABLE admin_review_record (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    target_type    VARCHAR(50)  NOT NULL,
    target_id      VARCHAR(64)  NOT NULL,
    title          VARCHAR(200) NOT NULL,
    summary        VARCHAR(1000) NULL,
    status         VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    submitter_id   BIGINT       NULL,
    submitter_name VARCHAR(50)  NULL,
    reviewer_id    BIGINT       NULL,
    reviewer_name  VARCHAR(50)  NULL,
    review_comment VARCHAR(500) NULL,
    submit_time    TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    review_time    TIMESTAMP(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT ck_admin_review_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED'))
);

CREATE INDEX idx_admin_review_status ON admin_review_record (status, submit_time);
CREATE INDEX idx_admin_review_target ON admin_review_record (target_type, target_id);

-- 审核目录：主干权限树里有「用户管理 / 审计日志 / 权限管理」三个后台目录，
-- 但没有「内容审核」，这里补一个目录节点，前端菜单才能按模块显隐。
INSERT INTO sys_permission (
    code, name, module, description, sort_order, built_in, type, status
) VALUES
    ('catalog.review', '内容审核', '内容审核', '后台审核流转与处理权限目录', 9, TRUE, 'CATALOG', 'ACTIVE');

-- 新增三个方法权限点，并挂到对应目录下（用户管理 / 内容审核）。
INSERT INTO sys_permission (
    code, name, module, description, sort_order, built_in, type, status, route_path
) VALUES
    ('admin.user.manage', '管理用户状态', '用户管理', '启用或禁用后台用户账号', 75, FALSE, 'BUTTON', 'ACTIVE', '/admin/console'),
    ('admin.review.read', '查看审核记录', '内容审核', '查看后台审核流转记录', 100, FALSE, 'MENU', 'ACTIVE', '/admin/console'),
    ('admin.review.manage', '处理审核', '内容审核', '提交审核记录并通过或驳回', 110, FALSE, 'BUTTON', 'ACTIVE', '/admin/console');

-- MySQL 不允许在 UPDATE 子查询中直接读取目标表，先固定目录 ID（与 V20 写法一致）。
CREATE TABLE tmp_admin_console_catalog AS
SELECT id, code
FROM sys_permission
WHERE code IN ('catalog.user-admin', 'catalog.review');

UPDATE sys_permission
SET parent_id = (SELECT id FROM tmp_admin_console_catalog WHERE code = 'catalog.user-admin')
WHERE code = 'admin.user.manage';

UPDATE sys_permission
SET parent_id = (SELECT id FROM tmp_admin_console_catalog WHERE code = 'catalog.review')
WHERE code IN ('admin.review.read', 'admin.review.manage');

DROP TABLE tmp_admin_console_catalog;

-- 已经拿到后台入口的角色，同步获得新增的三个权限点；权限分配页仍可再细分。
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id
FROM sys_role r
CROSS JOIN sys_permission p
WHERE r.code IN ('ADMIN', 'SUPER_ADMIN')
  AND p.code IN ('admin.user.manage', 'admin.review.read', 'admin.review.manage');
