# docs

本目录存放前后端共享的接口契约。

## openapi.json

`openapi.json` 是**自动生成**的接口契约，不是手写文件，也是前后端唯一的可信源：

```
backend DTO / Controller  --(springdoc /v3/api-docs)-->  docs/openapi.json  --(npm run gen:api)-->  frontend/src/api/schema.ts
        真源                                                 契约（提交进仓库）                          生成的 TS 类型（不手改）
```

- 真源是后端的 DTO 与 Controller，由 springdoc 扫描成 `/v3/api-docs`。
- `backend/src/test/java/com/travelagent/travelplanner/OpenApiContractTest.java` 负责把契约固化进仓库：
  默认把后端实际输出与 `openapi.json` 比对，加 `-Dopenapi.write=true` 则写回本文件。
- 前端 `frontend/scripts/gen-api-types.mjs` 读取本文件生成 `src/api/schema.ts` 里的 TypeScript 类型，
  只依赖 Node 内置模块，不需要装任何依赖。

## 改接口的完整流程

```powershell
# 1. 改后端 DTO / Controller（真源）
# 2. 让契约测试把最新结构写进 docs/openapi.json
mvn -f backend/pom.xml test -Dopenapi.write=true

# 3. 前端重新生成类型
npm --prefix frontend run gen:api

# 4. 本地自检
mvn -f backend/pom.xml -Pquality verify
npm --prefix frontend run lint:ci
npm --prefix frontend run build
```

第 4 步通过后，把「后端代码 + `docs/openapi.json` + `frontend/src/api/schema.ts`」放进**同一个提交**。

## 两道防线

- `OpenApiContractTest`：后端实际输出的 OpenAPI 与已提交的契约不一致就失败，普通 `mvn test` 就会跑到，
  报错信息里带合约路径。所以「改了后端接口忘了更新契约」在同一个 PR 内就会被拦下。
- CI 前端 job：重新执行 `npm run gen:api` 后比对 `src/api/schema.ts`，与契约对不上就失败，
  覆盖「契约更新了但前端类型忘了生成」。

## 注意

- `openapi.json` 与 `frontend/src/api/schema.ts` 都不要手改，下次生成会覆盖。
- 契约里出现非预期的差异（字段改名、必填性变化）说明后端 DTO 被改了，先确认这是有意为之再提交。
- 当前契约已覆盖认证、人机验证、用户资料、长期偏好、RBAC、旅行规划和健康检查；
  新增接口后 schema 会自动变多，前端同步 `npm run gen:api` 即可。

## 当前接口分组

| 分组 | 当前接口 |
| --- | --- |
| 认证 | 注册、登录、刷新、退出、邮箱验证码、CAPTCHA challenge |
| 用户 | 当前用户信息、更新资料、读取和更新长期偏好 |
| RBAC | 权限配置总览、角色生命周期、权限树、权限包、部门树、数据范围、用户角色与部门分配、授权审计、后台入口校验 |
| 旅行 | 同步生成旅行计划、数据范围列表、计划详情、计划删除 |
| 基础 | 健康检查、demo 登录态自检 |

本次交付明确不包含微信扫码登录，目标接口数由 58 个缩减为 53 个；微信扫码 5 个接口作为后续
迭代项。当前已实现集合仍以 `openapi.json` 的 `paths` 为准，范围决策见 `delivery-scope.md`。
请求 ID、幂等、防重放和指标端点配置见 `request-protection.md`。

## 运行日志

会话与 SSE 的结构化日志（事件名、字段、断线/重连判定与排查命令）见
[`logging/session-sse-logs.md`](logging/session-sse-logs.md)。

Agent、工具和外部数据源的统一运行事件写入 `runtime_events`，后台入口是
`/admin/console?tab=runtime`。页面支持按用户、行程、runId、工具、Agent、原因码、
状态和时间窗筛选；同一工具、同一原因在 15 分钟内重复异常至少 3 次时，会在页面顶部
形成运行告警。运行事件默认保留 90 天，可通过 `APP_LOG_RUNTIME_EVENT_DAYS` 调整。

后台的「日志管理」把操作、登录、运行、错误四类日志收在一个入口下，并在其上补了「概览统计」与
「安全审计」（同 IP 一小时内登录失败 ≥3 次标记可疑）：四张表、两套权限点、参数口径、
按天统计的 SQL 兼容坑与旧链接兼容，见 [`logging/log-manage.md`](logging/log-manage.md)。
