# 日志管理：一个入口、六类视图

企业后台（`/admin/console`）的「日志管理」Tab 把四类日志的查询与两类分析视图收在一个入口下，
按子页切换：概览统计、操作日志、登录日志、运行日志、错误日志、安全审计。
此前「操作日志」「运行日志」是并列的两个顶层 Tab，登录与错误两类则完全没有查询界面，
概览与审计是照着 [技术方案](log-manage.md#9-与日志中心技术方案的对应关系) 补的。

## 1. 六个子页各自读哪张表

| 子页 | 数据来源 | 接口 | 权限点 |
| --- | --- | --- | --- |
| 概览统计 | 四张表 `COUNT` + 按天 | `GET /api/v1/admin/log-overview` | `runtime.log.read` |
| 操作日志 | `admin_audit_log` | `GET /api/v1/admin/audit-logs`（含 `/overview`、`/{id}`、`/export`） | `admin.audit.read` |
| 登录日志 | `auth_security_event` | `GET /api/v1/admin/login-logs` | `runtime.log.read` |
| 运行日志 | `runtime_events` | `GET /api/v1/admin/runtime-events`（含 `/groups`、`/alerts`、`/timeline`、`/runs`） | `runtime.log.read` |
| 错误日志 | `client_errors` | `GET /api/v1/admin/client-errors` | `runtime.log.read` |
| 安全审计 | `auth_security_event` | `GET /api/v1/admin/suspicious-logins` | `runtime.log.read` |

四类日志**不是四份文件**，而是四张结构不同的表承担四种口径：

- **操作日志**记「谁对什么做了什么」，一次管理员写操作一行，成功后异步落 `admin_audit_log`。
- **登录日志**记「账号安全事件」，来源是 `SecurityEventType` 的七个值（登录、登录失败、人机验证失败、
  退出、撤销会话、安全资料变更、账号注销），由 `SecurityEventRepository` 在认证流程里写。
- **运行日志**记「Agent / 工具 / 数据源跑得怎么样」，一个运行事件一行（成功、降级、超时、失败），
  写入方是各业务层，字段见 [`agent-trace-logs.md`](agent-trace-logs.md) 与 [`tool-call-logs.md`](tool-call-logs.md)。
- **错误日志**是**浏览器侧**的运行时错误（`window.onerror` 与 `unhandledrejection` 两类上报到
  `/api/v1/client-errors`），只覆盖登录之后页面里产生的异常；服务端异常去运行日志按 `status=failed` 查。

## 2. 为什么登录和错误要补接口

两张表此前只有「按用户取最近 N 条」的用法，没有后台全量翻页：

- `auth_security_event`：`SecurityEventRepository` 只有给用户自己看的安全事件列表。
- `client_errors`：`ClientErrorMapper` 只有 `insert` 和 `countSince`，注释里写明翻页等做页面时再补。

所以新增 `LogManageController` / `LogManageService` / `LogManageMapper` / `LogManageModels` 四个文件，
只做只读查询，四个动作：`pageLoginLogs`、`pageClientErrors` 与各自 `count`。

## 3. 查询参数与口径

两个接口参数一致：

| 参数 | 说明 |
| --- | --- |
| `eventType` / `kind` | 可选，精确匹配。登录事件类型会转大写；错误类型原样保留（前端只上报 `runtime` / `unhandledrejection`） |
| `keyword` | 可选，模糊匹配。登录匹配账号、IP、描述；错误匹配摘要、路由、脚本地址 |
| `from` / `to` | 可选，ISO 日期时间；`from > to` 直接抛 `PARAM_INVALID`，不做静默交换 |
| `page` / `size` | 默认 1 / 20，`size` 上限 100，越界自动夹取而不是报错 |

时间过滤走 `create_time`（服务端落库时间），不是 `client_time`——浏览器时钟不可信，
排障时以服务端时间对齐其他三类日志。

## 3.1 概览统计的口径

一次 `GET /admin/log-overview` 给齐概览页需要的全部数字，避免前端并发四个接口后各自空转：

| 字段 | 口径 |
| --- | --- |
| `audit` | `admin_audit_log` 总量、今日增量、今日 `status_code >= 400` 的量 |
| `login` | `auth_security_event` 总量、今日增量、今日 `LOGIN_FAILED` + `CAPTCHA_FAILED` 的量 |
| `runtime` | `runtime_events` 总量、今日增量、今日 `failed` + `timeout` 的量（`degraded` 不算异常） |
| `error` | `client_errors` 总量、今日增量；每一行本身就是异常，今日异常量等于今日总量 |
| `trend` | 近七天按天计数，**固定七条、缺数据补 0**，否则柱状图会把第 3 天画到第 5 天旁边 |
| `suspiciousIps` | 等同于下一节的安全审计结果，只取前 20 条 |

按天分组用 `CAST(create_time AS CHAR(10)) AS day_key`，不用 MySQL 的 `DATE_FORMAT`——
测试跑在 H2 上，`DATE_FORMAT` 直接报函数不存在；别名也不能用 `day`，H2 里它是保留字。

## 3.2 安全审计的规则

只落一条规则，和技术方案里写的完全一致：**同一 IP 在窗口内失败类登录事件（`LOGIN_FAILED`、
`CAPTCHA_FAILED`）达到阈值即标记为可疑来源**。窗口默认 1 小时、阈值默认 3 次，页面可切
1 小时 / 24 小时 / 7 天，阈值 2 / 3 / 5 / 10。

实现是 `GROUP BY client_ip` + `HAVING COUNT(*) >= 阈值`，`accounts` 用 `GROUP_CONCAT(DISTINCT username)`
截到 120 字。点行会按 `keyword=IP` 再查一次登录日志，前端按 IP 精确过滤一遍（关键字是模糊匹配，
不返工会把 `10.0.0.8` 和 `10.0.0.88` 混进来）。

局限写在页面上而不是藏着：换 IP 就能绕过，连续输错密码的正常用户也会被标记，因此结论只作提示，
不触发任何自动处置。这是「低成本的第一道筛子」，不是风控体系。

## 4. 前端结构

- `features/admin/LogManagePanel.vue`：子页容器，六子页**懒挂载 + `v-show` 保活**，
  切回来不丢筛选和分页位置。默认落 `overview`。
- `AdminAuditLogsPanel.vue` / `AdminRuntimeLogsPanel.vue`：原样复用，靠 `initial` 透传筛选。
- `AdminLoginLogsPanel.vue` / `AdminErrorLogsPanel.vue`：登录、错误两个台账。错误日志点行展开堆栈，
  另有「看运行失败事件 →」跳到运行子页，补上「前端报错 → 服务端失败」的串联路径。
- `AdminLogOverviewPanel.vue`：四张计数卡片（可点进对应子页）+ 七天趋势柱 + 可疑 IP 摘要。
  柱子用 flex 高度画，没引图表库。
- `AdminSecurityAuditPanel.vue`：规则说明、窗口/阈值切换、可疑 IP 表格与行内明细。

旧链接兼容：`/admin/console?tab=logs` 落操作日志，`?tab=runtime&status=failed` 落运行日志并带上筛选，
`?tab=logmanage&sub=overview|operation|login|runtime|error|audit` 直接指定子页。数据大屏的降级卡片、
智能体调试台的跳转都还在用这几个参数，不能改。

## 5. 已知边界

- 错误日志只有前端上报，服务端 5xx 不在里面；想看服务端失败要用运行日志。
- 四类日志没有做「合并时间线」视图，因为四张表字段差异太大，混排后每一行都要空掉一半列。
- 日志文件本身（`logs/*.log`）不在后台查询范围内，属于服务器侧排障，按 `app.logging.retention` 留存。

## 9. 与日志中心技术方案的对应关系

《TripPlanner 日志中心技术方案》写的三张表（`operation_log` / `error_log` / `login_log`）、
Redis Stream 异步落库和 `trace_id` 全链路，落到当前代码时有几处按实际情况做了替换，答辩被问到要能讲清：

| 方案 | 当前实现 | 原因 |
| --- | --- | --- |
| 三张专用日志表 | 复用 `admin_audit_log`、`auth_security_event`、`runtime_events`、`client_errors` 四张既有表 | 操作日志与运行日志已有写入方和查询接口，另起一套会出现「同一件事记两遍、还都对不上」 |
| 登录表单独建 `login_log` | 用 `auth_security_event` | 登录、失败、验证、撤销会话、注销本来就在一张表里，且带外键能取到账号 |
| 错误表 `error_log` 分 business / system / dependency | 前端错误落 `client_errors`，服务端失败落 `runtime_events` 并按 `status` / `reason_code` 分 | 两类错误来源不同（浏览器 / 服务端），混一表反而不好筛；`reason_code` 已能区分依赖超时与工具报错 |
| Redis Stream 异步 + 降级同步 | 各写入方直接写库（审计日志走异步拦截器） | 当前量级没有跨机日志洪峰，Redis 降级路径的复杂度换不来收益 |
| `trace_id` 三表串联 | `runtime_events` 有 `trace_id`（自增序号）+ `run_id` / `request_id`；审计日志与登录日志无 trace 列 | 跨表全链路要加列并回填，属于下一轮改动；当前全链路走 `/admin/agent-trace` 按 `run_id` 看 |
| 六个页签含「行为分析」 | 概览 / 操作 / 登录 / 运行 / 错误 / 审计；业务统计在数据大屏 | 生成次数、成功率、热门目的地已经由 `/dashboard` 的统计接口承担，重复做一套只会两边数字打架 |
| 按月分区 + 超期归档 | `app.logging.retention` 按天保留 + 定时清理 | MySQL 分区维护成本高于收益，当前数据量下一张表够用 |

