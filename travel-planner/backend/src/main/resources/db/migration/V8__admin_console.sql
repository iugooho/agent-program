-- 企业后台配套表：管理员操作审计日志 + 审核记录（F：企业后台与交付）。
--
-- 现状问题（评审结论）：后台只有 RBAC 关系变更的"权限审计"，不等于"管理员做了什么"的全量日志；
-- 也没有审核流转表，所以 /admin/reviews 无表可查。
-- 本迁移补齐这两张表，并给已有角色补上新增的权限点，不动任何已有表结构。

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

INSERT INTO sys_permission (code, name, module, description, sort_order) VALUES
    ('admin.user.manage', '管理用户状态', '用户管理', '启用或禁用后台用户账号', 75),
    ('admin.review.read', '查看审核记录', '内容审核', '查看后台审核流转记录', 100),
    ('admin.review.manage', '处理审核', '内容审核', '提交审核记录并通过或驳回', 110);

-- ADMIN 与 SUPER_ADMIN 同步获得新权限点；权限分配页仍可再细分。
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id
FROM sys_role r
CROSS JOIN sys_permission p
WHERE r.code IN ('ADMIN', 'SUPER_ADMIN')
  AND p.code IN ('admin.user.manage', 'admin.review.read', 'admin.review.manage');
