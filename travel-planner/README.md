# travel-planner

旅游规划智能体系统：`backend/`（Java 21 + Spring Boot 3）、`frontend/`（Vue 3 + Vite + TypeScript）、`agent_core/`（Python FastAPI + LangGraph）、`streaming/`（Flink 实时窗口统计作业）。

## 当前界面与体验

全站使用 **Aurora Voyage · 夜航旅行** 视觉：深海青绿底、烟晶玻璃面板、象牙文字、暖金主行动与青绿辅助。首页包括电影感开屏、玻璃搜索栏、三项核心能力卡，以及可自由浏览的「漫游中国」探索区。

- **漫游中国**：8 大地理分区、16 处本地自托管实景景点；可点地图点亮省份、地区标签或景点卡，查看资料卡后选天数与偏好，直接带着上下文问小风。
- **景点检索**：`/search` 是独立检索页，支持关键词、拼音首字母联想（如 `xh`）、城市筛选、纠错建议、分页与「智能匹配」。默认直连 MySQL `sc_national_5a.scenic_spot`（无额外依赖，初始化该 schema 后即可用）；配好 ES + 向量服务后同一入口自动切到 Elasticsearch 增强检索，见 [docs/search-strategy.md](docs/search-strategy.md)。
- **头像工作室**：个人中心点击头像或「更换头像」，可选 8 个本地旅行头像，也可上传 JPG/PNG 并拖动/缩放圆形构图；最终走现有头像上传接口，后端保存 512×512 PNG。
- **全站暗色适配**：用户侧规划器/行程/个人中心与运营侧大屏、企业后台、RBAC、配置、客服、调试、知识图谱、画像、分群、权限验证，以及弹窗、客服和子组件均统一；不要再新增孤立白底卡片。
- **性能**：开屏/首页只保留必要合成层动画；减少大面积持续滤镜、固定背景与高频 Vue 重渲染；所有动效支持 `prefers-reduced-motion`。实测基线与新页面检查单见 [docs/界面与动效规范.md](docs/界面与动效规范.md)。

### 合入最终版 `hbtest` 后的增量

- **后台日志管理**：企业后台新增「日志管理」，包含概览、操作、登录、运行、错误、安全审计六个子页；同一 IP 在窗口内失败登录达到阈值可标记可疑来源。旧 `/admin/logs`、`tab=runtime|logs` 及 `/admin/access` 地址兼容跳转，见 [docs/logging/log-manage.md](docs/logging/log-manage.md)。
- **在线客服**：用户对话与后台接待共享连接三态（连接中/在线/未连接），断线重连后按游标补增量；支持接入、退出接待、结束对话，多实例通过 RabbitMQ `support.events` 广播，开关 `APP_SUPPORT_MQ_ENABLED` 默认关闭时单实例仍用进程内推送。
- **成稿可靠落库**：Agent 在 run 完成后通过 `POST /internal/v1/agent/runs/{runId}/complete` 主动回调 Java，携带 `run_id/trip_id` 并由 `AgentRunItineraryHandler` 幂等写入业务库；与 Java 事件流拉取互为兜底，`V44__itinerary_run_binding.sql` 记录 run 与行程绑定。
- **高德安全密钥**：`AMAP_JS_KEY` 可配套 `AMAP_SECURITY_CODE` 下发给地图，避免 JS API 2.0 水印/白底；真实值只放当地环境，不提交。
- **后台权限按菜单细化**：`V43__admin_permission_granularity.sql` 把粗粒度后台权限拆到菜单/操作，旧的独立权限验证页收口到企业后台，RBAC 管理保留。日志管理读取 `runtime.log.read` 等权限点。
- 以上功能全部采用交付分支的夜航视觉与质量门禁；后端 H2/PostgreSQL、SQLite 未随参照版回退，运行与测试仍按本文的统一 MySQL 8 口径；Elasticsearch/Canal 作为可选增强检索保留（默认关闭，`APP_SEARCH_ES_ENABLED=true` 开启）。

## IDEA 原生一键启动

用 IDEA 打开仓库根目录，选择共享配置 **`TripStar - 启动整套`**，点绿色 Run。它是原生 Compound，包含：

- **`TripStar - 后端 (Java)`**：Spring Boot 配置，主类 `com.travelagent.travelplanner.TravelPlannerApplication`，JDK 21，工作目录 `backend`。
- **`TripStar - 前端 (Vue)`**：IDEA npm 配置，运行 `frontend/package.json` 的 `dev`。
- **`TripStar - 智能体 (Python)`**：IDEA 原生 Python 配置，绑定名为 `TripStar Agent` 的 SDK（主目录为项目 `.venv/Scripts/python.exe`），运行 `uvicorn server:app --host 127.0.0.1 --port 18100`，工作目录 `agent_core`。首次在新电脑使用时，在 IDEA 的 Python Interpreter 中把该 SDK 指向项目虚拟环境；配置通过 `SDK_NAME` 引用，不写死本机路径。

配置在 `.run/` 中版本管理；Stop 使用 IDEA 红色方块。启动前确保 MySQL 8 正在运行、`.env.local` 的数据库账号正确。原生启动地址：

| 服务 | 地址 |
| --- | --- |
| 前端 | `http://localhost:15174` |
| Java 健康检查 | `http://localhost:18080/api/v1/health` |
| 智能体健康检查 | `http://127.0.0.1:18100/healthz` |

Java 主类启动时由 `LocalEnvironment` 读取 `.env.local`；Vite 配置在 Node 侧读取同一文件；Python `app/config.py` 用 `dotenv` 读取同一份根 `.env.local`（存在 `agent_core/.env` 时先加载用于单独覆盖）。进程显式环境变量优先于本地文件。演示账号 `demo` / `admin` 的密码由被忽略的 `.env.local` 中 `APP_DEV_USER_PASSWORD` / `APP_DEV_ADMIN_PASSWORD` 提供。

## 唯一数据库：MySQL 8

**一个 MySQL 实例、三个业务 schema；没有 H2/SQLite/PostgreSQL 运行时替代品；检索默认走 MySQL，可选用 Elasticsearch 增强（`APP_SEARCH_ES_ENABLED=true`）。**

| schema | 归属 | 初始化 | 主要表 |
| --- | --- | --- | --- |
| `travel` | Java 后端全部业务数据 + 知识图谱 + 流指标 | Spring Boot Flyway（通用迁移 + MySQL 专属迁移） | 用户/RBAC/行程/埋点/审核，`kg_node`、`kg_edge`、`kg_run_hit`，`stats_stream_window` |
| `tripstar_agent` | Python 智能体业务记录 | `app/storage/db.py`、`run_store.py`、`memory.py` 幂等建表 | 小写 `itineraries`（智能体自管）、`inquiries`、`routes`、`agent_run`、`user_memory` |
| `sc_national_5a` | 全国 5A 搜索数据 | `db/sc-national-5a/*.sql`（Docker 已合并进 mysql init） | `scenic_spot`，FULLTEXT ngram 与拼音列 |

- 主业务及知识图谱使用 `mysql-connector-j`；`application-local.yml` 与 `application-prod.yml` 都是 MySQL。`travel` 中知识图谱 schema/种子由 `migration-mysql/V40__knowledge_graph_mysql.sql` 建立并装入 1414 节点、2674 边、89 命中，`V41` 建 Flink sink 表。
- 智能体使用 `requirements.txt` 中的 `PyMySQL` + `cryptography`，`APP_AGENT_DB_URL` 指定 `tripstar_agent`，`DB_USERNAME` / `DB_PASSWORD` 与后端共用。配置缺失会在启动时直接报错，没有静默 SQLite/内存数据后端。
- 多轮 LangGraph 会话状态固定使用进程内 `InMemorySaver`，重启后不保留未完成会话；业务记录（行程、咨询、线路、run 台账、记忆）全部写 MySQL。
- 搜索默认走 MySQL：`sc_national_5a` 的 `JdbcTravelSearchFacade` 负责 5A 景区联想/纠错/详情与语义检索（词典意图扩展），主库 `MySqlSearchService` 负责业务景点/酒店全文检索。按上文初始化 `sc_national_5a` 后 `/search` 即可使用，不需要额外配置。
- 可选增强：`APP_SEARCH_ES_ENABLED=true` 时装配 `ElasticsearchSearchFacade`（IK 分词 + 拼音/首字母 + dense_vector kNN 语义），配套 `scripts/reindex-5a-to-es.py`、`scripts/embed-server.py`、`docker/canal-adapter`、`docker/canal-server`，部署与验证见 [docs/search-strategy.md](docs/search-strategy.md) 与 [docs/SEARCH-ES-CANAL.md](docs/SEARCH-ES-CANAL.md)。离线 PG GraphRAG 研究脚本已删除。
- H2 依赖完全移除。Java 自动化测试连接真实 MySQL `travel_test`；测试 JVM 第一次创建 Spring 上下文前重建该 schema（只允许删 `_test` 结尾的库名），迁移测试另建临时 schema 并在用后删除。

新机器准备本机 MySQL：

1. 启动 MySQL 8，创建空 schema：`travel`、`tripstar_agent`、`sc_national_5a`，授权给应用账号。
2. 用 `db/sc-national-5a/01-schema.sql`、`02-data.sql` 初始化搜索库（本地文件按 DB 工具要求选择库；Docker 用已生成的合并脚本）。
3. `.env.local` 配置 `DB_URL`、`APP_AGENT_DB_URL`、`DB_USERNAME`、`DB_PASSWORD`。启动后端自动执行 Flyway，启动智能体会幂等建表。
4. 测试使用同实例 `travel_test` schema，可用同一账号；无需手工建，测试启动会创建。不要给测试账号授予无关业务库的删除权限。

### 换到另一台电脑的 IDEA

启动横幅由 Java 代码动态生成，不在源码里保存电脑名、密码或绝对路径。新电脑按以下顺序准备一次即可得到同样的醒目提示：

1. IDEA 打开仓库根目录并导入两个 Maven 项目。安装 JDK 21、Node 22、Python 3.11+；在 `travel-planner` 下用 `python -m venv .venv` 建项目环境，再安装 `agent_core/requirements-dev.txt`，在 `frontend` 执行 `npm ci`。
2. 在 IDEA 的 Python Interpreter 中注册项目 `.venv/Scripts/python.exe`（Linux/macOS 为 `.venv/bin/python`），名称设为 **`TripStar Agent`**。`.run` 中通过 `SDK_NAME` 引用它，换电脑时只需当地注册一次，不把机器路径写进仓库。
3. 复制 `.env.local.example` 为 `.env.local`，填写 MySQL 数据库密码、随机 JWT/内部令牌和本机演示用户/管理员密码；端口已有默认值。这个文件被 Git 忽略，不会把某台电脑的密码提交给对方。
4. 准备 MySQL 三个 schema，然后运行 `TripStar - 启动整套`。后端控制台会从当地 `.env.local` 读取并显示当台电脑的网址、账号和密码；不会显示其他电脑的密码。密码仅输出到控制台，不写入日志文件，`prod` 模式不打印。

第三方服务（Redis/RabbitMQ/等）按当地环境开关，未安装时本地默认关闭；无需复制原电脑的 `.idea` 或整个虚拟环境。

## Docker：完整课程演示链路

```bash
docker compose up -d --build
```

主 [docker-compose.yml](docker-compose.yml) 默认包含并实际使用：

| 服务 | 宿主机端口 | 作用 |
| --- | --- | --- |
| MySQL 8 | `127.0.0.1:3307` | `travel`、`tripstar_agent`、`sc_national_5a`；首次初始化挂载 `docker/mysql/init/` |
| Redis 7 | `127.0.0.1:6381` | 认证验证码/会话撤销/限流/RBAC 版本、工具与统计缓存；后端 `APP_AUTH_REDIS_ENABLED=true` |
| RabbitMQ 3.12 Management | `5672` / `15672` | 埋点由 `RabbitStatsEventPublisher` 发到 `stats.events`，`StatsEventConsumer` 批量落 `stats_event`，支持确认、熔断兜底、死信重放 |
| Kafka 3.7.1 KRaft | `127.0.0.1:9095` → `kafka:9092` | 后端 `KafkaStatsStreamPublisher` 发布 `travel-stats-events`，与 RabbitMQ 支路并行 |
| Flink 1.19 JobManager/TaskManager | UI `127.0.0.1:8082` | 运行 `streaming` fat jar；真实 Kafka 输入和 MySQL upsert sink |
| `flink-stats-job` | 一次性 | 向会话集群提交作业，成功后退出；按事件类型 10 秒滚动窗口写 `travel.stats_stream_window` |
| backend / agent-core / frontend | `8080` / 内部 `8100` / `5174` | 前后端生产镜像与 Python 服务；agent 直连 MySQL `tripstar_agent`，多轮状态进程内 |

后端 `APP_STATS_STREAM_ENABLED=true` 时每个埋点异步发 Kafka；失败仅计数/熔断，不阻塞主业务。Flink 作业计算字段：`window_start`、`window_end`、`event_type`、`total_count`、`success_count`、`degraded_count`、`distinct_users`、`avg_duration_ms`，主键 `(window_start,event_type)` 幂等更新。RabbitMQ 主链路写 `stats_event`，Flink 支路写窗口表，两者不是互斥实现。

仅起 MySQL 可用 `docker compose -f docker-compose.db.yml up -d`。主栈所有口令仅本地演示用途，部署前用环境变量替换。

## 本机 IDEA 与 Docker 中间件

本机原生启动只需 MySQL 8（IDEA 启动三个应用进程）。若本机未运行 Redis/RabbitMQ/Kafka，保持 `.env.local` 中三个开关为 `false`，核心认证/行程/统计落库仍可用；需要课程展示中间件时启动主 Compose 或用 `.env.local` 指向 Docker 发布的本机端口（Redis `6381`、RabbitMQ `5672`、Kafka `9095`）并打开对应开关。它们不是第二套重复业务实现。

## 构建与测试

```powershell
cd travel-planner
./backend/mvnw.cmd -B -Pquality verify                       # 真实 MySQL 测试 + Checkstyle + 打包
./backend/mvnw.cmd -B -f streaming/pom.xml package           # 构建 Flink fat jar
npm --prefix frontend run lint:ci
npm --prefix frontend run format:check
npm --prefix frontend run test
npm --prefix frontend run build
cd agent_core; ../.venv/Scripts/python.exe -m pytest tests -q
../.venv/Scripts/python.exe -m ruff check app server.py main.py adapter.py events.py rework.py tests scripts
```

后端测试环境可通过 `TEST_DB_URL` 指定 MySQL `_test` schema；默认 `jdbc:mysql://127.0.0.1:3306/travel_test`，从 `.env.local`/环境读取 `DB_USERNAME`、`DB_PASSWORD`。CI 必须提供 MySQL 8 服务。

2026-12-19 交付基线（`hb1.0` 对账合入 `hbtest@d08e443`）：Java **502 passed / 4 skipped**、Checkstyle 0、打包成功；前端 **119 tests passed**、ESLint 0 errors（2 条既有 warning）、Prettier/typecheck/build 通过；Python **372 passed**、Ruff 全通过。性能对比、全站主题、行为埋点与协作硬约束见 [docs/界面与动效规范.md](docs/界面与动效规范.md)、[docs/图片来源.md](docs/图片来源.md) 与仓库根 `AGENTS.md`；期末评分逐项风险见 [docs/答辩评分对照.md](docs/答辩评分对照.md)。

## 接口契约

唯一真源是后端 DTO/Controller：

```text
backend DTO / Controller -> docs/openapi.json -> frontend/src/api/schema.ts
```

改接口后：

```powershell
./backend/mvnw.cmd -B -f backend/pom.xml test -Dopenapi.write=true
npm --prefix frontend run gen:api
```

不要把生成物手改进提交；说明见 [docs/README.md](docs/README.md)。
