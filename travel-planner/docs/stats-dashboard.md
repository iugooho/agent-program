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

```bash
# 1. 只起 MySQL + Redis（不启用队列也能跑通全链路）
docker compose -f travel-planner/docker-compose.yml up -d mysql redis

# 2. 生成 OpenAPI 契约（新增了接口，必须重跑，否则 OpenApiContractTest 会红）
mvn -B -f travel-planner/backend/pom.xml test -Dopenapi.write=true

# 3. 重新生成前端类型
npm --prefix travel-planner/frontend run gen:api

# 4. 质量门禁
mvn -B -f travel-planner/backend/pom.xml -Pquality verify
npm --prefix travel-planner/frontend run lint:ci
npm --prefix travel-planner/frontend run format:check
npm --prefix travel-planner/frontend run test
npm --prefix travel-planner/frontend run build
```

启用了队列的版本：

```bash
docker compose -f travel-planner/docker-compose.yml up -d mysql redis rabbitmq
APP_STATS_MQ_ENABLED=true mvn -B -f travel-planner/backend/pom.xml spring-boot:run
```

## 六、Apifox 与 JMeter

- Apifox：新建「后台-统计大屏」目录，放上面 5 个接口；前置脚本里先调 `/api/v1/auth/login` 拿 token，再在目录级 Header 里带 `Authorization`。断言用 `code == 0` + `data.statDate` 非空。
- JMeter：线程组压 `/api/v1/admin/stats/overview`（命中缓存，验证首屏耗时，目标 P95 < 1s），另起一组压行程生成接口观察 `stats_event` 增长与 `avg_generate_ms` 变化；报告里贴「缓存命中 vs 缓存击穿」两组响应时间对比。

## 七、已知待办

- 后端在本机没有 JDK / Maven，代码还没被真正编译过，第一次 `mvn test` 要按上面的顺序跑一遍。
- 前端 `src/api/stats.ts` 里的响应类型目前是手写的，跑完 `gen:api` 之后应替换成 `@/api/schema` 自动生成的类型。
- 会话创建、导出完成、工具调用三类埋点目前只提供了 `StatsEventRecorder` 入口，等对应模块（A / B / E 的接口）落地后在调用处补一行即可。
