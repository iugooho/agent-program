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
| 今天的读 | `StatsService` 取「当天快照」：先读 Redis 缓存，没有就抢计算锁算一次，把 `daily + cities + exportForms + steps` 一起缓存 2 秒 | 同一 2 秒窗口内最多算一次，四个读入口共享同一份数字 |
| 算一次要几条 SQL | 用户汇总 1 条 + 事件汇总 1 条（按 `event_type` 分组算次数/成功/降级/平均耗时）+ 热门目的地 1 条 + 导出分布 1 条 + 环节耗时 1 条，共 5 条 | 以前是 12 条独立查询，2 秒一次的打点成本降了一半多 |
| 推送 | `StatsRealtimePublisher` 每 2 秒把一帧 `{ts, overview, steps}` 推到 `/topic/stats/realtime` | 大屏不用刷新，数字自己跳 |
| 前端 | `src/realtime/statsRealtime.ts` 建 STOMP 连接并订阅；收到帧就替换 KPI、热门目的地、环节耗时，趋势最后一点同步更新 | 视觉上是「实时」，无轮询延迟 |
| 兜底 | 前端保留 10 秒一次的 REST 轮询，但只在没连上推送时才跑 | WebSocket 断了也不会停在旧数据，同时不重复请求 |

推送帧的字段名和 `/overview`、`/agent-perf` 完全一致，前端同一套解析逻辑能同时吃接口和推送两个来源，不会出现「刷新有数、推送没数」。

### Redis 到底用在哪

大屏这一块 Redis 干了三件事，缺一件都会退化成「无缓存直读」：

| 用途 | 键 | 参数 | 作用 |
| --- | --- | --- | --- |
| 当天快照缓存 | `stats:snapshot:{yyyy-MM-dd}` | 2 秒 TTL | 接口和 WebSocket 推送共用；2 秒内所有请求只读缓存，数据库不被反复扫 |
| 快照计算锁（single-flight） | `stats:lock:snapshot:{yyyy-MM-dd}` | 10 秒 TTL | 缓存刚失效瞬间涌进来的并发，只有抢到锁的那一个去算，其余等 60 毫秒重读缓存；等不到就自己算，宁可多算一次也不让接口卡住 |
| 聚合锁 | `stats:lock:aggregate:{yyyy-MM-dd}` | 5 分钟 TTL | 定时任务和手动补算只有一个节点在跑，「先删后插」不会互相踩 |

实测证据（本机 2026-11-15，Redis 5.0.14.1 跑在 127.0.0.1:6379）：

```
$ redis-cli keys "stats:*"
stats:snapshot:2026-11-15
$ redis-cli ttl stats:snapshot:2026-11-15
2
$ redis-cli keys "stats:lock:*"
（空，说明算完就释放，没有死锁残留）
```

Redis 没开时（`APP_AUTH_REDIS_ENABLED=false`）`SimpleRedisClient` 不是 Bean，`StatsCache` 用 `ObjectProvider` 拿不到就静默跳过：缓存和锁全部退化为直读数据库，功能照样可用，只是并发高时会重复计算。

### WebSocket 握手鉴权与订阅授权

浏览器 WebSocket API 带不了 `Authorization` 头，所以大屏连接时把 accessToken 放在查询参数：`ws://127.0.0.1:8080/ws?token=<accessToken>`，由 `StompHandshakeAuthInterceptor` 用 `TokenService.validateAccessToken` 校验，不通过直接回 401，连接建立不起来。前端 `getAccessToken()` 拿不到 token 时干脆不建连，页面退回轮询；每次自动重连前都会重新读一次 token，用户重新登录后能接上，订阅被拒时按离线处理、转回轮询。

握手只解决「你是谁」，`StompSubscriptionAuthInterceptor` 再解决「你能看哪个主题」：客户端发上来的 `SUBSCRIBE` 帧会经过它，`/topic/stats/**` 只有 `ADMIN` / `SUPER_ADMIN` 能订阅，普通用户订阅会被拒（Spring 回一帧 ERROR）。这样推送的权限和 REST 的 `hasAnyRole("ADMIN","SUPER_ADMIN")` 对齐，不会出现「接口要管理员、推送谁都能看」。行程主题 `/topic/trips/**` 不受这条限制。

`SecurityConfig` 里 `"/ws"` 仍然是 `permitAll`，因为 Spring Security 的过滤链跑在握手之前、拿不到查询参数里的 token；真正的身份校验放在握手拦截器里。联调第三方客户端嫌麻烦可以 `APP_WS_AUTH_ENABLED=false` 临时关掉（握手和订阅两层同时失效）。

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
| WS | `/ws?token=<accessToken>` 订阅 `/topic/stats/realtime` | 每 2 秒推一帧今日快照：`{ts, overview, steps}` |

前 5 个 REST 接口要求 `ADMIN` / `SUPER_ADMIN` 角色 + 权限点 `admin.console.access`；`/ws` 握手要带 token（见上一节）。

## 四、配置

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `APP_STATS_REALTIME_CACHE_TTL` | `2s` | 当天快照的缓存有效期，也是推送刷新的节奏 |
| `APP_STATS_REALTIME_ENABLED` | `true` | 是否开启 WebSocket 推送 |
| `APP_STATS_REALTIME_INTERVAL_MS` | `2000` | 推送间隔（毫秒） |
| `APP_WS_AUTH_ENABLED` | `true` | WebSocket 握手鉴权与订阅授权总开关，联调时可临时关掉 |
| `APP_SCHEDULING_POOL_SIZE` | `2` | 定时任务线程数，推送和聚合各占一个，互不阻塞 |
| `APP_AUTH_REDIS_ENABLED` | `true` | 是否连 Redis；关掉则缓存与锁全部退化为直读数据库 |
| `APP_REDIS_HOST/PORT` | `127.0.0.1:6379` | Redis 连接 |
| `APP_STATS_CACHE_TTL` | `60s` | 通用缓存有效期（预聚合结果用这个） |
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

验证 WebSocket 推送（用前端 `node_modules` 里的 `ws`，不用额外装包；现在握手要带 token）：

```bash
# 在 travel-planner/frontend 目录下执行：先登录拿 token，再带 token 连 /ws
node -e "
const WS = require('ws');
(async () => {
  const r = await fetch('http://127.0.0.1:8080/api/v1/auth/login', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ loginType: 'PASSWORD', username: 'admin', password: 'Admin123456' })
  });
  const token = (await r.json()).data.accessToken;
  const bad = new WS('ws://127.0.0.1:8080/ws');
  bad.on('error', (e) => console.log('无 token 连接应被拒: ' + e.message));
  setTimeout(() => {
    const ws = new WS('ws://127.0.0.1:8080/ws?token=' + encodeURIComponent(token));
    let n = 0;
    ws.on('open', () => {
      ws.send('CONNECT\naccept-version:1.2\nhost:localhost\n\n\u0000');
      setTimeout(() => ws.send('SUBSCRIBE\nid:s0\ndestination:/topic/stats/realtime\n\n\u0000'), 500);
    });
    ws.on('message', (m) => { const t = m.toString(); if (t.startsWith('CONNECTED')) return; n++; console.log('FRAME#' + n, t.slice(0, 240)); });
    setTimeout(() => { console.log('共 ' + n + ' 帧'); process.exit(n > 0 ? 0 : 1); }, 6000);
  }, 600);
})();
"
```

本机实测（2026-11-15，Redis 已开）：登录后读 `overview` 得到 `tripCnt=0`；不带 token 连 `/ws` 返回 `401`；带 token 连上后 2 秒内收到第一帧；调一次 `/trips/plan` 生成去西安的行程、**不调 aggregate**，3.5 秒后 `overview` 已是 `tripCnt=1`、`topCities=[西安:1]`，推送帧里 `tripCnt` 也变 1；`redis-cli keys "stats:*"` 能看到 `stats:snapshot:2026-11-15`，`ttl` 为 2 秒，`stats:lock:*` 为空（算完即释放）。

并发实测（100 并发 × 5 轮 = 500 次 `GET /overview`，前端 node 脚本直连）：**500 次全部 `code=0`**，单轮总耗时 368ms → 154ms → 161ms → 141ms → 121ms，P50=124ms、P95=321ms、MAX=359ms，满足「首屏 < 1s」。压测时记得把限流调高，否则会被 429 挡住：`APP_RATE_LIMIT_GENERAL=100000`（默认 120/分钟，连同一次压测都会触发 `code=1012 请求过于频繁`）。

Windows 上没装 Docker 也能跑 Redis：解压官方 Windows 便携版后 `redis-server.exe --port 6379 --save "" --appendonly no`，再 `redis-cli.exe ping` 看到 `PONG` 即可；后端启动命令保持上面那样，把 `APP_AUTH_REDIS_ENABLED` 设成 `true`。

注意 `--spring.profiles.active=local` 是 H2 内存库，重启即清空；答辩演示前先跑一遍上面的行程生成，大屏一开就有数，不需要再手动补算。

启用了队列的版本：

```bash
docker compose -f travel-planner/docker-compose.yml up -d mysql redis rabbitmq
APP_STATS_MQ_ENABLED=true mvn -B -f travel-planner/backend/pom.xml spring-boot:run
```

## 六、Apifox 与 JMeter

- Apifox：新建「后台-统计大屏」目录，放上面 5 个接口；前置脚本里先调 `/api/v1/auth/login` 拿 token，再在目录级 Header 里带 `Authorization`。断言用 `code == 0` + `data.statDate` 非空。WebSocket 单独建一个「WS-大屏推送」请求，URL 填 `ws://127.0.0.1:8080/ws?token={{accessToken}}`，订阅 `/topic/stats/realtime`。
- JMeter：线程组压 `/api/v1/admin/stats/overview`（命中 2 秒缓存，验证首屏耗时，目标 P95 < 1s），另起一组压行程生成接口观察 `stats_event` 增长与 `avg_generate_ms` 变化；报告里贴「命中缓存 vs 缓存击穿」两组响应时间对比。想知道实时链路扛不扛得住，再加一组「边压行程生成边订阅 WebSocket」，观察推送间隔是否稳定在 2 秒、帧里 `tripCnt` 是否持续上涨。
- 压测前务必调高限流，否则 JMeter 收到的是 429 不是数据：`APP_RATE_LIMIT_GENERAL=100000 APP_RATE_LIMIT_AUTH=100000 APP_RATE_LIMIT_CAPTCHA=100000`。默认通用限流是 120 次/分钟，100 并发一轮就会被打满（返回 `code=1012 请求过于频繁`）。

## 七、已知待办

- 会话创建、导出完成、工具调用三类埋点已有 `StatsEventRecorder` 的入口方法（`recordConversationCreated` / `recordExportCompleted` / `recordToolCalled`），但目前只有行程生成这一条真实链路在写；等 A / B / E 的接口落地后，在各自调用处补一行即可。
- 环节耗时的粒度按当前四个协作组件划分，如果后面把 Agent 拆得更细（例如加检索、加缓存），在 `AgentStepMetricsAspect` 的 `STEP_NAMES` 里加一行映射就行，不用改表结构。
- 本机没配 DeepSeek key 时行程走 `rule+java` 规则引擎，`avg_generate_ms` 只有个位数毫秒，看起来不真实；答辩前接真实模型再压一次，数字才好看。
- `conversionRate` 的口径是「当日行程数 ÷ 当日会话数 × 100」，会话数为 0 时记 0；所以冒烟只调行程生成、不创建会话时，这个指标会一直是 0.0，不是算错。
- 大屏打出来的 chunk 是 552 kB（gzip 185 kB），大头是 echarts 和 STOMP 客户端；已经按路由懒加载，首屏不受影响。如果后面还要抠首屏时间，可以把 echarts 换成按需引入具体图表类型。
- 推送目前是「全量帧」：一帧里带总览 + 六个环节，2 秒一次，单机演示和压测都够用；真要接生产大屏，可以改成按订阅频道分片、或者只在数据变化时推增量。
- WebSocket 两层鉴权都做了：握手校验 token，订阅校验角色；但还没做到「按 tripId 校验归属人」，`/topic/trips/{tripId}` 目前只要有登录态就能订阅，严格做法要在订阅阶段按 tripId 查一次归属人。大屏主题是公共汇总数据，不受影响。
- `SimpleRedisClient` 每条命令都新建一次 TCP 短连接，低频认证场景够用；如果大屏并发再上一个量级，应换成连接池（Lettuce 或 Jedis），这一条留作后续优化项。
