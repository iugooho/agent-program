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

# 后端：启动服务（默认 8080）
mvn -f backend/pom.xml spring-boot:run

# 前端：安装依赖并启动开发服务器（默认 http://localhost:5173）
cd frontend
npm install
npm run dev
```

Windows 下一键启动三个进程（智能体服务最小化窗口，后端在新窗口，前端在当前窗口）：

```powershell
.\scripts\dev.ps1
```

## 智能体服务（agent_core）

`agent_core/` 是一个 LangGraph 多智能体系统：主管调度 → 需求解析 → 并行取数（景点/餐饮/住宿/交通/天气）
→ 行程编排 → 质检复核（P0 问题回炉）→ 锦囊出稿。它既能当终端程序跑（`python main.py`），
也通过 `server.py` 对外提供 HTTP 契约。

| 文件 | 作用 |
| --- | --- |
| `agent_core/app/` | 图、节点、智能体、工具、提示词（引擎本体） |
| `agent_core/server.py` | 对 Java 暴露 `/internal/runs`、`/itinerary`、`/markdown`、`/resume`、`/cancel`、`/events`（SSE） |
| `agent_core/adapter.py` | 把引擎的草稿结构映射成前端要的 `days[].segments` 时间轴 |
| `agent_core/rework.py` | 手动改稿后的确定性重排（按清单重建，重算时间/通行/费用） |

约定几条，改的时候别踩：

- 前端与 Java 只认 `server.py` 的契约，`adapter.py` 改字段就要同步 `frontend/src/features/planner/types.ts`。
- 配置走 `agent_core/.env`（`DEEPSEEK_API_KEY`、`AMAP_API_KEY` 等），`.env` 不入库。
- 高德结果有磁盘缓存（`agent_core/.cache`），重复调试不会重复扣额度。
- 火车票走极速数据（阿里云市场，`JISU_TRAIN_APPCODE` 鉴权，`app/tools/train.py`）：
  配了 AppCode 就用 12306 实时车次、余票与分席别票价，去程和返程各查一次；
  没配、鉴权失败或额度用尽时静默回退到里程估算，不影响出稿。
  接口按次计费，同一「城市|城市|日期」6 小时内走磁盘缓存；换日期调试才会再扣一次。
- 自检：`agent_core\tests\test_smoke.py` 离线跑完，输出 `all smoke tests passed`；
  端到端脚本在 `scripts/`：`e2e_rework.py`（改稿重排）、`check_fill_form.py`（缺信息追问的填空表）、
  `check_travelers_ask.py`（缺人数追问）、`e2e_multi_city.py`（多城连线），都直接打 8100 的内部接口。
- 缺信息时 `intake_agent` 判定 目的地/天数/人数/出发地/预算 五项，`server._questions()` 补成人话问句；
  出发地和预算标记为可留空，续跑时按默认补齐，不会二次追问。
  出发地的默认值由 `app/utils/location.py` 调高德 IP 定位（`/v3/ip`）判定当前城市，定位不到才退回 `.env` 的 `DEFAULT_ORIGIN`。
  对外的 `run.end` 状态沿用旧契约的 `clarify`（内部状态是 `awaiting`），改成 `awaiting` 前端会当终态关流。

## 联调约定

- 前端开发服务器已把 `/api` 代理到 `http://localhost:8080`（见 `frontend/vite.config.ts`），后端监听 8080 即可。
- 后端健康检查：GET /api/v1/health；前端封装在 `frontend/src/api/health.ts`。
- 后端 artifactId 为 `travel-planner-backend`，前端包名为 `travel-planner-frontend`。
- Java 版本：21；包名：com.travelagent.travelplanner。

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
