# 外部工具调用记录日志（成员 D）

对应分工表的「外部工具调用记录」一行：**工具名称、参数摘要、耗时、降级、来源证据**。
代码范围是后端的 `tool` 包：埋点在 `tool/application/ToolInvocationService` 一处落库、一处打日志，
没有第二个写入口。

日志底座（格式、脱敏、留存、采集）由 A 负责；D 只负责事件内容。格式照 C 的
[`agent-trace-logs.md`](agent-trace-logs.md) 对齐，A 的统一采集接入后把 handler 换过去即可，字段不用改。

## 1. 与 C 的 `agent.tool.call` 是什么关系

同一个动作的上下游两段，不是重复：

| | C 的 `agent.tool.call` | D 的 `event=tool.call` |
| --- | --- | --- |
| 进程 | Python agent 服务（`agent_core`） | Java 后端 |
| 触发 | LangGraph 节点返回的每次工具调用 | 走 `ToolInvocationService.invoke` |
| 落点 | 日志行（`logs/agent-8101.err.log`） | 日志行 + `tool_calls` / `source_evidences` 两张表 |
| 覆盖范围 | agent 内部调的工具，含 never 到 Java 的 | 所有经过 Java 工具层的调用，含 HTTP 直调 |

一次「用户在对话里问天气」会同时产生两行：C 的打在 agent 日志，D 的打在后端日志。
两边的 `tool` 名一致（都来自 `ToolNames`），可以直接对账。

## 2. 事件一览

只有**一个**事件，因为工具调用是原子的：一次 `invoke` 一次日志。

```
event=tool.call tool=<工具名> status=<状态> costMs=<耗时> degraded=<true|false>
    userRef=<用户主键> rowId=<tool_calls 主键> argsChars=<入参长度>
    argsDigest=<sha256 前 16 位> requestId=<请求 ID>
```

| 字段 | 来源 | 口径 |
| --- | --- | --- |
| `tool` | `ToolInvocationContext.toolName()` | 与 `TravelTool#name()` 一致，即 `ToolNames` 的 8 个常量值 |
| `status` | `statusOf(result, costMs)` | `SUCCESS` / `FAILED` / `TIMEOUT`，与 `tool_calls.status` 同一份判定 |
| `costMs` | `System.nanoTime()` 差值 | 含工具内部网络与计算时间，是工具自己的耗时，不含数据库写入 |
| `degraded` | `result.isDegraded()` | 与 `tool_calls.degraded` 同源 |
| `userRef` | `context.userId()` | 数字主键，不是姓名或手机号 |
| `rowId` | `context.toolCallId()` | `tool_calls.id`，落库成功后回填；写入失败时为 `-` |
| `argsChars` | `requestParam.length()` | 入参 JSON 的字符数 |
| `argsDigest` | sha256 前 16 位 | 与 C 的 `_digest` 算法逐位一致，便于跨语言对账 |
| `requestId` | `RequestContext.currentRequestId()` | A 的 `RequestIdFilter` 写进 MDC 的值，无请求上下文时为 `-` |

## 3. 级别口径

照 C 的规范：

- `status=SUCCESS` 且 `degraded=false` → **INFO**
- 其余（降级、失败、超时）→ **WARN**

判定代码在 `ToolInvocationService.logInvocation`：

```java
if ("SUCCESS".equals(status) && !degraded) {
    log.info(line);
} else {
    log.warn(line);
}
```

所以「一次调用降级但有兜底数据」记 `status=SUCCESS` + `degraded=true` → WARN。
库里同名两列也允许这种组合（`statusOf` 的判据是 `data` 是否为 null，不是 `costMs`）。

## 4. 为什么不记入参正文

`argsChars` + `argsDigest` 代替正文，和 C 的做法一致。理由有两条：

1. **脱敏**：入参里有 `city`、`dates`，将来若有 DTO 带手机号或支付信息，
   正文落日志就收不回来了。
2. **体积**：`GetRouteMatrixTool` 一次能收 25 个坐标点，序列化后几 KB，日志会被撑爆。

完整入参在 `tool_calls.request_param`（JSON 列）里，供审计与来源追溯查询，不进日志文件。
两边靠 `rowId` 关联：拿到 `rowId` 就能 `SELECT request_param FROM tool_calls WHERE id=?`。

## 5. requestId 怎么串起来

A 的 `RequestIdFilter`（`config/RequestIdFilter.java:41`）为每个 HTTP 请求：
写 MDC → 回写响应头 `X-Request-Id` → 请求结束清理。

D 在 `persist` 里多存一列：

```java
String requestId = RequestContext.currentRequestId();
params.put("requestId", requestId);
```

对应迁移 `V35__tool_call_request_id.sql`：

```sql
ALTER TABLE tool_calls ADD COLUMN request_id VARCHAR(64) NULL;
CREATE INDEX idx_tool_calls_request ON tool_calls (request_id);
```

允许为空：工具可能由定时任务或智能体内部触发，没有 HTTP 上下文。

## 6. 排查命令

后端日志走 stdout（`logback.xml` 只配了 ConsoleAppender），输出在启动它的终端或重定向文件里：

```powershell
# 某个 requestId 的全部工具调用
Select-String -Path logs\backend.log -Pattern 'event=tool.call' |
  Select-String -Pattern 'requestId=6f3a91c2-1b3d-4c5e-8a91-2d3f1e0a9b7c'

# 只看降级与失败
Select-String -Path logs\backend.log -Pattern 'event=tool.call' |
  Select-String -Pattern 'degraded=true|status=(FAILED|TIMEOUT)'

# 哪个工具在慢
Select-String -Path logs\backend.log -Pattern 'event=tool.call' |
  Select-String -Pattern 'costMs=[1-9]\d{3,}'

# 某一行记录的全部轨迹（先拿 rowId）
Select-String -Path logs\backend.log -Pattern 'rowId=43'
```

数据库侧对同一批调用：

```sql
-- 按 requestId 查全部调用
SELECT id, tool_name, status, cost_ms, degraded, degrade_reason, create_time
FROM tool_calls
WHERE request_id = '6f3a91c2-1b3d-4c5e-8a91-2d3f1e0a9b7c'
ORDER BY id;

-- 慢调用排行
SELECT tool_name, COUNT(*) AS n, AVG(cost_ms) AS avg_ms, MAX(cost_ms) AS max_ms
FROM tool_calls
GROUP BY tool_name
ORDER BY avg_ms DESC;

-- 降级率
SELECT tool_name,
       SUM(degraded) AS degraded_n,
       COUNT(*) AS total,
       ROUND(SUM(degraded) / COUNT(*) * 100, 1) AS degraded_pct
FROM tool_calls
GROUP BY tool_name;
```

## 7. 一次完整例子

用户在前端点了「去这里」，触发 `POST /api/v1/tools/attractions/search`：

```text
# 后端日志（A 的 logback pattern 已带 requestId）
2026-12-07 14:22:10.845 INFO  [http-nio-8080-exec-3] [requestId=6f3a91c2-1b3d-4c5e-8a91-2d3f1e0a9b7c] c.t.t.tool.application.ToolInvocationService - event=tool.call tool=search_attractions status=SUCCESS costMs=6 degraded=false userRef=1 rowId=67 argsChars=88 argsDigest=3a7f9b21cc4e8d05 requestId=6f3a91c2-1b3d-4c5e-8a91-2d3f1e0a9b7c
```

对应数据库：

```sql
SELECT id, user_id, tool_name, status, cost_ms, degraded, request_id
FROM tool_calls WHERE id = 67;
-- 67 | 1 | search_attractions | SUCCESS | 6 | 0 | 6f3a91c2-1b3d-4c5e-8a91-2d3f1e0a9b7c
```

来源证据在 `source_evidences`：

```sql
SELECT id, ref_type, ref_id, source_name, query_time, expires_at
FROM source_evidences WHERE tool_call_id = 67;
-- 71 | tool_call | 67 | 全国5A级景区库 | 2026-12-07 14:22:10.845 | 2026-12-07 15:22:10.845
```

如果这次调用被行程生成引用（`POST /api/v1/trips/plan` 之后），还会多一条
`ref_type='travel_plan'` 的镜像证据，由 `relinkCallsToTrip` 写入。

## 8. 不记录什么

- **入参正文与响应正文**：日志里只有 `argsChars` / `argsDigest`；正文在数据库。
  需要排查「问得对不对」时直接查库，不要改日志。
- **凭证**：高德 key、内部令牌、JWT 都不会进日志。`ToolInvocationContext` 只有
  `userId` / `toolName` / `conversationId` / `messageId` / `toolCallId`，没有 token 字段。
- **用户姓名、手机号、邮箱**：`userRef` 是数字主键。

## 9. 开关与接线

| 环境变量 | 默认 | 作用 |
| --- | --- | --- |
| `logging.level.com.travelagent.travelplanner.tool` | `INFO` | 设 `WARN` 只留降级与失败；设 `DEBUG` 会额外看到工具内部的 SQL 与回落路径 |

logger 名是 `com.travelagent.travelplanner.tool.application.ToolInvocationService`，
走 `logback.xml` 的 root CONSOLE appender。A 的统一采集接入后把 appender 换掉即可。

## 10. 已知限制

- **只覆盖经过 `ToolInvocationService` 的调用**。agent_core 侧直接调高德、和风的
  （`amap_search` 之类）只有 C 的 `agent.tool.call`，D 这边看不见。
- **落库失败时日志仍会打**，但 `rowId` 是 `-`。这是刻意的：
  「审计记录写失败」不能连累业务返回，也不能让这个事实从日志里消失。
- **`costMs` 是工具自身耗时**，不含 `persist` 的数据库写入时间。要算端到端耗时看
  HTTP 访问日志（A 负责）。
- **不按 line 落文件**：`logback.xml` 只有 ConsoleAppender，没配 `RollingFileAppender`。
  要落文件得由 A 的底座统一加，D 不自己配。
