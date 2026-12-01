-- 模块作为入口闸门：每个业务模块都要有 CATALOG 目录节点，前端才能按
-- 「模块有没有授权」决定菜单显不显示。智能对话与旅行工具此前只有方法、没有目录，
-- 这里补上目录并把方法挂到目录下面。
INSERT INTO sys_permission (
    code, name, module, description, sort_order, built_in, type, status
) VALUES
    ('catalog.chat', '智能对话', '智能对话', '实时对话与消息管理权限目录', 7, TRUE, 'CATALOG', 'ACTIVE'),
    ('catalog.tool', '旅行工具', '旅行工具', '旅行查询与数据溯源权限目录', 8, TRUE, 'CATALOG', 'ACTIVE');

-- MySQL 不允许在 UPDATE 子查询中直接读取目标表，先固定模块目录 ID。
CREATE TABLE tmp_module_gate_permissions AS
SELECT id, code
FROM sys_permission
WHERE code IN ('catalog.chat', 'catalog.tool');

UPDATE sys_permission
SET parent_id = (SELECT id FROM tmp_module_gate_permissions WHERE code = 'catalog.chat')
WHERE code IN ('chat.use', 'chat.delete');

UPDATE sys_permission
SET parent_id = (SELECT id FROM tmp_module_gate_permissions WHERE code = 'catalog.tool')
WHERE code LIKE 'tool.%';

DROP TABLE tmp_module_gate_permissions;

-- 模块即入口：内置角色按职责补齐目录授权。
-- 超级管理员与管理员拿全部目录；普通用户拿前台四个模块。
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id
FROM sys_role r
JOIN sys_permission p ON p.type = 'CATALOG'
WHERE r.code IN ('SUPER_ADMIN', 'ADMIN')
  AND NOT EXISTS (
      SELECT 1
      FROM sys_role_permission rp
      WHERE rp.role_id = r.id
        AND rp.permission_id = p.id
  );

INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id
FROM sys_role r
JOIN sys_permission p ON p.type = 'CATALOG'
WHERE r.code = 'USER'
  AND p.code IN ('catalog.user', 'catalog.trip', 'catalog.chat', 'catalog.tool')
  AND NOT EXISTS (
      SELECT 1
      FROM sys_role_permission rp
      WHERE rp.role_id = r.id
        AND rp.permission_id = p.id
  );
