# 本项目 MySQL 8 连接信息（供 IDEA 数据源使用）

## IDEA 里怎么填

在「数据源和驱动程序」窗口里，**不要用默认那条 H2 的 `default@localhost`**。先点左侧 `+` → `MySQL`，然后按下面填：

| 字段 | 值 |
|---|---|
| 名称 | `travel@localhost` |
| 主机 | `localhost` |
| 端口 | `3306` |
| 身份验证 | 用户与密码 |
| 用户 | `travel` |
| 密码 | `<你的本地数据库密码>` |
| 数据库 | `travel` |
| URL | `jdbc:mysql://localhost:3306/travel?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true` |

填完点 **「测试连接」**，成功后再点「确定」。

驱动：IDEA 会自动下载 MySQL 驱动。如果提示缺驱动，点「驱动程序」页 → MySQL → 下载。

## 为什么原来那条 H2 连不上

截图里那条是 `jdbc:h2:tcp://localhost:9092/default`，这是 H2 的 **Remote/TCP 模式**，需要独立启动一个 H2 TCP Server 进程。

本项目 `application-local.yml` 用的是**内存模式**：

```
url: jdbc:h2:mem:travel-planner-backend;MODE=MySQL;DB_CLOSE_DELAY=-1
```

`mem:` 库只存在于 Spring Boot 进程自己的 JVM 内存里，9092 端口上根本没有 H2 Server 在听，所以连不上是必然的。而且即使 IDEA 起了自己的 H2，也不是应用正在用的那个库。

现在项目已经切到真实 MySQL，直接用上面的 MySQL 数据源看数据即可。

## 数据库里有什么

Flyway 12 个迁移全部在 MySQL 上执行成功，共 20 张表：

```
auth_security_event          sys_permission_package
auth_session                 sys_permission_package_item
conversations                sys_role
flyway_schema_history        sys_role_data_scope_dept
messages                     sys_role_permission
sys_auth_audit_log           sys_user_department
sys_department               sys_user_role
sys_permission               travel_plan
sys_permission_dependency    user_notification_preferences
users                        user_preferences
```

初始数据：

- `users`：2 行（demo / admin）
- `sys_role`：3 行
- `sys_permission`：17 行
- `sys_role_permission`：34 行

## 账号

| 账号 | 密码 | 角色 |
|---|---|---|
| `demo` | 由 `.run\` 运行配置里的 `APP_DEV_USER_PASSWORD` 决定 | USER |
| `admin` | 由 `.run\` 运行配置里的 `APP_DEV_ADMIN_PASSWORD` 决定 | SUPER_ADMIN |

这两个账号是 `LocalUserInitializer` 在 prod / local profile 启动时用环境变量创建或更新的。密码不写进仓库，看 `.run\backend-mysql-jdk21.run.xml` 的 `environmentProperties`（该目录已被 `.gitignore` 忽略）。

## 常用 SQL

```sql
-- 看用户
SELECT id, username, nickname, status, create_time FROM users;

-- 看权限树
SELECT id, code, name, parent_id, type, route_path, sort_order
FROM sys_permission ORDER BY sort_order, id;

-- 看某人的角色和权限
SELECT r.code AS role_code
FROM sys_role r JOIN sys_user_role ur ON ur.role_id = r.id
WHERE ur.user_id = 1;

SELECT DISTINCT p.code
FROM sys_permission p
JOIN sys_role_permission rp ON rp.permission_id = p.id
JOIN sys_user_role ur ON ur.role_id = rp.role_id
WHERE ur.user_id = 1 AND p.status = 'ACTIVE' AND p.type <> 'CATALOG';

-- 看 Flyway 迁移记录
SELECT installed_rank, version, description, success FROM flyway_schema_history ORDER BY installed_rank;

-- 看对话
SELECT id, user_id, title, status, last_message_time FROM conversations;
SELECT id, conversation_id, role, status, LEFT(content, 50) AS preview FROM messages ORDER BY id;
```

## 端口与进程

| 服务 | 端口 | 说明 |
|---|---|---|
| MySQL 8.0.46 | 3306 | `D:\mysql-8.0.46` |
| 后端 Spring Boot | 8080 | 运行配置 `backend: MySQL 8 (JDK 21)` |
| 前端 Vite | 5174 | 只绑 `::1`，用 `localhost:5174` 访问，不要用 `127.0.0.1` |

## 注意

- 数据现在是**持久化**的。H2 内存库那套「重启就清空」的问题没有了。
- 想清空重来：跑 `D:\mysql-dev\init-travel-db.sql` 重建库，再重启后端，Flyway 会重新建表并写入种子数据。
- `backend: local H2 (JDK 21)` 和 `backend: MySQL 8 (JDK 21)` 两个运行配置都在，随时可以切回 H2。
