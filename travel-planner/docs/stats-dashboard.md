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
             StatsAggregator（定时任务 + Redis 锁，先删后插）
                                  ▼
                 stats_daily / stats_dim（按天预聚合）
                                  │
              StatsService（Redis 缓存 60s，缺当天就现算一次）
                                  ▼
        GET /api/v1/admin/stats/* ──► 前端 DashboardView 大屏
```

为什么不让大屏实时扫业务表：答辩现场最容易翻车的就是首屏卡住。方案文档里的验收要求是「大屏首屏 < 1s」，风险条目也写了「统计大屏卡顿」，所以读路径只碰预聚合表。

### 埋点来源（两个切面，都不改业务类的构造参数）

| 切面 | 切谁 | 记什么 |
| --- | --- | --- |
| `TripPlanMetricsAspect` | `TravelAgentService.plan(..)` | 成功记 `TRIP_GENERATED`（带目的地与总耗时）；失败记 `TOOL_CALLED / success=false`，大屏能看到失败率 |
| `AgentStepMetricsAspect` | `RequirementModel.extract` / `RuleBasedRequirementParser.parse` / `TravelDataGateway.collect` / `ItineraryComposer.compose` / `ItineraryValidator.validate*` | 每个环节记一条 `AGENT_STEP`，`agent-perf` 接口按环节名分组算次数与平均耗时 |

之所以用切面而不是直接在 `TravelAgentService` 里注入记录器：它被 `TravelAgentServiceTest` 手工 `new` 出来，改构造参数会让既有测试编译不过。切面在旁边计时，业务代码一行不动。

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
| POST | `/api/v1/admin/stats/aggregate?date=2026-11-15` | 手动补算某天，答辩前用来立刻出数 |

全部要求 `ADMIN` / `SUPER_ADMIN` 角色 + 权限点 `admin.console.access`。

## 四、配置

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `APP_STATS_CACHE_TTL` | `60s` | 大屏读缓存有效期 |
| `APP_STATS_LOCK_TTL` | `5m` | 聚合锁有效期，多实例只有一把锁能算 |
| `APP_STATS_RANK_LIMIT` | `10` | 榜单条数上限 |
| `APP_STATS_AGGREGATION_INTERVAL` | `300000` | 聚合间隔（毫秒） |
| `APP_STATS_AGGREGATION_INITIAL_DELAY` | `60000` | 启动后首次聚合延迟，避免和测试抢资源 |
| `APP_STATS_MQ_ENABLED` | `false` | 是否走 RabbitMQ；关闭时埋点直接落库 |
| `APP_RABBITMQ_HOST/PORT/USERNAME/PASSWORD` | `127.0.0.1:5672 guest/guest` | 队列连接 |

Redis 没开（`APP_AUTH_REDIS_ENABLED=false`）时，缓存和锁都会自动跳过，大屏退化为直读汇总表，不会报错。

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

# 立刻出数，然后看大屏接口
curl -s -X POST "http://127.0.0.1:8080/api/v1/admin/stats/aggregate?date=$(date +%F)" -H "Authorization: Bearer <token>"
curl -s http://127.0.0.1:8080/api/v1/admin/stats/overview -H "Authorization: Bearer <token>"
```

注意 `--spring.profiles.active=local` 是 H2 内存库，重启即清空；答辩前一定先调 `aggregate` 再开大屏。

启用了队列的版本：

```bash
docker compose -f travel-planner/docker-compose.yml up -d mysql redis rabbitmq
APP_STATS_MQ_ENABLED=true mvn -B -f travel-planner/backend/pom.xml spring-boot:run
```

## 六、Apifox 与 JMeter

- Apifox：新建「后台-统计大屏」目录，放上面 5 个接口；前置脚本里先调 `/api/v1/auth/login` 拿 token，再在目录级 Header 里带 `Authorization`。断言用 `code == 0` + `data.statDate` 非空。
- JMeter：线程组压 `/api/v1/admin/stats/overview`（命中缓存，验证首屏耗时，目标 P95 < 1s），另起一组压行程生成接口观察 `stats_event` 增长与 `avg_generate_ms` 变化；报告里贴「缓存命中 vs 缓存击穿」两组响应时间对比。

## 七、已知待办

- 会话创建、导出完成、工具调用三类埋点已有 `StatsEventRecorder` 的入口方法（`recordConversationCreated` / `recordExportCompleted` / `recordToolCalled`），但目前只有行程生成这一条真实链路在写；等 A / B / E 的接口落地后，在各自调用处补一行即可。
- 环节耗时的粒度按当前四个协作组件划分，如果后面把 Agent 拆得更细（例如加检索、加缓存），在 `AgentStepMetricsAspect` 的 `STEP_NAMES` 里加一行映射就行，不用改表结构。
- 本机没配 DeepSeek key 时行程走 `rule+java` 规则引擎，`avg_generate_ms` 只有个位数毫秒，看起来不真实；答辩前接真实模型再压一次，数字才好看。
- `conversionRate` 的口径是「当日行程数 ÷ 当日会话数 × 100」，会话数为 0 时记 0；所以冒烟只调行程生成、不创建会话时，这个指标会一直是 0.0，不是算错。
