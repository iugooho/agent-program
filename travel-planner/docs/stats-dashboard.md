# 数据大屏（后台统计模块）

对应分工方案里 11-10 那条要求：「梳理组内项目有没有涉及单一商品抢购，如果有就用 Redis + 消息队列做相关功能，如果没有就做数据大屏」。

结论：本项目是旅游行程规划，没有商品、没有库存、没有下单支付，因此走**数据大屏**分支。这个分支正好落在 F（企业后台与交付）名下。

## 一、链路

```
业务模块（行程生成 / 导出 / 工具调用）
        │  StatsEventRecorder
        ▼
   StatsEventPublisher ──(app.stats.mq.enabled=true)──► RabbitMQ  stats.events
        │                                                    │
        └── 队列不可用时直接落库 ◄──── StatsEventConsumer ◄────┘
                                  │
                                  ▼
                        stats_event（唯一事实来源）
                                  │
        ┌─────────────────────────┴──────────────────────────┐
        │ 历史日期                                            │ 今天
        ▼                                                    ▼
StatsAggregator（定时任务 + Redis 锁，先删后插）      StatsAggregator.compute(today) 现算
        ▼                                                    ▼
stats_daily / stats_dim（按天预聚合）              StatsService（2 秒短缓存挡并发）
        │                                                    │
        │                                    StatsRealtimePublisher（每 2 秒）
        │                                                    ▼
        │                                   WebSocket /topic/stats/realtime
        ▼                                                    ▼
GET /api/v1/admin/stats/*（趋势、历史）                前端 DashboardView 大屏
```

两句话概括：**今天的数字现算，走 2 秒短缓存 + WebSocket 推给大屏；历史日期读预聚合表，一次查询出全量趋势**。

为什么历史不能也现算：趋势要的是「近 N 天」，如果每天都扫一遍 `stats_event`，日期一多就是全表扫描，首屏必然超 1 秒。预聚合表一天一行，读 7 行、30 行都是毫秒级。

### 实时是怎么做到的

| 环节 | 做法 | 效果 |
| --- | --- | --- |
| 写入 | 埋点直接落 `stats_event`（不开队列时同步插入） | 事件产生即刻可查 |
| 今天的读 | `StatsService.overview / rank / stepPerf` 调 `StatsAggregator.compute(today)` 现算，结果写 2 秒缓存 | 任意时刻读到的都是当天最新，且高并发下也只算一次/2 秒 |
| 推送 | `StatsRealtimePublisher` 每 2 秒把一帧 `{ts, overview, steps}` 推到 `/topic/stats/realtime` | 大屏不用刷新，数字自己跳 |
| 前端 | `src/realtime/statsRealtime.ts` 建 STOMP 连接并订阅；收到帧就替换 KPI、热门目的地、环节耗时，趋势最后一点同步更新 | 视觉上是「实时」，无轮询延迟 |
| 兜底 | 前端同时保留 10 秒一次的 REST 轮询，并且只在收不到推送时显示「轮询兜底」徽标 | WebSocket 断了也不会停在旧数据 |

推送帧的字段名和 `/overview`、`/agent-perf` 完全一致，前端同一套解析逻辑能同时吃接口和推送两个来源，不会出现「刷新有数、推送没数」。

STOMP 握手在演示环境放行（`SecurityConfig` 里 `"/ws"` 加入 `permitAll`）：浏览器 WebSocket 带不了 `Authorization` 头，而大屏数据是只读汇总、不含个人信息。上线前应换成握手阶段校验 JWT 或在 URL 上带一次性 ticket，这一点在 `WebSocketConfig` 类注释里也写了。

### 埋点来源（两个切面，都不改业务类的构造参数）

| 切面 | 切谁 | 记什么 |
| --- | --- | --- |
| `TripPlanMetricsAspect` | `TravelAgentService.plan(..)` | 成功记 `TRIP_GENERATED`（带目的地与总耗时）；失败记 `TOOL_CALLED / success=false`，大屏能看到失败率 |
| `AgentStepMetricsAspect` | `RequirementModel.extract` / `RuleBasedRequirementParser.parse` / `TravelDataGateway.collect` / `ItineraryComposer.compose` / `ItineraryValidator.validate*` | 每个环节记一条 `AGENT_STEP`，`agent-perf` 接口按环节名分组算次数与平均耗时 |

之所以用切面而不是直接在 `TravelAgentService` 里注入记录器：它被 `TravelAgentServiceTest` 手工 `new` 出来，改构造参数会让既有测试编译不过。切面在旁边计时，业务代码一行不动。

切面按**方法名**映射中文环节名，不按类名：`DeepSeekRequirementModel.extract` 和 `RuleBasedRequirementParser.parse` 是接口的不同实现，按类名映射会出现「DeepSeekRequirementModel」这种原始类名混进大屏。当前映射：`extract→需求解析`、`parse→规则解析`、`collect→数据查询`、`compose→行程编排`、`validateRequest→请求校验`、`validateItinerary→结果校验`。

## 二、表

| 表 | 作用 |
| --- | --- |
| `stats_daily` | 按天的 uv / 新增 / 会话 / 行程 / 导出 / 平均耗时 / 工具成功率 / 降级数 / 转化率 |
| `stats_dim` | 按天的维度快照：`CITY`（热门目的地）、`EXPORT_TYPE`（导出格式）、`STEP`（智能体环节耗时） |
| `stats_event` | 埋点原始事件，聚合任务的唯一输入 |

迁移脚本：`backend/src/main/resources/db/migration/V4__stats_dashboard.sql`（只新增，不改已执行的 V1–V3）。

## 三、接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/admin/stats/overview` | 当天核心指标 + 热门目的地 |
| GET | `/api/v1/admin/stats/trend?days=7` | 近 N 天趋势（缺失日期补 0） |
| GET | `/api/v1/admin/stats/top?dim=CITY&limit=10` | 榜单，`dim` 支持 `CITY` / `EXPORT_TYPE` |
| GET | `/api/v1/admin/stats/agent-perf?limit=10` | 智能体环节次数与平均耗时 |
| POST | `/api/v1/admin/stats/aggregate?date=2026-11-15` | 手动补算某天写入预聚合表，答辩前用来补历史 |
| WS | `/ws` 订阅 `/topic/stats/realtime` | 每 2 秒推一帧今日快照：`{ts, overview, steps}` |

前 5 个 REST 接口要求 `ADMIN` / `SUPER_ADMIN` 角色 + 权限点 `admin.console.access`；`/ws` 握手在演示环境放行（原因见上一节）。

## 四、配置

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `APP_STATS_REALTIME_CACHE_TTL` | `2s` | 当天实时结果的短缓存，挡住并发又不至于看着像旧的 |
| `APP_STATS_REALTIME_ENABLED` | `true` | 是否开启 WebSocket 推送 |
| `APP_STATS_REALTIME_INTERVAL_MS` | `2000` | 推送间隔（毫秒） |
| `APP_STATS_CACHE_TTL` | `60s` | 通用缓存有效期 |
| `APP_STATS_LOCK_TTL` | `5m` | 聚合锁有效期，多实例只有一把锁能算 |
| `APP_STATS_RANK_LIMIT` | `10` | 榜单条数上限 |
| `APP_STATS_AGGREGATION_INTERVAL` | `300000` | 聚合间隔（毫秒） |
| `APP_STATS_AGGREGATION_INITIAL_DELAY` | `60000` | 启动后首次聚合延迟，避免和测试抢资源 |
| `APP_STATS_MQ_ENABLED` | `false` | 是否走 RabbitMQ；关闭时埋点直接落库 |
| `APP_RABBITMQ_HOST/PORT/USERNAME/PASSWORD` | `127.0.0.1:5672 guest/guest` | 队列连接 |

Redis 没开（`APP_AUTH_REDIS_ENABLED=false`）时，缓存和锁都会自动跳过，大屏退化为直读数据库，不会报错；此时每次读都是现算，单机演示完全够用。

WebSocket 允许的来源是 `http://localhost:*` 和 `http://127.0.0.1:*`，vite 换端口不影响；生产要收窄到正式域名。

## 五、本地验证顺序

`npm --prefix` 读不到 `travel-planner/frontend/package.json`，前端命令必须先 `cd` 进去。

```bash
# 1. 只起 MySQL + Redis（不启用队列也能跑通全链路）
docker compose -f travel-planner/docker-compose.yml up -d mysql redis

# 2. 生成 OpenAPI 契约（新增了接口，必须重跑，否则 OpenApiContractTest 会红）
mvn -B -f travel-planner/backend/pom.xml test -Dopenapi.write=true

# 3. 重新生成前端类型
cd travel-planner/frontend && npm run gen:api

# 4. 质量门禁
mvn -B -f travel-planner/backend/pom.xml -Pquality verify
cd travel-planner/frontend
npm run lint:ci && npm run format:check && npm run test && npm run build
```

冒烟（不装 MySQL 也能跑，走 H2 内存库）：

```bash
APP_AUTH_REDIS_ENABLED=false APP_STATS_MQ_ENABLED=false APP_BOOTSTRAP_ADMIN_ENABLED=true \
  java -jar travel-planner/backend/target/travel-planner-backend-1.0.0-SNAPSHOT.jar --spring.profiles.active=local

# 登录拿 token（bootstrap 管理员）
curl -s -X POST http://127.0.0.1:8080/api/v1/auth/login -H "Content-Type: application/json" \
  -d '{"loginType":"PASSWORD","username":"admin","password":"Admin123456"}'

# 造一条真实数据：调一次行程生成（没配 DeepSeek key 会走 rule+java 规则引擎，仍算一次成功）
curl -s -X POST http://127.0.0.1:8080/api/v1/trips/plan -H "Authorization: Bearer <token>" \
  -H "Content-Type: application/json" -d '{"message":"从成都去杭州玩 3 天，喜欢美食和博物馆"}'

# 立刻出数：今天的数字不用再调 aggregate，直接读就是实时值
curl -s http://127.0.0.1:8080/api/v1/admin/stats/overview -H "Authorization: Bearer <token>"
curl -s http://127.0.0.1:8080/api/v1/admin/stats/agent-perf -H "Authorization: Bearer <token>"

# 历史日期要写预聚合表时才调（补昨天、补前天）
curl -s -X POST "http://127.0.0.1:8080/api/v1/admin/stats/aggregate?date=$(date +%F)" -H "Authorization: Bearer <token>"
```

验证 WebSocket 推送（用前端 `node_modules` 里的 `ws`，不用额外装包）：

```bash
# 在 travel-planner/frontend 目录下执行，连接后订阅，2 秒内应收到第一帧
node -e "
const WS = require('ws');
const ws = new WS('ws://127.0.0.1:8080/ws');
let n = 0;
ws.on('open', () => {
  ws.send('CONNECT\naccept-version:1.2\nhost:localhost\n\n\u0000');
  setTimeout(() => ws.send('SUBSCRIBE\nid:s0\ndestination:/topic/stats/realtime\n\n\u0000'), 500);
});
ws.on('message', (m) => { const t = m.toString(); if (t.startsWith('CONNECTED')) return; n++; console.log('FRAME#' + n, t.slice(0, 260)); });
setTimeout(() => { console.log('共 ' + n + ' 帧'); process.exit(n > 0 ? 0 : 1); }, 6000);
"
```

本机实测（2026-11-15）：登录后读 `overview` 得到 `tripCnt=0`；调一次 `/trips/plan` 生成去杭州的行程；**不调 aggregate**，4 秒后 `overview` 已经是 `tripCnt=1`、`topCities=[杭州:1]`、`avgGenerateMs=9`，同时推送帧里的 `steps` 出现「数据查询 / 结果校验 / 行程编排 / 规则解析 / 请求校验 / 需求解析」六项。

注意 `--spring.profiles.active=local` 是 H2 内存库，重启即清空；答辩演示前先跑一遍上面的行程生成，大屏一开就有数，不需要再手动补算。

启用了队列的版本：

```bash
docker compose -f travel-planner/docker-compose.yml up -d mysql redis rabbitmq
APP_STATS_MQ_ENABLED=true mvn -B -f travel-planner/backend/pom.xml spring-boot:run
```

## 六、Apifox 与 JMeter

- Apifox：新建「后台-统计大屏」目录，放上面 5 个接口；前置脚本里先调 `/api/v1/auth/login` 拿 token，再在目录级 Header 里带 `Authorization`。断言用 `code == 0` + `data.statDate` 非空。
- JMeter：线程组压 `/api/v1/admin/stats/overview`（命中 2 秒缓存，验证首屏耗时，目标 P95 < 1s），另起一组压行程生成接口观察 `stats_event` 增长与 `avg_generate_ms` 变化；报告里贴「命中缓存 vs 缓存击穿」两组响应时间对比。想知道实时链路扛不扛得住，再加一组「边压行程生成边订阅 WebSocket」，观察推送间隔是否稳定在 2 秒、帧里 `tripCnt` 是否持续上涨。

## 七、已知待办

- 会话创建、导出完成、工具调用三类埋点已有 `StatsEventRecorder` 的入口方法（`recordConversationCreated` / `recordExportCompleted` / `recordToolCalled`），但目前只有行程生成这一条真实链路在写；等 A / B / E 的接口落地后，在各自调用处补一行即可。
- 环节耗时的粒度按当前四个协作组件划分，如果后面把 Agent 拆得更细（例如加检索、加缓存），在 `AgentStepMetricsAspect` 的 `STEP_NAMES` 里加一行映射就行，不用改表结构。
- 本机没配 DeepSeek key 时行程走 `rule+java` 规则引擎，`avg_generate_ms` 只有个位数毫秒，看起来不真实；答辩前接真实模型再压一次，数字才好看。
- `conversionRate` 的口径是「当日行程数 ÷ 当日会话数 × 100」，会话数为 0 时记 0；所以冒烟只调行程生成、不创建会话时，这个指标会一直是 0.0，不是算错。
- 大屏打出来的 chunk 是 552 kB（gzip 185 kB），大头是 echarts 和 STOMP 客户端；已经按路由懒加载，首屏不受影响。如果后面还要抠首屏时间，可以把 echarts 换成按需引入具体图表类型。
- 推送目前是「全量帧」：一帧里带总览 + 六个环节，2 秒一次，单机演示和压测都够用；真要接生产大屏，可以改成按订阅频道分片、或者只在数据变化时推增量。
