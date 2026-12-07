# Agent 执行轨迹日志（成员 C）

对应分工表的「Agent 执行轨迹」一行：每一步的 Prompt、耗时、状态、错误摘要、模型降级。
代码范围是 agent 服务（`agent_core`）：埋点只在 `app/agent_logs.py` 一处落盘，
三处调用点分别是 `app/engine.py` 的节点循环、`app/llm.py` 的 `chat_text`、
`server.py` 的 `_work` / `_resume_work` / `_end`。

日志底座（格式、脱敏、留存、采集）由 A 负责；C 只负责事件内容。统一采集落地后，
把 `agent_core.agent.events` 这个 logger 接过去即可，事件名与字段保持不变。

## 1. 为什么埋点位置这么绕

节点在 LangGraph 的执行上下文里跑，节点内部拿不到"当前 run"的事件通道
（ContextVar 跨执行器会静默丢，工具轨迹 `trace_channel.py` 当初就是踩了这个坑）。
所以：

- **模型调用先落缓冲区**：`chat_text` 每次请求调 `agent_logs.llm_call()`，只进本线程的缓冲，
  不立刻打日志；
- **engine 收到节点 update 时补节点名**：`agent_logs.flush_llm(node)` 把刚才这个节点
  期间的模型调用统一打出来，节点归属才准；
- **节点与工具直接打**：`agent.step` / `agent.tool.call` 在 `engine._run` 里发，
  那里本来就有节点名、耗时、状态和工具载荷。

运行上下文（runId / threadId / intent）挂在 `threading.local()` 上。
agent 服务跑在线程池里，LangGraph 的同步执行不换线程，所以"哪个线程在跑哪条 run"是准的；
**改成异步执行器要重新审这一段**。

## 2. 事件一览

每行以 `event=` 开头，后接空格分隔的 `key=value`；带空格的值加双引号。

| event | 级别 | 触发点 | 关键字段 |
| --- | --- | --- | --- |
| `agent.run.start` | INFO | `_work` / `_resume_work` 开跑 | `threadId`、`userRef`、`intent`、`queryChars`、`queryDigest` |
| `agent.llm.call` | INFO / WARN | `chat_text` 每次模型请求（含重试） | `node`、`attempt`、`model`、`temperature`、`maxTokens`、`ms`、`status`、`promptChars`、`promptDigest`、`systemDigest`、`reason` |
| `agent.llm.failed` | ERROR | 三次尝试后放弃，调用方转规则兜底 | `attempts`、`retryable`、`reason` |
| `agent.step` | INFO / WARN / ERROR | `engine._run` 每个节点跑完 | `node`、`round`、`status`、`ms`、`digest`、`outputChars`、`tools`、`reason` |
| `agent.tool.call` | INFO / WARN | 节点返回的每次工具调用 | `node`、`tool`、`round`、`status`、`ms`、`argsChars`、`argsDigest`、`digest`、`reason` |
| `agent.run.end` | INFO / WARN / ERROR | `_end`，与 `run.end` SSE 事件同源 | `status`、`steps`、`ok`、`degraded`、`errors`、`agentMs`、`toolCalls`、`toolErrors`、`revisions`、`durationMs`、`stages`、`reason` |

级别口径：`ok` 打 INFO；`degraded` / `retry` / `empty` / `no_retry` 与工具失败打 WARN；
节点 `error`、`llm.failed`、run `failed` 打 ERROR；run `cancelled` / `awaiting` 打 WARN。

## 3. 字段口径

- `ms`：本条自身的耗时。`agent.step` 的毫秒数来自 engine 的 chunk 间隔
  （上一个节点跑完到这一个跑完），**包含节点内的模型调用与工具时间**，
  所以它一定 ≥ 该节点下面所有 `agent.llm.call` 与 `agent.tool.call` 的 `ms` 之和。
- `durationMs`：整条 run 的墙钟时间，从 run 对象创建算起；从台账重建的旧 run 是近似值。
- `digest`：产物或入参的 sha256 前 16 位。同一份产出重跑应得到同一个 `digest`，
  拿来比对"是不是换了个版本"比截断正文可靠。
- `promptChars`：喂给模型的那段 user 文本的长度（system 单独记 `systemDigest`）。
- `status`（`agent.llm.call`）：`ok` 成功；`retry` 失败但会重试；`empty` 返回空内容后重试；
  `no_retry` 命中不可重试清单（400/401/402/403/404/422、余额不足、鉴权失败）当场放弃。
- `round`：同一节点在一次 run 里被执行的次数（planner 修订、critic 回环会让它 >1）。
- `userRef`：后端传下来的 `userId`，不是姓名或手机号。

## 4. 示例

```text
event=agent.run.start runId=6f3a91c2 threadId=trip-20261207-1 userRef=12 intent=plan queryChars=20 queryDigest=02520b1362b079b3
event=agent.llm.call runId=6f3a91c2 node=intake attempt=1 model=deepseek-chat temperature=0.2 maxTokens=4096 ms=2130 status=ok promptChars=1834 promptDigest=62ad1c3a2a3c760e systemDigest=518b67e652531c5f
event=agent.step runId=6f3a91c2 node=intake round=1 status=ok ms=2410 digest=5a0b1c2d7e4f0a91 outputChars=612 tools=0
event=agent.step runId=6f3a91c2 node=research round=1 status=degraded ms=18320 digest=9d3c7b21aa054e18 outputChars=480 tools=14 reason="2 个城市数据源不完整"
event=agent.tool.call runId=6f3a91c2 node=research tool=amap_search round=1 status=error ms=880 argsChars=18 argsDigest=7d70af21ca8ba79c digest=aa11bb22cc33dd44 reason=CUQPS_HAS_EXCEEDED_THE_LIMIT
event=agent.llm.call runId=6f3a91c2 node=planner attempt=1 model=deepseek-chat temperature=0.2 maxTokens=4096 ms=61200 status=no_retry promptChars=8210 promptDigest=1b7c0f3ad9e24516 systemDigest=518b67e652531c5f reason="Error code: 402 - Insufficient Balance"
event=agent.llm.failed runId=6f3a91c2 node=- attempts=1 retryable=false reason="大模型调用失败（不可重试）：Error code: 402 - Insufficient Balance"
event=agent.step runId=6f3a91c2 node=planner round=1 status=degraded ms=63400 digest=2be82eb080629aa0 outputChars=60 tools=0 reason="模型编排未返回可用排程，改用确定性排程"
event=agent.run.end runId=6f3a91c2 status=completed steps=6 ok=5 degraded=1 errors=0 agentMs=41230 toolCalls=14 toolErrors=1 revisions=1 durationMs=68910 stages=intake,research,planner,critic,finalize
```

## 5. 模型降级怎么判读

降级不是一条日志说了算，按这三步连起来看：

1. `agent.llm.call` 出现 `status=retry` / `empty` / `no_retry`，说明这一次请求没成；
   同一 `node` 下 `attempt=2`、`attempt=3` 就是重试。
2. `agent.llm.failed` 出现，说明三次都用完了，调用方接下来一定走规则兜底。
3. 紧随其后的 `agent.step` 里该节点 `status=degraded`，`reason` 就是降级原因原文
   （例如"模型编排未返回可用排程，改用确定性排程""LLM 解析不可用，需求按规则兜底"）。

三层齐全才算"模型降级"：**只有 `retry` 而最终 `step` 是 `ok` 的，是抖动不是降级**，
不需要人工介入。`agent.llm.failed` 的 `node` 记 `-`（走到那里已经出了节点的调用栈），
靠时间上紧邻的那条 `degraded` step 定位是哪个节点降的。

## 6. 排查命令

日志走 stderr，agent 服务的输出在 `logs/agent-8101.err.log`：

```powershell
# 某条 run 的全部轨迹
Select-String -Path logs\agent-8101.err.log -Pattern 'runId=6f3a91c2'

# 只看降级与失败
Select-String -Path logs\agent-8101.err.log -Pattern 'event=agent.step' |
  Select-String -Pattern 'status=(degraded|error)'

# 模型侧：重试、空内容、放弃
Select-String -Path logs\agent-8101.err.log -Pattern 'event=agent.llm.(call|failed)' |
  Select-String -Pattern 'status=(retry|empty|no_retry)|llm.failed'

# 哪个工具在失败
Select-String -Path logs\agent-8101.err.log -Pattern 'event=agent.tool.call' |
  Select-String -Pattern 'status=error'

# 整条 run 的收口
Select-String -Path logs\agent-8101.err.log -Pattern 'event=agent.run.end'
```

## 7. 不记录什么

- **Prompt 正文与模型输出正文**：只留长度和指纹。用户一句话里就可能有"我妈 70 岁"
  "预算 3000"，属于要脱敏的内容。本地要排查"问得对不对"时设 `APP_AGENT_LOG_PROMPT=1`，
  才多打 Prompt 前 200 字。
- 用户原话：`agent.run.start` 只记 `queryChars` 与 `queryDigest`。
- 工具入参正文：`agent.tool.call` 只记 `argsChars` / `argsDigest`，结果同样只有 `digest`。
  高德 key、内部令牌这类凭证不会进任何一条轨迹行。
- 用户姓名、手机号、邮箱：`userRef` 是后端传下来的数字 userId。

## 8. 开关与接线

| 环境变量 | 默认 | 作用 |
| --- | --- | --- |
| `APP_AGENT_LOG_LEVEL` | `INFO` | 这个 logger 的级别；设 `WARNING` 只留降级/失败 |
| `APP_AGENT_LOG_PROMPT` | 关 | 设 `1` 时 `agent.llm.call` 多带 `promptHead`（前 200 字） |

logger 名固定为 `agent_core.agent.events`，handler 由 `agent_logs._instance()` 自建
（uvicorn 只配了 `uvicorn.*`，root 默认 WARNING 且没有 handler，INFO 会被吞掉）。
A 的统一采集接入后，把这里的 handler 换成采集 handler 即可，字段不用改。

## 9. 已知限制

- 上下文是线程级的：同一进程内并发 run 靠"一个线程跑一条 run"隔离；
  改成异步或在线程池里再切线程，节点归属会串。
- 只在 HTTP 外壳（`server.py` bind 之后）落日志：CLI 和评估脚本不产生轨迹行，
  那两条路用 rich 的 `trace` 打印。
- 日志按行输出、不落库；要按 run 检索历史，等 A 的统一采集/检索能力。
  Java 侧的轨迹表（`agent_run` / 前端"执行轨迹"面板）走的是同源的 SSE 事件，
  两边数字应当一致：`agent.run.end` 的 `steps` 等于 `agent.step` 的行数。
- `agent.step` 的 `ms` 含工具与模型时间，不要把它当"纯计算耗时"用。
