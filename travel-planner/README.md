# travel-planner

旅游规划智能体系统的业务代码库：`backend/` 是 Java 后端（Spring Boot 3.5.16），
`frontend/` 是 Vue 3 前端（Vite），`agent_core/` 是 Python 多智能体引擎，
两端通过 `/api` 接口契约联调，Java 与 Python 之间走 `/internal/*` 内部契约。

本目录最初由 `scaffold-cli` 生成，自 2026-09-20 起转为**长期手写维护**：
不再从模板重新生成，脚手架侧的改动也不会同步进来。业务代码直接写在这里，
禁止在本目录执行 `scaffold.ps1 init --force`（详见仓库根目录 README 第六节）。

## 快速开始

```powershell
# 智能体服务：先建虚拟环境并装依赖（首次）
python -m venv .venv
.venv\Scripts\python.exe -m pip install -r agent_core\requirements.txt

# 智能体服务：启动（默认 8100）
cd agent_core
..\.venv\Scripts\python.exe -m uvicorn server:app --host 127.0.0.1 --port 8100

# 后端：编译 + 单元测试
mvn -f backend/pom.xml test

# 前端：安装依赖并启动开发服务器（固定使用 http://localhost:5174）
cd frontend
npm install
npm run dev
```

本地完整启动使用带占位符的环境变量模板。首次运行先复制并修改密码，再执行一键启动脚本：

```powershell
Copy-Item .env.local.example .env.local
# 编辑 .env.local，替换所有 CHANGE_ME_* 占位符
.\scripts\dev.ps1
```

脚本会加载 `.env.local`，后端在新窗口运行，前端在当前窗口启动。`.env.local` 已被 Git 忽略。

智能体服务的 `/internal/*` 接口用 `X-Internal-Token` 鉴权，令牌取环境变量
`APP_AGENT_INTERNAL_TOKEN`（与后端同名配置一致），默认 `dev-internal-token` 仅供本地开发。
部署到任何共享环境前必须改成随机串，否则等于内部接口没有门禁。

### IDEA 带凭据的运行配置模板

需要连接 MySQL、Redis 和 SMTP 的后端运行配置不要把真实密码提交到仓库。仓库提供两套模板：

```text
.run-templates/backend-local.run.xml
.run-templates/backend-prod.run.xml
```

复制到项目根目录的 `.run/` 后，只修改其中的 `CHANGE_ME_*` 占位符：

```powershell
New-Item -ItemType Directory -Force -Path ..\.run | Out-Null
Copy-Item .run-templates\backend-local.run.xml ..\.run\backend-local.run.xml
Copy-Item .run-templates\backend-prod.run.xml ..\.run\backend-prod.run.xml
```

然后在 IDEA 中编辑对应运行配置：

- local H2：`APP_JWT_SECRET`、`APP_REDIS_PASSWORD`、
  `APP_DEV_USER_PASSWORD`、`APP_DEV_ADMIN_PASSWORD`
- prod MySQL：`DB_USERNAME`、`DB_PASSWORD`、`APP_JWT_SECRET`、
  `APP_REDIS_PASSWORD`、`APP_EMAIL_USERNAME`、`APP_EMAIL_PASSWORD`、
  `APP_EMAIL_FROM`

凭据由运行配置的环境变量提供，不需要修改 `application-*.yml`：

```text
DB_USERNAME
DB_PASSWORD
APP_JWT_SECRET
APP_REDIS_PASSWORD
APP_EMAIL_USERNAME
APP_EMAIL_PASSWORD
APP_EMAIL_FROM
APP_DEV_USER_PASSWORD
APP_DEV_ADMIN_PASSWORD
```

`.run/` 已被 Git 忽略，填好的本机配置不会被提交。

如果不想使用 IDEA 模板，也可以在启动前把同一组变量写入当前终端环境。`backend` 在占位符没有替换时会直接拒绝启动，避免误用仓库默认凭据。

### 本地 H2 演示账号

`local` profile 会根据以下环境变量创建两个演示账号：

- 用户名 `demo`：密码读取 `APP_DEV_USER_PASSWORD`
- 用户名 `admin`：密码读取 `APP_DEV_ADMIN_PASSWORD`

密码只存在于本机环境变量或 `.env` 中，`.env.example` 不包含可直接使用的默认密码。

### Docker Desktop 安装与 Docker Compose 启动

项目提供 `docker-compose.yml`，一次启动 MySQL 8、Redis、Python 智能体、Spring Boot 后端和 Vue 前端。

Windows 推荐安装 Docker Desktop，并在安装时启用 WSL 2。Docker Desktop 已包含 Docker Engine、
`docker` CLI 和 `docker compose`，不需要再单独安装 CLI。安装后启动 Docker Desktop，确认 Engine 正常运行：

```powershell
docker --version
docker compose version
```

首次运行前复制环境变量示例并修改密码与 JWT 密钥：

```powershell
Copy-Item .env.example .env
docker compose up -d --build
```

Compose 主要配置项：

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `MYSQL_ROOT_PASSWORD` | 必填占位符 | MySQL root 密码 |
| `MYSQL_DATABASE` | `travel` | 业务数据库名 |
| `MYSQL_USER` | `travel` | 后端使用的 MySQL 用户 |
| `MYSQL_PASSWORD` | 必填占位符 | 后端数据库密码 |
| `REDIS_PASSWORD` | 必填占位符 | Redis 密码 |
| `APP_JWT_SECRET` | 必填占位符 | JWT 签名密钥，至少 32 字节 |
| `APP_AGENT_INTERNAL_TOKEN` | 必填占位符 | Java 后端与 Python 智能体的内部调用令牌 |
| `APP_AGENT_DEEPSEEK_MODEL` | `deepseek-chat` | Python 智能体使用的 DeepSeek 模型 |
| `APP_BOOTSTRAP_ADMIN_USERNAME` | `admin` | 首次启动创建的管理员账号 |
| `APP_BOOTSTRAP_ADMIN_PASSWORD` | 必填占位符 | 首次启动创建的管理员密码 |
| `MYSQL_PORT` | `3307` | 宿主机 MySQL 端口，避免与本机 3306 冲突 |
| `REDIS_PORT` | `6381` | 宿主机 Redis 端口 |
| `BACKEND_PORT` | `8080` | 宿主机后端端口 |
| `FRONTEND_PORT` | `5174` | 宿主机前端端口 |
| `LOG_PATH` | `/app/logs` | Docker 后端日志目录 |
| `APP_LOG_RETENTION_ENABLED` | `false` | 是否启用数据库日志留存清理 |
| `APP_LOG_RUNTIME_EVENT_DAYS` | `90` | 统一运行事件保留天数 |

`.env` 已被 Git 忽略，不能提交真实密码。生产环境需要替换所有默认凭据。

启动完成后：

- 前端：`http://localhost:5174`
- 后端健康检查：`http://localhost:8080/api/v1/health`
- 智能体健康检查：`docker compose exec agent-core python -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8100/healthz')"`
- MySQL：`localhost:3307`
- Redis：`localhost:6381`

全新数据库会创建 Docker 管理员：

```text
用户名：admin
密码：.env 中 APP_BOOTSTRAP_ADMIN_PASSWORD 的值
```

Compose 对数据库密码、Redis 密码、JWT 密钥和管理员密码使用必填变量；没有填写时不会启动，
避免误用仓库默认密码。

Docker 开发环境使用本地邮箱发件箱模拟验证码投递，验证码不打印到普通应用日志：

```powershell
docker compose exec backend cat /app/target/local-email-outbox.log
```

查看状态和日志：

```powershell
docker compose ps
docker compose logs -f backend
docker compose logs -f agent-core
```

停止服务：

```powershell
docker compose down
```

MySQL、Redis、头像、智能体 SQLite、智能体缓存和导出文件都保存在 Docker volume 中，
`docker compose down` 不会删除数据；需要清空时才使用 `docker compose down -v`。

Docker Desktop 不可用时，仍可按前文的“快速开始”和“本机 Redis”方式运行，但需要自行保证
MySQL、Redis、Java 和 Node.js 的版本与配置一致。

### 知识图谱与 PostgreSQL

知识图谱不放在 MySQL，单独跑一个 PostgreSQL 容器（`docker-compose.pg.yml`），
端口绑 `127.0.0.1:5434`，与代码里的连接串一致：

```powershell
docker compose -f docker-compose.pg.yml up -d
```

首次初始化（数据卷为空）时，容器会按文件名顺序执行 `docker/postgres/init/` 下的脚本：

| 脚本 | 作用 |
| --- | --- |
| `01-create-databases.sql` | 补建 `tripstar_checkpoint`、`tp_checkpoint` 两个存档库 |
| `02-knowledge-graph.sql` | 建 `kg_node` / `kg_edge` / `kg_run_hit` 表结构与索引，可重复执行 |
| `03-knowledge-seed.sql` | 灌入图谱数据：1414 个节点、2674 条边、89 条命中记录 |

也就是说 clone 下来直接起容器就有完整的图谱数据，不需要再跑 `agent_core/experiments/graphrag/`
里的导入脚本。种子约 1 MB，是纯数据脚本：先 COPY 到临时表，再 `INSERT ... ON CONFLICT DO NOTHING`
写入正式表，所以在已有数据的库上重复执行也不会报错，缺的行会补上、已有的行跳过。

注意两点：

- 初始化脚本**只在数据卷为空时执行一次**。要重跑只能
  `docker compose -f docker-compose.pg.yml down -v` 重建（会删掉本地图谱改动）；
  但 `02`、`03` 两个脚本本身可以手工 `psql -f` 重复执行，适合给别人的空库补数据和补结构。
- 如果只是想导出自己库里的最新图谱覆盖种子，在 PG 容器内执行
  `pg_dump -U postgres -d tripstar_kg --data-only --no-owner --no-privileges -f /tmp/kg_data.sql`，
  按 `03-knowledge-seed.sql` 的结构（staging 表 + `ON CONFLICT`）重新包一层即可，
  不要直接整份覆盖，否则会把表结构也带进去和 `02` 打架。

`tripstar_kg` 的库名由 `POSTGRES_DB` 决定（默认 `tripstar_kg`），初始化脚本就执行在这个库上；
换了库名要同步改后端 `app.knowledge.pg.url`。

### 本机 Redis

`local` profile 默认启用本机 Redis，用于邮箱验证码和登录会话撤销。Redis 若设置了
`requirepass`，启动前通过环境变量注入密码；密码不要写进仓库配置：

```powershell
$env:APP_AUTH_REDIS_ENABLED = "true"
$env:APP_REDIS_HOST = "127.0.0.1"
$env:APP_REDIS_PORT = "6380"
$env:APP_REDIS_PASSWORD = "你的本机 Redis 密码"
$env:APP_REDIS_DATABASE = "0"
$env:APP_REDIS_SSL = "false"
$env:APP_REDIS_TIMEOUT = "2s"

mvn -f backend/pom.xml spring-boot:run
```

自动化测试会强制关闭 Redis，继续使用内存实现，因此不依赖开发机上的 Redis 服务。

### 日志、审计与留存

日志会按用途拆分并写入 `LOG_PATH` 指定目录：

- `application.log`：普通运行日志，保留 30 天。
- `security.log`：登录、验证码、账号锁定等安全事件，保留 180 天。
- `audit.log`：RBAC 和业务操作审计，保留 365 天。
- `access.log`：HTTP 方法、路径、状态、耗时和请求 ID，保留 30 天。
- `client-error.log`：已登录浏览器运行时错误，保留 30 天。

文件日志按天和 100 MB 滚动，历史文件自动 gzip 压缩。所有编码器都会对密码、验证码、
Access Token、Refresh Token、Authorization、手机号和邮箱进行脱敏。每个请求包含
`X-Request-Id`，同一请求的应用日志、安全日志和审计记录可以相互关联。

数据库日志默认不自动删除。需要启用留存清理时配置：

```powershell
$env:APP_LOG_RETENTION_ENABLED = "true"
$env:APP_LOG_SECURITY_EVENT_DAYS = "180"
$env:APP_LOG_AUDIT_DAYS = "365"
$env:APP_LOG_TOOL_CALL_DAYS = "180"
$env:APP_LOG_AGENT_TRACE_DAYS = "180"
$env:APP_LOG_RUNTIME_EVENT_DAYS = "90"
```

清理任务每天凌晨分批删除安全事件、业务审计、来源证据、工具调用和智能体轨迹。
智能体轨迹同时写入 `agent-log-data` 卷并按 100 MB 轮转。生产可每小时运行
`scripts/log-snapshot.sh`，把后端文件卷、智能体文件卷和全部容器 stdout 统一归档到
`/opt/travel-planner-log-snapshots`，默认保留 7 天。

## 联调约定

- 前端开发服务器已把 `/api` 代理到 `http://localhost:8080`（见 `frontend/vite.config.ts`），后端监听 8080 即可。
- 后端健康检查：GET /api/v1/health；前端封装在 `frontend/src/api/health.ts`。
- 后端 artifactId 为 `travel-planner-backend`，前端包名为 `travel-planner-frontend`。
- Java 版本：21；包名：com.travelagent.travelplanner。

## 权限模型

- 基础角色为 `USER`、`ADMIN`、`SUPER_ADMIN`，超级管理员可继续创建自定义角色。
- 用户与角色、角色与权限分别存于 `sys_user_role`、`sys_role_permission`；JWT 只负责身份，权限每次按用户 ID 从数据库恢复。
- `users.role` 已由 Flyway V4 删除；`/users/me.role` 仍保留，但改为按 `SUPER_ADMIN > ADMIN > USER` 动态计算主角色。
- `/api/v1/admin/**` 在 URL 级要求 `admin.console.access` 权限码，不再硬编码 ADMIN 角色；具体操作继续用 `@PreAuthorize("hasAuthority('...')")` 校验权限点。
- 超级管理员专属接口同时要求 `ROLE_SUPER_ADMIN` 和 `admin.rbac.manage`。
- 超级管理员可在可视化界面创建、编辑、启用、停用和删除自定义角色；停用或删除后权限立即失效。
- 权限点按 `目录 -> 菜单/页面/按钮/接口` 组织，包含父级、类型、路由和状态字段；新权限会自动授予超级管理员。
- 超级管理员可新增和软删除自定义权限点；删除后权限立即失效但保留审计记录，系统内置权限不可删除。
- 角色权限、用户角色、权限新增删除等授权操作写入 `sys_auth_audit_log`，可在 RBAC 页面“变更记录”中查看。
- 权限支持依赖关系和内置权限包；勾选权限时前端自动补齐前置权限，并提供用户基础、行程操作、后台、审计和权限管理五个快速权限包。
- 支持复制角色资料、权限和成员；权限保存前展示新增/移除预览，新增高风险权限必须二次确认。
- 用户有效授权按权限版本缓存，RBAC 变更后版本号递增并使缓存失效。
- `USER`、`ADMIN`、`SUPER_ADMIN` 是内置角色，禁止停用或删除；超级管理员权限固定为全部权限。
- 部门树保存在 `sys_department`，用户可归属多个部门，首次升级时已有用户统一归入总部。
- 角色支持五种数据范围：全部数据、指定部门、本部门、本部门及下级部门、仅本人。
- 旅行计划保存到 `travel_plan`，写入时记录所有者与主部门；列表查询使用数据范围 SQL 过滤，单条详情和删除再次校验资源归属。
- 越权访问单条资源统一返回 `404 RESOURCE_NOT_FOUND`，避免泄露其他部门或用户是否拥有该资源。

### 本地 RBAC 手动演示

`local` profile 会自动创建两个账号：

| 角色 | 账号 | 密码 |
| --- | --- | --- |
| 普通用户 | `demo` | `APP_DEV_USER_PASSWORD` |
| 管理员 | `admin` | `APP_DEV_ADMIN_PASSWORD` |

先把 `.run-templates/backend-local.run.xml` 复制到 `.run/` 并替换密码占位符，
然后在 IDEA 运行配置中选择“backend: local H2 (edit placeholders)”。原来的
“backend: spring-boot:run”连接的是 MySQL `prod` 环境，不会执行本地演示账号初始化。

启动后访问 `http://127.0.0.1:5174`，用超级管理员登录后从顶部导航点“企业后台”，
会直接进入后台管理台（`/admin/console`）。要单独验证 RBAC 拦截，直接打接口：

```powershell
curl -H "Authorization: Bearer <token>" http://127.0.0.1:8080/api/v1/admin/access-check
```

- 普通账号的 token 返回 403。
- 超级管理员的 token 返回 200，并带上 `SUPER_ADMIN` 角色与 `accessGranted=true`。

（原来那个「权限验证」落地页已经下线，`/admin/access` 保留为跳到 `/admin/console` 的旧地址。）

本地管理员同时拥有 `SUPER_ADMIN`，登录后可从顶部导航进入“权限分配”：

```text
http://127.0.0.1:5174/admin/rbac
```

页面左侧提供“角色控制”“部门控制”“成员授权”“变更记录”四个纵向入口。角色控制可配置功能权限和数据范围，部门控制维护部门树与成员，成员授权可同时维护角色和所属部门。超级管理员角色固定拥有全部权限，避免误操作导致权限管理入口失效；系统同时禁止移除最后一个超级管理员。

如果本机 Redis 未启动，可临时关闭 Redis 验证：

```powershell
$env:APP_AUTH_REDIS_ENABLED = "false"
mvn -f backend/pom.xml spring-boot:run
```

### 人机验证与接口限流

账号相关页面使用自托管 SVG 图形验证码：

- 发送登录或注册邮箱验证码前必须完成人机验证。
- 邮箱验证码登录采用统一提示；未注册邮箱会返回正常发送结果，但不会真实生成或投递验证码，避免账号枚举和邮件滥用。
- 账号密码首次输入错误后，页面立即显示登录验证码；未携带有效验证码的后续请求返回 `428 / code=1010`。
- CAPTCHA 挑战与当前业务请求一起校验，答案提交后立即消费；默认 2 分钟有效，并绑定 IP、User-Agent 和用途。
- 普通接口、认证接口和 CAPTCHA 接口分别做 Redis 原子限流；超限返回 `429 / code=1012`。
- 邮箱验证码额外限制同一客户端每小时最多发送 10 次。

可以通过 `.env.example` 中的 `APP_CAPTCHA_*` 和 `APP_RATE_LIMIT_*` 调整参数。

## 旅行规划智能体

正式生成入口是前端 `/planner`，通过 Java 后端异步调用 `agent_core`。Python 智能体使用 DeepSeek
解析需求，高德补充景点、餐饮、住宿、路径和未来四天天气，Java 后端负责落库、权限、校验和后续管理。
旧的同步生成入口 `/api/v1/trips/plan` 及其专属规则解析、行程编排和指标切面已删除；`/trips` 用于“我的行程”页面，历史计划的查询和删除接口仍保留。

密钥只通过环境变量注入，参考 [`.env.example`](.env.example)，不要提交真实值：

```powershell
$env:DEEPSEEK_API_KEY = "你的密钥"
$env:DEEPSEEK_MODEL = "deepseek-v4-flash"
$env:SPRING_AI_MODEL_CHAT = "deepseek"
$env:AMAP_API_KEY = "你的高德 Web 服务 Key"
$env:APP_AGENT_INTERNAL_TOKEN = "随机内部令牌"

mvn -f backend/pom.xml spring-boot:run
```

请求示例：

```json
{
  "message": "从北京去杭州玩 4 天，2 人，预算 8000，想轻松一点，不吃辣，不要购物"
}
```

前端页面位于 `/planner`（实时智能体规划）和 `/chat`（实时多轮对话）。

## 实时对话（SSE）

实时对话对应需求文档「阶段二：AI 对话」：会话与消息先落库，再通过 SSE 推送助手增量。
入口是 `/chat`，支持多轮上下文、历史消息翻页、断线续传和停止接收。

### 分层与可替换点

```
ConversationController / ChatStreamController
        │
        ▼
ChatService（事务、归属校验、先落库） ──► ChatReplyWorker（异步生成、部分内容落库）
        │                                        │
        ▼                                        ▼
ConversationRepository / ChatMessageRepository   ChatModelRouter ──► ChatModelPort
        │                                                              ├─ SpringAiChatModel（DeepSeek）
        ▼                                                              └─ RuleBasedChatModel（无密钥降级）
MyBatis Mapper（conversations / messages）          ChatStreamHub（内存回放，可换 Redis/STOMP）
```

- `ChatModelPort` 是唯一的模型端口：真实模型、规则降级和后续新增的厂商都只是 `infrastructure`
  实现，用例层不出现 `ChatClient`、HTTP 地址或供应商枚举。
- `ChatModelRouter` 按 `app.chat.providers` 的候选链选择第一个可用实现；换模型只改配置，
  主模型失败且尚未产出内容时会自动降级到 `rule`。
- `ChatStreamHub` 是事件总线端口，当前是单机内存实现（按消息保存带序号的增量缓冲）；
  多实例部署时把它换成 Redis Pub/Sub 或 STOMP 广播即可，`ChatReplyWorker` 和 SSE 接口不用改。
- 提示词、上下文条数/字符预算、标题和摘要长度、超时、心跳、线程池全部在 `app.chat.*`，
  不写死在 Java 代码里。
- 迁移脚本 `V10__realtime_chat.sql` 建立 `conversations`、`messages` 和 `chat.use` / `chat.delete`
  权限。助手消息先插入 `PENDING` 占位，生成中按 `flush-interval-ms` 落部分内容并标记
  `STREAMING`，正常结束 `COMPLETED`，失败 `FAILED` 且保留已生成内容。

### 接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/v1/conversations` | 创建会话，`title` 可省略 |
| GET | `/api/v1/conversations?page=&size=` | 当前用户会话分页 |
| GET | `/api/v1/conversations/{conversationId}` | 会话详情 |
| DELETE | `/api/v1/conversations/{conversationId}` | 软删除本人会话 |
| GET | `/api/v1/conversations/{conversationId}/messages?beforeId=&limit=` | 消息历史，按 id 升序、游标向前翻页 |
| POST | `/api/v1/conversations/{conversationId}/messages` | 发送消息，返回用户消息与助手占位 |
| GET | `/api/v1/conversations/{conversationId}/messages/{messageId}/stream` | 订阅助手回复 SSE |

规划入口（同一板块，B 负责的通道部分）：

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/v1/trips` | 一句话发起规划：建会话 + 落 `trip_requests` 占位，返回 `tripId` 与首帧进度 |
| POST | `/api/v1/trips/{tripId}/messages` | 在规划会话里继续对话，落库后返回助手占位 |
| GET | `/api/v1/trips/{tripId}/stream` | 订阅七段规划进度 SSE（`ready` / `progress` / `done` + 心跳） |

发送消息只负责落库并返回 `{conversation, userMessage, reply}`，`reply.status` 为 `PENDING`；
前端凭 `reply.id` 订阅 SSE。这样即使浏览器提前断开，生成仍会在后台完成并落库，
重新进入会话能直接看到完整回复。

`POST /trips` 只做 B 该做的事：开会话、写请求占位、发布 `TripRequestCreated` 事件，
需求解析属于模块 C，进度快照通过 `PlanningProgressSource` 端口获取。当前实现
`TripRequestProgressSource` 只根据 `trip_requests.parsed_at` 报真实阶段，其余阶段标为
「等待中」；等 C/E 的 `planning_tasks` 就绪，注册一个同接口实现的 Bean 即可替换，
接口与前端都不用改。

进度是**状态快照**而非增量：断线后前端按 `tripId` 重新订阅，服务端立刻推当前快照，
因此不需要 `Last-Event-ID` 回放；前端 3 秒后自动重连，最多 5 次。

### SSE 事件协议

| event | data | 说明 |
| --- | --- | --- |
| `ready` | `{messageId}` | 连接建立，开始回放/推送 |
| `delta` | `{messageId, sequence, content}` | 增量文本，事件 `id` 等于 `sequence` |
| `done` | `ChatMessageResponse` | 生成完成，内容为完整消息 |
| `error` | `{code, message}` | 生成失败，走统一错误码 |

- 浏览器 `EventSource` 不能自定义 `Authorization` 头，前端因此使用 `fetch` +
  `ReadableStream` 读取同一条 SSE 流，Bearer 认证与 401 刷新逻辑复用 `src/api/http.ts`。
- 生产 Nginx 配置已对 `/api/` 关闭 `proxy_buffering` 并放宽 `proxy_read_timeout`，
  否则反向代理会把增量攒到响应结束才下发；见 `frontend/nginx.conf`。
- 断线重连带 `Last-Event-ID: <最后收到的 delta id>`，服务端只回放该序号之后的增量；
  没有可回放缓冲时会回退为读取数据库中的完整消息。
- 连接建立前的参数或归属错误仍返回统一 `ApiResponse`；流建立后的错误走 `error` 事件。
  全局异常处理器显式声明 `application/json`，否则 SSE 客户端的 `Accept` 会让错误响应协商失败。

规划进度流的事件协议（`GET /api/v1/trips/{tripId}/stream`）：

| event | data | 说明 |
| --- | --- | --- |
| `ready` | `{tripId}` | 连接建立 |
| `progress` | `PlanningProgressResponse` | 当前快照，`stage` 对应七段之一，`percent` 0-100 |
| `done` | `PlanningProgressResponse` | 终态（完成或失败） |
| 注释 `: keepalive` | — | 心跳，前端不需要处理 |

### 日志

会话创建/删除、消息落库失败、SSE 断线与重连都会写结构化日志（`event=` + `key=value`，
不记消息正文），异步生成和心跳线程会带上原请求的 `requestId`。事件名、结束原因、
落库失败阶段与排查命令见 [`docs/logging/session-sse-logs.md`](docs/logging/session-sse-logs.md)。

### 配置

| 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `APP_CHAT_PROVIDERS` | `spring-ai,rule` | 模型候选链，按顺序选择可用实现 |
| `DEEPSEEK_API_KEY` + `SPRING_AI_MODEL_CHAT=deepseek` | 空 / `none` | 配置后启用真实大模型；否则走规则降级 |
| `APP_CHAT_CONTEXT_MESSAGES` | `20` | 带入提示词的历史消息条数 |
| `APP_CHAT_CONTEXT_CHAR_BUDGET` | `12000` | 历史消息总字符预算 |
| `APP_CHAT_MAX_CONTENT_CHARS` | `4000` | 单条用户消息最大长度 |
| `APP_CHAT_STREAM_TIMEOUT` | `5m` | SSE 连接超时 |
| `APP_CHAT_HEARTBEAT_INTERVAL` | `15s` | SSE 心跳间隔 |
| `APP_CHAT_PROGRESS_POLL_INTERVAL` | `1s` | 规划进度快照的轮询间隔，有变化才推送 |
| `APP_CHAT_FLUSH_INTERVAL_MS` | `800` | 生成中部分内容落库的最小间隔 |
| `APP_CHAT_RULE_CHUNK_DELAY` | `25ms` | 仅规则降级模式的增量间隔，便于本地看到流式效果，设 `0` 关闭 |
| `APP_CHAT_EXECUTOR_*` | `4/16/200` | 生成线程池核心/最大/队列 |

完整变量见 [`.env.example`](.env.example)。系统提示词在 `application.yml` 的
`app.chat.system-prompt`，支持 `{{today}}` 占位符，改提示词不需要改 Java。

### 本地体验

1. 启动后端（`local` profile 使用 H2；无需 Redis 也能跑对话）。
2. `npm --prefix frontend run dev`，打开 `http://localhost:5174/chat`。
3. 用本地 `demo` 账号登录后新建对话，输入「从成都去云南 5 天，2 个人，预算 8000，休闲一点，不要购物」。
4. 没有配置 DeepSeek 密钥时会显示「本地规则」回复，仍能演示落库、SSE 增量、断线重连和会话切换；
   配置密钥后自动切换为大模型。

「停止接收」只停止当前浏览器的接收，后台生成不会中断，这是为了满足「消息先落库再推送」和
断线恢复；需要真正取消生成时应扩展 `ChatReplyWorker` 的取消语义，而不是在传输层做假删除。

## 用户画像与埋点

行为埋点（点击 / 点赞 / 收藏 / 分享 / 停留时长）写入原始流水，并在同一事务里累加实时特征；
画像按「对象维度」聚合兴趣得分，读取时再按半衰期做时间衰减。

```
POST /api/v1/events                前端采集 SDK 批量上报（单次最多 20 条）
        │
        ▼
user_events（原始流水） ──► user_interest_features（实时特征：计数 + 得分）
        │                              │
        ▼                              ▼
user_profiles（活跃度快照）      GET /api/v1/users/me/profile（画像：标签 + 行为分布）
```

- 权重写在 `UserEventType` 里：点击 1、点赞 3、分享 4、收藏 5；停留按分钟折算
  （`APP_PORTRAIT_DWELL_SCORE_PER_MINUTE`），单次最多折算 10 分钟。
- 得分半衰期默认 14 天（`APP_PORTRAIT_HALF_LIFE_DAYS`），旧行为会自然降权，
  标签排序随最近行为变化。
- 画像有 10 秒本地缓存（`APP_PORTRAIT_CACHE_TTL`），写入事件时主动失效，
  演示时点一下就能看到变化；单节点内存缓存，多实例部署需要换成 Redis。
- 采集端在 `frontend/src/telemetry/track.ts`：内存队列、10 条或 5 秒自动上报、
  `pagehide` / 页面隐藏时强制冲刷；上报失败静默丢弃，不影响业务操作。
- 画像页在 `/portrait`（`PortraitView.vue`），导航由 `auth/navigation.ts` 统一控制，
  需要 `user.profile.read` 权限。

| 接口 | 说明 |
| --- | --- |
| `POST /api/v1/events` | 批量上报行为事件，返回接收条数 |
| `GET /api/v1/users/me/profile` | 当前用户画像：兴趣标签、行为分布、累计与近 7 天事件数 |
| `GET /api/v1/users/me/events?limit=` | 最近行为记录，最多 50 条 |

## 当前已实现接口

本次交付范围明确不包含微信扫码登录，需求基线由 58 个接口缩减为 53 个。A 板块保留账号密码、
邮箱验证码、JWT、用户资料与偏好等 9 个接口；微信扫码 5 个接口作为后续迭代项，不计入当前验收。
以下列表仍以当前后端 Controller 和 OpenAPI 契约为准。

### 认证与用户

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/v1/auth/register` | 邮箱验证码注册 |
| POST | `/api/v1/auth/login` | 账号密码或邮箱验证码登录 |
| POST | `/api/v1/auth/refresh` | 刷新令牌 |
| POST | `/api/v1/auth/logout` | 撤销当前登录会话 |
| POST | `/api/v1/auth/email-code` | 发送 REGISTER、LOGIN 或 UPDATE_PROFILE 验证码 |
| POST | `/api/v1/auth/captcha/challenge` | 获取 SVG 图形验证码 |
| GET | `/api/v1/users/me` | 当前用户资料、角色和权限 |
| PUT | `/api/v1/users/me` | 更新基础资料或安全资料 |
| GET | `/api/v1/users/me/overview` | 本人行程统计、下一段行程和最近行程 |
| POST | `/api/v1/users/me/avatar` | 上传并更新头像，后端统一裁切为 512×512 PNG |
| GET | `/api/v1/users/avatars/{fileName}` | 读取头像文件，文件名不可预测且可公开缓存 |
| GET | `/api/v1/users/me/preferences` | 获取长期旅行偏好 |
| PUT | `/api/v1/users/me/preferences` | 更新长期旅行偏好 |
| GET | `/api/v1/users/me/sessions` | 查询有效登录会话 |
| DELETE | `/api/v1/users/me/sessions/{sessionId}` | 撤销指定登录会话 |
| GET | `/api/v1/users/me/security-log` | 查询最近账号安全事件 |
| GET | `/api/v1/users/me/notification-preferences` | 获取通知偏好 |
| PUT | `/api/v1/users/me/notification-preferences` | 更新通知偏好 |
| GET | `/api/v1/users/me/export` | 导出资料、偏好、通知设置和本人旅行计划 |
| POST | `/api/v1/users/me/deletion` | 验证当前邮箱后注销并脱敏账号 |

账号密码首次输入错误后必须完成人机验证。修改用户名、密码或邮箱时，必须验证当前邮箱；修改邮箱时还必须验证新邮箱。
注册、登录和新密码设置的最短长度统一为 6 位。
头像仅接受 JPEG/PNG，原图限制 2MB；本地默认保存在 `backend/uploads/avatars`，
Docker Compose 使用独立 `avatar-data` volume。
账号注销需要 `UPDATE_PROFILE` 用途的当前邮箱验证码。注销后全部登录会话立即失效，
用户名和邮箱替换为不可登录的脱敏值，昵称、手机号、头像和简介被清空，旅行计划保留但不再关联可识别资料。

### RBAC 管理

| 方法 | 路径 | 权限 |
| --- | --- | --- |
| GET | `/api/v1/admin/rbac/overview` | 超级管理员 |
| POST | `/api/v1/admin/rbac/departments` | 超级管理员 |
| PUT | `/api/v1/admin/rbac/departments/{departmentId}` | 超级管理员 |
| DELETE | `/api/v1/admin/rbac/departments/{departmentId}` | 超级管理员 |
| PUT | `/api/v1/admin/rbac/departments/{departmentId}/members` | 超级管理员 |
| PUT | `/api/v1/admin/rbac/roles/{roleId}/data-scope` | 超级管理员 |
| PUT | `/api/v1/admin/rbac/roles/{roleId}/permissions` | 超级管理员 |
| PUT | `/api/v1/admin/rbac/users/{userId}/roles` | 超级管理员 |
| PUT | `/api/v1/admin/rbac/users/{userId}/departments` | 超级管理员 |
| GET | `/api/v1/admin/rbac/audit` | 超级管理员 |
| GET | `/api/v1/admin/access-check` | `admin.console.access` |

基础角色为 `USER`、`ADMIN`、`SUPER_ADMIN`。超级管理员固定拥有全部权限，系统禁止移除最后一个超级管理员。

### 智能规划与基础接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/trips` | 查询当前数据范围内可见历史计划 |
| GET | `/api/v1/trips/{planId}` | 查询计划详情并校验资源归属 |
| DELETE | `/api/v1/trips/{planId}` | 删除计划并校验资源归属 |
| GET | `/api/v1/health` | 统一业务健康检查 |
| GET | `/actuator/health` | Spring Boot 健康检查 |
| GET | `/api/v1/demo/hello` | 登录态接口自检 |

### 实时对话

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/v1/conversations` | 创建对话会话 |
| GET | `/api/v1/conversations` | 当前用户会话分页 |
| GET | `/api/v1/conversations/{conversationId}` | 会话详情 |
| DELETE | `/api/v1/conversations/{conversationId}` | 软删除本人会话 |
| GET | `/api/v1/conversations/{conversationId}/messages` | 消息历史 |
| POST | `/api/v1/conversations/{conversationId}/messages` | 发送消息并创建助手占位 |
| GET | `/api/v1/conversations/{conversationId}/messages/{messageId}/stream` | SSE 订阅助手回复 |

## 接口契约（前后端唯一可信源）

接口结构只保留一份来源：**后端的 DTO 与 Controller**，经 `docs/openapi.json` 传给前端。

```
backend DTO / Controller  --(springdoc /v3/api-docs)-->  docs/openapi.json  --(npm run gen:api)-->  frontend/src/api/schema.ts
        真源                                                 契约（提交进仓库）                          生成的 TS 类型（不手改）
```

改接口的四步，缺一步 CI 就会红：

```powershell
# 1. 改后端 DTO / Controller
# 2. 重新生成契约
mvn -f backend/pom.xml test -Dopenapi.write=true
# 3. 重新生成前端类型
npm --prefix frontend run gen:api
# 4. 把后端代码 + docs/openapi.json + frontend/src/api/schema.ts 放进同一个提交
```

两道防线：后端 `backend/src/test/java/com/travelagent/travelplanner/OpenApiContractTest.java` 保证
后端实际输出的 OpenAPI 与 `docs/openapi.json` 一致（普通 `mvn test` 就会跑到）；
CI 的前端 job 重新执行 `npm run gen:api` 并比对 `src/api/schema.ts`，保证契约与前端类型一致。
细节见 [docs/README.md](docs/README.md)。

前端引用类型一律 `import type { ApiResponseXxx } from '@/api/schema'`：不要手写接口类型，也不要手改 `schema.ts`。

## 错误码

失败响应与成功响应同构，都是 `ApiResponse`，前端按 `code` 判分支、不解析 `message`。
完整码表与用法见 [docs/error-codes.md](docs/error-codes.md)：业务代码抛
`com.travelagent.travelplanner.common.error.BusinessException`（不依赖任何框架类型），
由 `api/GlobalExceptionHandler` 统一转成响应和 HTTP 状态。

## 各自的规范

| 位置 | 编码 | 校验命令 |
| --- | --- | --- |
| `backend/` | UTF-8、4 空格、JDK 21 | `mvn -f backend/pom.xml -Pquality verify` |
| `frontend/` | UTF-8、2 空格、ESLint + Prettier | `npm --prefix frontend run lint` |
| 前端测试 | Vitest + jsdom | `npm --prefix frontend run test` |

生成信息（脚手架版本、选择的依赖）见根目录 `scaffold.json`，仅作初始结构的追溯，当前代码以本目录为准。

## 开发指南：新增一个模块放哪里

分层约定：前端只通过 `/api` 调后端；后端按 `api → application → domain ← infrastructure` 单向依赖，
外部工具（大模型、机票、酒店、天气、地图）统一收敛在 `infrastructure`，领域层不出现框架注解与 SQL。

### 后端：新增一个业务模块（以「行程生成 itinerary」为例）

| 步骤 | 放哪里 | 写什么 |
| --- | --- | --- |
| 1 | `backend/src/main/java/com/travelagent/travelplanner/itinerary/domain/` | 领域模型：`Itinerary`、`DayPlan` 等实体，以及 `ItineraryRepository` 接口 |
| 2 | `backend/src/main/java/com/travelagent/travelplanner/itinerary/infrastructure/` | 仓储实现与外部适配：MyBatis-Plus Mapper、大模型/机票/酒店/天气客户端 |
| 3 | `backend/src/main/java/com/travelagent/travelplanner/itinerary/application/` | 用例编排：`ItineraryService`，管事务、调领域对象与工具、组装结果 |
| 4 | `backend/src/main/java/com/travelagent/travelplanner/itinerary/api/` | 接口层：`ItineraryController` + 请求/响应 DTO，返回统一 `ApiResponse`，入参加 `@Valid` |
| 5 | `backend/src/main/resources/db/migration/` | 迁移脚本 `V2__itinerary.sql`；**已执行过的脚本只增不改**，也不要手工改库 |
| 6 | `backend/src/test/java/com/travelagent/travelplanner/itinerary/` | 单元测试与 MockMvc 接口测试，和被测类同包 |

需要交给 Spring 管理的类加 `@Service` / `@Component` / `@Mapper` 即可，包路径在启动类扫描范围内，不用改配置。
新增配置项写进 `application.yml`，敏感项用 `${ENV_VAR:默认值}`，生产值走环境变量，不要提交进仓库。

跨模块复用：能被两个以上模块用到的实体或工具，提到 `com/travelagent/travelplanner/common/` 下，不要互相 import 对方的 `infrastructure`。

### 前端：新增一个页面 / 模块

| 步骤 | 放哪里 | 写什么 |
| --- | --- | --- |
| 1 | `frontend/src/api/itinerary.ts` | 接口封装：用 `src/api/http.ts` 的实例，不在页面里直接调 axios、不手拼 URL |
| 2 | `frontend/src/views/ItineraryView.vue` | 页面组件 |
| 3 | `frontend/src/router/index.ts` | 注册路由，页面用懒加载 `() => import('@/views/ItineraryView.vue')` |
| 4 | `frontend/src/components/` | 可复用组件；图表直接复用现成的 `EChartsPanel.vue` |
| 5 | `frontend/src/stores/` | 需要跨页面共享状态时新建 Pinia store（骨架未预置，按需创建） |
| 6 | `frontend/src/__tests__/ItineraryView.spec.ts` | Vitest 用例，`npm run test` 直接跑 |

实时推送（行程生成进度、Agent 执行状态）复用 `frontend/src/realtime/stompClient.ts`，
后端端点是 `/ws`、订阅地址 `/topic/trips/{tripId}`（见 `WebSocketConfig`）。

### 改完自检

```powershell
mvn -f backend/pom.xml -Pquality verify    # 后端：测试 + Checkstyle
npm --prefix frontend run lint:ci          # 前端：ESLint（只检查）
npm --prefix frontend run format:check     # 前端：Prettier（只检查）
npm --prefix frontend run test             # 前端：Vitest
```

改了接口的话，前面还要加「重新生成契约 + 重新生成前端类型」两步（见上一节）。

这几条也跑在 CI 里（`.github/workflows/ci.yml`，本地路径按仓库根目录写即可），
推送和 PR 会自动执行；本地 `npm run lint` 带 `--fix` 会自动改文件，CI 用的是只检查的 `npm run lint:ci`。
