-- 后台权限颗粒度：把"所有后台入口共用 admin.console.access"拆成按功能的入口与读写分离。
--
-- admin.console.access 保留两个职责且不再扩张：
--   1) 进后台的总闸（SecurityConfig 对 /api/v1/admin/** 的要求）；
--   2) "权限验证"页（/admin/access）自己的菜单节点。
-- 新增的码作为它的子节点，形成"总闸 + 细码"两层把关：
-- 想只看客服的角色，给 admin.console.access + admin.support.access 即可，不必顺带拿到话术发布能力。

-- 幂等插入：某些环境（含本地已演示过的库）可能已手工加过其中某个码，
-- 重复 INSERT 会因 code 唯一索引直接让整个迁移失败，这里逐行判存在再插入。
INSERT INTO sys_permission (
    code, name, module, description, sort_order, built_in, type, status, risk_level
)
SELECT t.code, t.name, t.module, t.description, t.sort_order, TRUE, t.type, 'ACTIVE', t.risk_level
FROM (
    SELECT 'admin.dashboard.access' AS code, '数据大屏' AS name, '系统管理' AS module,
           '运行统计、趋势、热门需求与消息队列监控' AS description, 61 AS sort_order,
           'MENU' AS type, 'LOW' AS risk_level
    UNION ALL
    SELECT 'admin.prompt.read', '查看运营配置', '运营配置',
           '话术版本列表与当前生效内容、线路库列表', 62, 'MENU', 'LOW'
    UNION ALL
    SELECT 'admin.prompt.write', '发布话术配置', '运营配置',
           '发布新版本话术，旧版本自动停用并留痕', 63, 'BUTTON', 'MEDIUM'
    UNION ALL
    SELECT 'admin.productline.read', '查看线路库', '运营配置',
           '线路库列表与详情（与运营配置同页展示）', 64, 'API', 'LOW'
    UNION ALL
    SELECT 'admin.productline.write', '编辑线路库', '运营配置',
           '新建、修改与上下架线路', 65, 'BUTTON', 'MEDIUM'
    UNION ALL
    SELECT 'admin.support.access', '客服工作台', '在线客服',
           '客服会话接待、认领、回复与关闭', 66, 'MENU', 'LOW'
) t
WHERE NOT EXISTS (
    SELECT 1 FROM sys_permission p WHERE p.code = t.code
);

-- 挂树：入口类挂到"系统管理"目录，写操作挂到对应读权限下。
-- MySQL 不允许在 UPDATE 的子查询里直接读被更新的表，先固定 ID。
CREATE TABLE tmp_admin_priv_v43 AS
SELECT id, code
FROM sys_permission
WHERE code IN ('catalog.system', 'admin.prompt.read', 'admin.productline.read');

UPDATE sys_permission
SET parent_id = (SELECT id FROM tmp_admin_priv_v43 WHERE code = 'catalog.system'),
    route_path = '/dashboard'
WHERE code = 'admin.dashboard.access';

UPDATE sys_permission
SET parent_id = (SELECT id FROM tmp_admin_priv_v43 WHERE code = 'catalog.system'),
    route_path = '/admin'
WHERE code = 'admin.prompt.read';

UPDATE sys_permission
SET parent_id = (SELECT id FROM tmp_admin_priv_v43 WHERE code = 'catalog.system'),
    route_path = '/admin/support'
WHERE code = 'admin.support.access';

UPDATE sys_permission
SET parent_id = (SELECT id FROM tmp_admin_priv_v43 WHERE code = 'admin.prompt.read')
WHERE code = 'admin.prompt.write';

UPDATE sys_permission
SET parent_id = (SELECT id FROM tmp_admin_priv_v43 WHERE code = 'catalog.system')
WHERE code = 'admin.productline.read';

UPDATE sys_permission
SET parent_id = (SELECT id FROM tmp_admin_priv_v43 WHERE code = 'admin.productline.read')
WHERE code = 'admin.productline.write';

DROP TABLE tmp_admin_priv_v43;

-- 依赖：写必先有读（逐条判存在，兼容环境里已手工配过依赖的情况）。
INSERT INTO sys_permission_dependency (permission_id, required_permission_id)
SELECT child.id, parent.id
FROM sys_permission child
JOIN sys_permission parent ON parent.code = 'admin.prompt.read'
WHERE child.code = 'admin.prompt.write'
  AND NOT EXISTS (
      SELECT 1 FROM sys_permission_dependency d
      WHERE d.permission_id = child.id AND d.required_permission_id = parent.id
  );

INSERT INTO sys_permission_dependency (permission_id, required_permission_id)
SELECT child.id, parent.id
FROM sys_permission child
JOIN sys_permission parent ON parent.code = 'admin.productline.read'
WHERE child.code = 'admin.productline.write'
  AND NOT EXISTS (
      SELECT 1 FROM sys_permission_dependency d
      WHERE d.permission_id = child.id AND d.required_permission_id = parent.id
  );

-- 依赖：所有后台细码都先要总闸，避免出现"有细码却被路径规则拦在门外"的配法。
INSERT INTO sys_permission_dependency (permission_id, required_permission_id)
SELECT child.id, gate.id
FROM sys_permission child
JOIN sys_permission gate ON gate.code = 'admin.console.access'
WHERE child.code IN (
    'admin.dashboard.access', 'admin.prompt.read', 'admin.prompt.write',
    'admin.productline.read', 'admin.productline.write', 'admin.support.access'
)
  AND NOT EXISTS (
      SELECT 1 FROM sys_permission_dependency d
      WHERE d.permission_id = child.id AND d.required_permission_id = gate.id
  );

-- 授权内置管理员：新码默认给 ADMIN 与 SUPER_ADMIN。
-- 同时兜底保证 ADMIN 仍持有 admin.console.access 这个总闸。
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id
FROM sys_role r
JOIN sys_permission p ON p.code IN (
    'admin.dashboard.access', 'admin.prompt.read', 'admin.prompt.write',
    'admin.productline.read', 'admin.productline.write', 'admin.support.access',
    'admin.console.access'
)
WHERE r.code IN ('SUPER_ADMIN', 'ADMIN')
  AND NOT EXISTS (
      SELECT 1
      FROM sys_role_permission rp
      WHERE rp.role_id = r.id
        AND rp.permission_id = p.id
  );
