-- 动作级权限补点：
-- 1) 改稿重排从 trip.create 里拆出来，单独用 trip.update 授权；
-- 2) 知识图谱读写从"后台入口 admin.console.access"里拆出来，避免所有管理员都能改图谱。
INSERT INTO sys_permission (
    code, name, module, description, sort_order, built_in, type, status, risk_level
) VALUES
    ('trip.update', '修改行程', '行程规划', '改稿重排、调整每日安排与酒店', 24, TRUE, 'BUTTON', 'ACTIVE', 'MEDIUM'),
    ('catalog.knowledge', '知识图谱', '知识图谱', '图谱节点与关系的查看和编辑', 32, TRUE, 'CATALOG', 'ACTIVE', 'LOW');

CREATE TABLE tmp_permission_v34 AS
SELECT id, code
FROM sys_permission
WHERE code IN ('catalog.trip', 'catalog.knowledge');

UPDATE sys_permission
SET parent_id = (SELECT id FROM tmp_permission_v34 WHERE code = 'catalog.trip')
WHERE code = 'trip.update';

INSERT INTO sys_permission (
    code, name, module, description, parent_id, sort_order, built_in, type, status, risk_level
)
SELECT 'knowledge.node.read', '查看知识图谱', '知识图谱', '图谱视图、节点与关系列表',
       id, 33, TRUE, 'MENU', 'ACTIVE', 'LOW'
FROM tmp_permission_v34
WHERE code = 'catalog.knowledge';

INSERT INTO sys_permission (
    code, name, module, description, parent_id, sort_order, built_in, type, status, risk_level
)
SELECT 'knowledge.node.write', '编辑知识图谱', '知识图谱', '新增、修改、删除节点与关系',
       id, 34, TRUE, 'BUTTON', 'ACTIVE', 'MEDIUM'
FROM tmp_permission_v34
WHERE code = 'catalog.knowledge';

DROP TABLE tmp_permission_v34;

-- 授权：改稿能力原本包含在 trip.create 里，三个内置角色都保留。
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id
FROM sys_role r
JOIN sys_permission p ON p.code = 'trip.update'
WHERE r.code IN ('USER', 'ADMIN', 'SUPER_ADMIN');

-- 知识图谱：内置管理员默认保留读写，普通用户不可见。
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id
FROM sys_role r
JOIN sys_permission p ON p.code IN ('knowledge.node.read', 'knowledge.node.write')
WHERE r.code IN ('ADMIN', 'SUPER_ADMIN');

-- 依赖：写图谱必须先有查看；改稿必须先有查看行程。
INSERT INTO sys_permission_dependency (permission_id, required_permission_id)
SELECT child.id, parent.id
FROM sys_permission child
JOIN sys_permission parent ON parent.code = 'trip.read'
WHERE child.code = 'trip.update';

INSERT INTO sys_permission_dependency (permission_id, required_permission_id)
SELECT child.id, parent.id
FROM sys_permission child
JOIN sys_permission parent ON parent.code = 'knowledge.node.read'
WHERE child.code = 'knowledge.node.write';

-- 行程操作包里补上改稿能力，保持"一键套用"结果和内置角色一致。
INSERT INTO sys_permission_package_item (package_id, permission_id)
SELECT pp.id, p.id
FROM sys_permission_package pp
JOIN sys_permission p ON p.code = 'trip.update'
WHERE pp.code = 'TRIP_OPERATOR';
