# AGENTS.md

> 在本仓库工作的人或 AI，动手前先读这一页，再读目标目录的 `README.md`。
> 这里只放必须遵守的项目约束；系统背景与运行说明见 [README.md](README.md)。

## 1. 仓库边界

- `travel-planner/`：TripStar 旅游规划智能体系统，长期手写的业务代码库。包含 Spring Boot 3 后端、Vue 3 前端、Python FastAPI + LangGraph 智能体、Flink 流统计、Docker 课程演示栈与项目文档。
- `scaffold-cli/`：独立的项目脚手架生成器。它与业务代码库各自演进，改一边不会自动同步另一边。
- 根目录两个 Word 文件是原始需求/技术方案输入，不是可重新生成的运行产物，不要覆盖。
- `travel-planner/` 的 Python 虚拟环境、前端依赖、上传物、日志、缓存和构建产物都只保留在项目内由 `.gitignore` 管理的目录中。

## 2. 工程铁律

1. **不要对 `travel-planner/` 执行 `scaffold.ps1 init --force`。** 它会把业务库的骨架文件回退到模板初始内容，同时保留手写业务模块，造成两边不一致。试模板请用 `--dry-run` 或在 `scaffold-cli/` 下另建临时目录。
2. **改 `scaffold-cli/templates/` 后必须在 `scaffold-cli/` 执行 `./mvnw.cmd -B clean package`**（Linux/macOS 用 `./mvnw`），避免使用 `target/templates` 里的旧模板。
3. **不要手改生成物。** `travel-planner/docs/openapi.json` 与 `travel-planner/frontend/src/api/schema.ts` 由脚本生成，直接修改会被覆盖且 CI 会拦截。
4. **不主动创建 Git commit 或 push**，除非用户在当前任务中明确要求。保留用户已有的暂存改动与未跟踪 WIP，不回退、不覆盖、不顺手格式化无关文件。
5. **禁止把真实密码、私钥、API Key、JWT 密钥或内部令牌写入源码、示例配置、测试、文档、截图说明或 Git。** 本地真实值只放在被忽略的 `.env.local`；示例文件只放占位符。启动横幅按设计只在本机 `local` 控制台显示演示账号，不写入日志文件，不在回复或文档中复述实际值。

## 3. 项目移植准则

**唯一准则：这个项目换到其他电脑都能按清单重建并运行。**

- 必要文件只写项目根内：数据库数据、上传下载物、导出文件、日志、缓存、运行时配置、本地证书、虚拟环境与依赖目录都使用项目内相对路径。不要默认落到系统临时目录、用户主目录、桌面、其它盘符或网络共享。
- 确实只能由外部工具写入项目外的临时文件（例如 Maven、IDE、浏览器自己的缓存）：只作为可清理的临时产物，任务结束删除；若属于项目持续依赖，在项目文档报告并说明替代位置。
- 代码、脚本、配置、注释、README 与交付文档不写死本机用户名、机器名、盘符或绝对目录。Java 资源用 `$PROJECT_DIR$` 等 IDEA 宏或相对路径；Python 路径用 `Path(__file__)`；前端使用 `@/` 与根相对公共资源 `/...`。
- 应用默认端口、数据库 schema 名与协议字段属于项目接口约定，可以写在示例与文档里；本机私有值一律走环境变量。前端本机默认端口是 `15174`，后端 `18080`，智能体 `18100`；Docker 演示端口是前端 `5174`、后端 `8080`、MySQL `3307`、Redis `6381`、Kafka `9095`、Flink UI `8082`。
- 不把运行时或全局工具打进仓库。只保留依赖清单与锁文件：`pom.xml`、`package.json`/lockfile、`requirements.txt`/`requirements-dev.txt`。项目私有 `.venv`、`node_modules`、`target`、`dist` 按清单重建，不提交。
- 新电脑只在当地准备运行时、项目虚拟环境、注册一次 IDEA Python SDK，并复制 `.env.local.example` 为当地 `.env.local`。不要复制其它电脑的 `.idea`、虚拟环境或密钥。
- 改名、移动文件或删除依赖后，必须同步 README、脚本与测试；文档里的链接用仓库相对路径。

## 4. 网络设置约束

- 做项目任务时默认不修改 DNS、IP、路由、代理、VPN/隧道、防火墙、hosts、网卡属性或相关系统服务，不为了下载依赖或调端口改全局网络环境。
- 如果用户明确要求变更网络设置：改前必须先做快照并记录原值；每项改动逐条记录；任务收尾前恢复原状并复验，确认无差异。**未恢复不算完成。**
- 普通外网依赖下载、访问公开 API 或本机端口探活不算网络配置变更。

## 5. 启动与本机环境

- 启动入口是 IDEA 原生 Compound **`TripStar - 启动整套`**，配置文件在 `.run/`；不新增第二套自写启动脚本替代它。
- Python 原生配置通过 `SDK_NAME=TripStar Agent` 引用项目 `.venv`，新电脑需在 IDEA 注册同名解释器。该 SDK 注册属于 IDEA 本机设置，不在仓库内。
- Java 主类 `LocalEnvironment`、Vite 的 Node 配置、Python `app/config.py` 都读取 `travel-planner/.env.local`；真实进程环境变量优先。不存在 `agent_core/.env` 时无需创建。
- 原生启动只需要本机 MySQL 8。Redis、RabbitMQ、Kafka、Flink 通过 Docker 主栈或本机服务按开关启用；没有安装时保持对应开关为 `false`，核心功能仍应可用。
- 验证运行状态看真实端口、健康接口、控制台日志与测试，不能只凭进程启动命令判断。地址：前端 `http://localhost:15174`，后端 `http://localhost:18080/api/v1/health`，智能体 `http://127.0.0.1:18100/healthz`。
- 启动提示由 `LocalStartupGuide` 动态读取当地环境生成；它是产品功能，不要写死某台电脑的账号或密码。

## 6. 后端约束

- Java 21、Spring Boot 3，分层 `api -> application -> domain <- infrastructure`。`domain` 不依赖框架或 SQL；外部服务适配放 `infrastructure`；跨模块通用能力放 `common/`。
- MySQL 8 是唯一业务数据库。Flyway 通用迁移在 `backend/src/main/resources/db/migration/`，MySQL 专属在 `migration-mysql/`；已执行脚本只增不改，编号全局唯一。测试也连接真实 MySQL `_test` schema，不新增 H2/SQLite/PostgreSQL/Elasticsearch 运行时替代。
- 连接池使用 Spring Boot 默认 HikariCP，不在未评估的情况下引入第二套连接池。需要跨实例互斥优先使用数据库条件更新或 Redis 原子操作，关键版本与状态更新要有并发测试。
- 写事务使用 `@Transactional(rollbackFor = Exception.class)`，只读查询使用 `readOnly = true`；外部通知只在提交后触发，事务中失败必须整体回滚。
- 参数校验用 Jakarta Bean Validation；业务失败抛 `BusinessException` 或统一错误码，由 `GlobalExceptionHandler` 转 `ApiResponse`，不把 SQL、堆栈、密钥返回客户端。
- 请求链路按职责使用过滤器/拦截器：请求 ID、编码、认证、内部令牌、限流、幂等防重放、访问日志；不放宽安全边界换开发方便。
- 课程中间件各司其职：Redis 认证/缓存/限流，RabbitMQ 埋点异步落库，Kafka → Flink 窗口指标写 MySQL；不删除真实链路，也不另建重复链路。
- 接口契约唯一真源是后端 DTO 与 Controller：

```text
backend DTO / Controller -> docs/openapi.json -> frontend/src/api/schema.ts
```

改接口后由 `test -Dopenapi.write=true` 刷新契约，再运行 `npm run gen:api`；后端代码、契约与生成类型保持一致。前端只能使用生成类型，不手写同名 DTO。

## 7. 前端与体验约束

- 前端分层：页面与组件只从 `@/api` 调后端，不直接 `axios`、不手拼接口 URL；跨页面状态进 Pinia，复用 `src/api/http.ts`。生成文件 `src/api/schema.ts` 不改。
- **全站视觉是夜航旅行**：首页、登录/注册、消费者工作台与运营后台统一深海青绿、象牙文字、暖金主行动、青绿辅助、烟晶/磨砂玻璃面板。内部页面的主题覆盖集中在 `src/assets/night-voyage.css`，新页面或公共子组件必须同时检查暗色可读性，不得残留白底卡片、白表格行、白弹窗或近白文字叠近白底。
- 实机验收至少覆盖正常态、空状态、加载态、错误态、悬停/选中态、弹窗/浮层与窄屏；发现浅色残留时同时检查子组件、伪元素、Teleport 浮层与内联状态。
- 产品文案中的助手身份是 **小风**，参考 `docs/persona-xiaofeng.md`。不要把开发者角色名、占位昵称或个人口癖写进产品界面；文案应直接面向用户。
- 首页保留夜航开屏、中国旅行地图探索区与 AI 行程入口。地图按 `data/chinaExplorer.ts` 的静态精选数据展示，不恢复旧检索图鉴；`/search` 只是兼容跳转到首页地图区。旧 `SearchView` 与 `api/search.ts` 已下线，后端检索接口仍供规划工具使用。
- 图片等展示资源必须自托管在 `frontend/public/` 下并记录来源，不在运行时依赖外网图床。探索地图图片在 `public/explorer/`，来源见 `docs/图片来源.md`；新增图片保留来源、尺寸与体积记录。
- 头像选择由个人中心 `AvatarPickerDialog` 承担：支持本地 8 个预设与上传照片圆形构图，最终仍走现有 `POST /api/v1/users/me/avatar`，由后端二次校验并保存 512×512 PNG。不要在前端绕过格式、大小与尺寸校验。
- 动效优先 `transform`/`opacity` 合成层；不要给大面积表面加持续动画的 `filter: blur()`、全屏动画噪点或 `background-attachment: fixed`。现有大面板背景模糊约 10–18px，新增前先考虑滚动与低端设备。
- 开屏约 2.3 秒完成，可点击/键盘加速，品牌标识点击重播；所有动效尊重 `prefers-reduced-motion`，且不得锁死页面滚动。关注帧率的改动参考 `travel-planner/perf/README.md` 并用实测帧间隔、长任务、样式重算与布局次数对比，不只凭肉眼判断。
- 非首屏图片使用 `loading="lazy"`、`decoding="async"` 并写明宽高；ECharts 等重组件走懒加载/独立分包，新增依赖前测量主包体积。

## 8. 改完必须自检

| 改动范围 | 必跑检查 |
| --- | --- |
| `travel-planner/backend/` | 在 `travel-planner` 运行 `./backend/mvnw.cmd -B -Pquality verify`（真实 MySQL、测试、Checkstyle、打包） |
| `travel-planner/frontend/` | 在 `travel-planner/frontend` 运行 `npm run lint:ci`、`npm run format:check`、`npm run test`、`npm run build`；视觉改动再实机看桌面与窄屏 |
| `travel-planner/agent_core/` | 在 `agent_core` 用项目 `.venv` 运行 `python -m pytest tests -q` 与 `python -m ruff check ...`；涉及真实智能体再验证 `/healthz` 与关键链路 |
| `travel-planner/streaming/` | `./backend/mvnw.cmd -B -f streaming/pom.xml package`，涉及运行行为再验证 Kafka/Flink/MySQL |
| 接口 DTO / Controller | 刷新 OpenAPI 与前端生成类型，并跑后端、前端检查 |
| `scaffold-cli/` | `cd scaffold-cli` 后 `./mvnw.cmd -B clean verify -Pquality` |
| 仅文档 / Agent 约定 | 检查 Markdown 链接、命令、路径与敏感信息；确认没有把未验证的测试结果写进去 |

最近一次完整验证基线（2026-12-19，`hb1.0` 合入最终版 `hbtest@d08e443` 后）：Java `502` 测试通过、`4` 跳过、Checkstyle `0`；前端 `119` 测试通过、类型/格式/构建通过；Python `372` 测试通过、Ruff 全通过。数字仅作基线，改动后以最新输出为准。

- 合入的最终版能力包括后台「日志管理」六子页、客服多实例广播/连接三态/退出接待、成稿回调业务库兜底、高德 JS 安全密钥、后台权限按菜单细化；新增日志明细由统一夜航主题覆盖，不允许退回浅色面板。
- 作为交付基线的分支是 `hb1.0`。`hbtest` 是最终版参照，不应把交付工作区整份切到 `hbtest` 来代替合并；仅需移植最终版增量时保留本分支已有界面、MySQL-only、事务和文档改动。

## 9. 文档地图

- [README.md](README.md)：项目总览、IDEA/Docker 启动、数据库与中间件、验证入口。
- [travel-planner/README.md](travel-planner/README.md)：业务库环境、换电脑步骤、数据库、Docker 与构建细节。
- [travel-planner/frontend/README.md](travel-planner/frontend/README.md)：前端开发、路由、目录、视觉系统、性能与测试。
- [travel-planner/docs/README.md](travel-planner/docs/README.md)：接口契约、错误码、请求保护、小风人设、界面规范、课程对照与图片来源索引。
- [travel-planner/docs/界面与动效规范.md](travel-planner/docs/界面与动效规范.md)：夜航视觉 token、页面覆盖、地图、开屏、头像与性能守则。
- [travel-planner/docs/课程要求对照.md](travel-planner/docs/课程要求对照.md)：课程 13 项要求的实现与证据。
- [travel-planner/docs/答辩评分对照.md](travel-planner/docs/答辩评分对照.md)：按 2024 级期末答辩评分表逐项核对，明确已实现、部分实现与未实现缺口。
- 各子目录 `backend/README.md`、`agent_core/README.md`、`scaffold-cli/README.md` 说明各自边界；与本页冲突时以用户当轮明确要求为准，其次以本页工程约束为准。
