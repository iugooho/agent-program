# 会话与 SSE 日志（成员 B）

对应分工表的「会话与 SSE 日志」一行：会话创建/删除、消息落库失败、SSE 断线和重连。
代码范围是后端 `chat` 模块（`ChatService`、`ChatReplyWorker`、`ChatStreamController`、
`TripStreamController`），日志实现集中在
`chat/application/ChatLogs.java`，测试在 `chat/application/*LogTest` 与 `chat/api/*ControllerTest`。

日志底座（格式、脱敏、留存）由 A 负责；B 只负责事件内容。等 A 的统一采集落地后，
把 `com.travelagent.travelplanner.chat.events` 这个 logger 接过去即可，事件名与字段保持不变。

## 1. 事件一览

每行以 `event=` 开头，后接空格分隔的 `key=value`；`requestId` 不在正文里重复，
由 logback 模式打在行首（`[requestId=...]`）。

| event | 级别 | 触发点 | 关键字段 |
| --- | --- | --- | --- |
| `chat.session.created` | INFO | `ChatService.createConversation` 落库成功后 | `userId`、`conversationId`、`titleLength` |
| `chat.session.deleted` | INFO | `ChatService.deleteConversation` 软删除成功后 | `userId`、`conversationId` |
| `chat.message.persist_failed` | ERROR | 用户消息/助手占位/流式刷写/完成/失败标记写库失败 | `stage`、`role`、`userId`、`conversationId`、`messageId` |
| `chat.sse.opened` | INFO | 建立助手回复流或规划进度流订阅 | `stream`、`userId`、`conversationId`/`messageId` 或 `tripId`、`afterSequence`、`resumed`、`status`/`stage` |
| `chat.sse.replayed` | INFO | 断线重连时从内存总线补发历史增量 | `messageId`、`afterSequence`、`replayedChunks` |
| `chat.sse.closed` | INFO / WARN | 订阅结束 | `stream`、`reason`、`durationMs`、`sentChunks`/`lastSequence` 或 `sentEvents` |

`chat.sse.closed` 的级别：正常结束（`completed`、`snapshot_completed`）用 INFO，
其余原因用 WARN，方便直接按级别筛异常断线。

## 2. 结束原因（reason）

| reason | 含义 | 排查提示 |
| --- | --- | --- |
| `completed` | `done` 帧已送达 | 正常 |
| `snapshot_completed` | 订阅时回复已经完成，直接补发 `done` | 用户点开了旧消息，正常 |
| `snapshot_failed` | 订阅时回复已经失败，补发 `error`；规划快照读不到也走这里 | 看同一 `messageId` 之前的生成失败日志 |
| `stale` | 消息仍是 `STREAMING`，但内存总线没有对应通道（进程重启或已被清理） | 前端会提示重新发送 |
| `generation_failed` | 生成中失败，`error` 帧已送达 | 看 `ChatReplyWorker` 的失败日志 |
| `client_closed` | 容器报告连接完成，但没送过终止帧，通常是浏览器关页面/切会话 | 配合前端重连日志看 |
| `timeout` | 超过 `app.chat.stream-timeout` | 长回复可调大超时 |
| `error` | 容器报告异步错误 | 看同 requestId 的异常栈 |
| `send_failed` | 写增量/心跳抛 `IOException` 或 `IllegalStateException` | 浏览器已断开，或 Nginx 提前关连接 |

## 3. 消息落库失败（stage）

| stage | 含义 |
| --- | --- |
| `insert_user_message` | 用户消息插入失败，整个 `sendMessage` 事务回滚 |
| `insert_reply_placeholder` | 助手占位插入失败，用户消息随事务回滚 |
| `mark_streaming` | 生成线程把 `PENDING` 原子切到 `STREAMING` 失败 |
| `flush_content` | 流式过程中定时刷写部分内容失败 |
| `complete_reply` | 生成完成、写最终内容失败 |
| `fail_reply` | 标记失败状态本身也写不进去（数据库不可用时常见） |

这些日志带异常堆栈，但不带消息正文；`messageId=-` 表示消息还没插入成功。

## 4. 示例

```text
event=chat.session.created userId=12 conversationId=34 titleLength=18
event=chat.sse.opened stream=chat userId=12 conversationId=34 messageId=56 afterSequence=0 resumed=false status=STREAMING
event=chat.sse.replayed stream=chat userId=12 conversationId=34 messageId=56 afterSequence=17 replayedChunks=8
event=chat.sse.closed stream=chat userId=12 conversationId=34 messageId=56 reason=completed durationMs=18342 sentChunks=25 lastSequence=25
event=chat.sse.opened stream=progress userId=12 tripId=78 stage=TRANSPORT status=RUNNING
event=chat.sse.closed stream=progress userId=12 tripId=78 reason=client_closed durationMs=5200 sentEvents=4
event=chat.message.persist_failed stage=complete_reply role=ASSISTANT userId=12 conversationId=34 messageId=56
```

## 5. 断线与重连怎么判定

- 助手回复流：`afterSequence > 0`（带 `Last-Event-ID` 或 `?after=`）或消息已经是
  `STREAMING`，都记为 `resumed=true`；`chat.sse.replayed` 的 `replayedChunks`
  是这次实际补上的增量条数，为 0 说明内存缓冲已过期，前端要回退读数据库。
- 规划进度流是状态快照，没有 `Last-Event-ID`；断线后前端按 `tripId` 重新订阅，
  日志里表现为一次新的 `chat.sse.opened stream=progress`，带上当时的 `stage`。
- 服务端不会立刻知道浏览器断开：要等下一次写增量或心跳失败（最长约一个心跳间隔，
  默认 15s），或者容器回调 `onCompletion`/`onError`。所以 `durationMs` 会比用户
  实际停留时间略长，属于预期。

## 6. 排查命令

日志默认输出到控制台（Docker 下是 `docker logs`），按事件和主键 grep 即可：

```powershell
# 某次会话的全部事件
docker logs travel-backend | Select-String 'conversationId=34'

# 所有异常断线
docker logs travel-backend | Select-String 'event=chat.sse.closed' |
  Select-String 'reason=(client_closed|timeout|error|send_failed)'

# 落库失败
docker logs travel-backend | Select-String 'event=chat.message.persist_failed'
```

## 7. 不记录什么

- 消息正文、会话标题文本、模型生成内容、失败提示原文：只记 `titleLength`、主键和状态。
- Token、Cookie、邮箱、手机号等凭证与个人信息。
- 心跳本身不写日志，避免长连接把日志刷爆。

## 8. 已知限制

- 事件总线是单机内存版（`InMemoryChatStreamHub`），多实例部署时换实例就续不上，
  日志里会表现为 `stale` 或 `replayedChunks=0`。
- 浏览器侧的重连次数、退避间隔由前端 `src/api/chat.ts` 与 `src/stores/chat.ts` 控制，
  服务端只能看到每次重连产生的新订阅。
- 日志是按行输出、没有落库；需要按会话检索历史日志时，等 A 的统一采集/检索能力。
