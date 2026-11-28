# 成员 D（旅行工具与空间数据）交付说明

面向对象：课程组成员与答辩评审。
覆盖范围：《旅游规划智能体系统需求文档》FR-3.1～FR-3.10，《Java 技术方案》4.4 节 8 个工具。

---

## 1. 一句话总结

8 个旅行工具全部落地并可被 Agent 调用；每次取数都会在同一事务里写入 `tool_calls` 与
`source_evidences`，前端能按行程反查每条事实的来源、取数时间与有效期。

---

## 2. 交付清单

### 2.1 领域模型与计算（`domain/tool`、`domain/geo`）

| 文件 | 作用 |
| --- | --- |
| `domain/tool/TravelTool.java` | 工具统一接口 `String name(); R execute(T request);`，与技术方案 4.4 逐字一致 |
| `domain/tool/ToolNames.java` | 8 个工具名常量，防止实现类写裸字面量 |
| `domain/tool/ToolResult.java` | 工具统一返回：数据、溯源、告警、降级标记 |
| `domain/tool/ToolProvenance.java` | 溯源信息：来源名、URL、取数时间、有效期、免责声明、降级标记 |
| `domain/tool/ToolDegradeReason.java` | 降级原因枚举（未配置、超时、源错误、熔断、限流） |
| `domain/tool/dto/*.java` | 8 组入参 + 8 组出参 record，字段口径对照需求文档逐条落地 |
| `domain/geo/GeoCalculator.java` | Haversine 球面距离、网格键合并邻近点、WGS84 POINT WKT 生成 |

### 2.2 工具实现（`tool/infrastructure/mock`）

8 个演示实现，全部返回带溯源信息的结构化数据，未配置真实数据源时自动降级并给出 `NOT_CONFIGURED` 原因：

`SearchAttractionsTool`、`GetAttractionDetailTool`、`SearchTransportTool`、`SearchHotelsTool`、
`GetWeatherTool`、`SearchRestaurantsTool`、`GetRouteMatrixTool`、`CheckReservationTool`。

覆盖的需求点：

- FR-3.1 景点按城市/风格/时长筛选，返回坐标与标签
- FR-3.2 详情含门票、开放时间、预约要求、建议时长、临时闭园提示
- FR-3.3 大交通支持「时间优先 / 价格优先」两种排序，返回结果标注以实际预订页面为准
- FR-3.4 多点位矩阵两两组合计算距离与通行时间，超过 25 点直接报错而不是静默截断
- FR-3.5 本地交通含包车、打车、公交地铁、景区直通车
- FR-3.6 住宿按预算与设施过滤，返回推荐理由字段（透传数据源原文，不自造文案）
- FR-3.7 天气含逐日预报、穿衣建议、降雨提示、恶劣天气提示，区间倒置自动互换、超 15 天截断
- FR-3.8 餐饮支持忌口过滤（不吃辣/清真/素食）与按行程点位顺路裁剪
- FR-3.9 调用记录（见 2.4）
- FR-3.10 溯源证据（见 2.4）

### 2.3 数据库迁移（双库兼容）

| 文件 | 内容 |
| --- | --- |
| `db/migration/V13__travel_tools_and_spatial_data.sql` | 4 张表 + 10 个索引 + 8 条 `tool.*` 权限，纯通用 DDL，H2 与 MySQL 都能跑 |
| `db/migration-mysql/V14__mysql_spatial_and_fulltext_indexes.sql` | MySQL 专属：`POINT` 生成列 + `SPATIAL` 索引 + `FULLTEXT ... WITH PARSER ngram` |
| `config/FlywayVendorConfig.java` | 按 JDBC 产品名切换迁移目录，H2 只跑通用目录 |

四张表：

- `attractions`：经纬度用 `DECIMAL(10,7)` 独立列（H2 兼容），MySQL 侧再用生成列派生 `POINT`
- `hotels`：结构同构，`location` 保留位置描述文字，另有 `price_per_night`、`score`、`recommend_reason`
- `tool_calls`：`conversation_id` / `message_id` / `user_id` / `tool_name` / `request_param` / `response_body` / `status` / `cost_ms` / `degraded` / `degrade_reason` / `error_message`
- `source_evidences`：`ref_type` / `ref_id` / `tool_call_id` / `source_name` / `source_url` / `query_time` / `expires_at` / `degraded` / `disclaimer` / `raw_response_json`

为什么不直接用 `POINT NOT NULL SRID 4326`：H2 的 `MODE=MySQL` 不支持 `POINT` 类型，测试会在迁移阶段直接失败。
拆成「通用 DDL + MySQL 专属索引」后，`mvn test`（H2）与生产（MySQL）都能通过同一套 Flyway 流程。
MySQL 生成列表达式不能调用 `ST_SRID`（被判定为非确定性函数），所以只需生成 `POINT`，SRID 在查询侧用 `ST_SRID(...)` 标注。

### 2.4 调用编排与持久化（`tool/application`、`tool/infrastructure`）

| 文件 | 作用 |
| --- | --- |
| `ToolRegistry.java` | 启动时收集全部 `TravelTool`，重名直接启动失败 |
| `ToolExecutionGuard.java` | 超时、失败计数、熔断、限流，所有异常收敛成降级结果，**保留原始错误信息**便于排查 |
| `ToolResultCache.java` | 带有效期的结果缓存，容量上限 2048，过期标 stale 而非直接丢弃 |
| `ToolInvocationService.java` | 唯一写入口，`@Transactional` 内完成「执行工具 → 写 `tool_calls` → 写 `source_evidences`」 |
| `ToolInvocationContext.java` | 调用上下文，回填 `toolCallId` 供业务侧关联 |
| `SearchService.java` + `MySqlSearchService` / `InMemorySearchService` | 全文检索抽象，MySQL 走 `MATCH ... AGAINST`，失败降级为空结果而不抛给调用方 |
| `persistence/ToolCallMapper.java` | 调用记录与证据的读写，含 `bindCallToUser`、`copyEvidenceToTrip` |

关键机制：**行程生成的取数也走工具层**。

`itinerary/infrastructure/tool/ExternalTravelDataService` 原先直接调高德与和风客户端，
导致 `POST /api/v1/trips/plan` 生成的行程没有任何工具调用记录，`/trips/{id}/sources` 永远为空。
现在改为经由 `ToolInvocationService` 调用 `search_attractions` 与 `get_weather`，
`TravelContext` 带回**全部**工具调用主键，行程保存后逐条 `relink`，
把调用记录归属补上并发出一份 `travel_plan` 引用证据——与保存动作同事务。

### 2.5 HTTP 接口（`tool/api`）

| 方法 | 路径 | 权限点 |
| --- | --- | --- |
| GET | `/api/v1/tools/names` | `tool.attraction` |
| POST | `/api/v1/tools/attractions/search` | `tool.attraction` |
| POST | `/api/v1/tools/attractions/detail` | `tool.attraction` |
| POST | `/api/v1/tools/transport/search` | `tool.transport` |
| POST | `/api/v1/tools/hotels/search` | `tool.hotel` |
| POST | `/api/v1/tools/weather` | `tool.weather` |
| POST | `/api/v1/tools/restaurants/search` | `tool.restaurant` |
| POST | `/api/v1/tools/routes/matrix` | `tool.route` |
| POST | `/api/v1/tools/reservations/check` | `tool.attraction` |
| GET | `/api/v1/trips/{tripId}/sources` | `tool.evidence` + 行程归属校验 |
| GET | `/api/v1/tools/calls` | `tool.attraction` |
| GET | `/api/v1/tools/calls/{toolCallId}/evidence` | `tool.attraction` + 调用归属校验 |
| GET | `/api/v1/admin/tools/calls` | `tool.audit` |

响应全部是具体 record（`EvidenceItemResponse` / `ToolCallItemResponse` / `PageResponse<T>` 等），
不用 `Map<String, Object>`，这样 OpenAPI 才能生成有字段提示的前端类型。

### 2.6 前端

| 文件 | 作用 |
| --- | --- |
| `src/api/tools.ts` | 三个接口封装，统一错误信息提取 |
| `src/components/evidence/EvidencePanel.vue` | 证据面板：来源名、取数时间、过期标记、降级标记、免责声明、来源外链 |
| `src/views/TripPlannerView.vue` | 生成行程后与查看历史计划时都拉取 `/v1/trips/{id}/sources` 并渲染面板 |
| `src/__tests__/EvidencePanel.spec.ts` | 5 个用例：渲染、空态、降级与过期标记、非法时间不出现 `Invalid Date`、提示文案 |
| `src/__tests__/TripPlannerView.spec.ts` | 2 个用例：来源正常展示、来源接口失败不阻断行程展示 |

---

## 3. 验证结果

### 后端

```
mvn -B -o -Pquality verify
Tests run: 180, Failures: 0, Errors: 0, Skipped: 3
You have 0 Checkstyle violations.
BUILD SUCCESS
```

新增 53 个 D 组用例：

| 测试类 | 用例数 | 覆盖点 |
| --- | --- | --- |
| `GeoCalculatorTest` | 11 | 距离、对称性、网格键合并与区分、WKT 经纬度顺序、模式耗时、零距离兜底 |
| `ToolExecutionGuardTest` | 9 | 正常返回、异常收敛、连续 5 次失败熔断、超时归类、成功重置计数 |
| `ToolResultCacheTest` | 8 | 命中、未命中、过期标 stale、超保留窗口丢弃、容量上限、键大小写 |
| `ToolRegistryTest` | 5 | 取回、未注册、重名启动失败、`names()` 不可变 |
| `MockToolsTest` | 20 | 8 个工具的正常路径、排序、过滤、区间倒置、超限报错、降级标记 |

### MySQL 实机

Flyway 在 MySQL 8.0.46 上跑通 `v13` → `v14`，`SPATIAL` 与 `FULLTEXT` 索引均已建出。

端到端（prod profile，MySQL，端口 18080）：

```
POST /api/v1/trips/plan        → code=0  tripId=5
GET  /api/v1/trips/5/sources   → total=2
   - travel_plan refId=5 toolCallId=43 source=本地演示数据
   - travel_plan refId=5 toolCallId=44 source=本地演示数据
```

一条规划产生两条证据（景点搜索 + 天气查询），与工具调用 43/44 一一对应。

### 前端

```
npx vitest run            Test Files 14 passed, Tests 29 passed
npx vue-tsc --noEmit      exit 0
npx vite build            exit 0
```

---

## 4. 契约同步

改了响应类型后必须重新生成两处契约，否则前端拿不到字段提示：

```bash
# 后端模块目录下
mvn -B -o test -Dopenapi.write=true -Dtest=OpenApiContractTest   # → travel-planner/docs/openapi.json
# 前端目录下
npm run gen:api                                                  # → src/api/schema.ts
```

当前 `openapi.json` 136 KB，`schema.ts` 130 个类型，与运行时 `/v3/api-docs` 的 130 个 schema 一致。

---

## 5. 踩坑记录

| 现象 | 根因 | 处理 |
| --- | --- | --- |
| H2 报 `Unknown data type: "POINT"` | H2 的 `MODE=MySQL` 不支持 `POINT` 与 `ngram` 全文索引 | 拆成通用目录 + `db/migration-mysql` 目录 |
| `.mysql.sql` 厂商后缀在 H2 上仍被执行 | H2 不在 Flyway 已知厂商列表，后缀不参与匹配 | 改用 `FlywayConfigurationCustomizer` 按 JDBC 产品名切目录 |
| `Found more than one migration with version 14` | `target/classes/db/migration/` 残留旧文件名 | 改迁移目录后必须 `mvn clean test` |
| MySQL 上 `Migration checksum mismatch for version 13` | 迁移内容改过，历史表还记着旧校验和 | 手工 `delete from flyway_schema_history where version='13'`，并清理半建成表 |
| `Duplicate entry 'tool.attraction'` | 上次失败留下权限行 | 连 `sys_permission where code like 'tool.%'` 一起删 |
| Flyway 失败后重跑仍报错 | MySQL 的 DDL 不回滚，失败迁移的半成品会残留 | 每次重跑前手工清表 + 清权限 + 删历史行 |
| 接口返回 snake_case、schema 只有 124 个 | 18080 上跑的是编译前的旧进程 | 验证字段名/契约前先确认进程启动时间晚于最后一次编译 |
| 脚本里中文入库成 `鏉窞` | ps1 文件被以 GBK 保存，`powershell -File` 读入时已损坏 | 含中文的脚本显式按 UTF-8 无 BOM 写入；接口验证用 `HttpWebRequest` + `UTF8.GetString` 解码 |
| `COPY evidence` 报外键约束失败 | `INSERT ... SELECT` 里写了 `id`，那是证据表自己的自增主键，不是 `tool_call_id` | 显式写回源行 `tool_call_id` |
| 一条规划只关联上一条证据 | `TravelContext` 只带回一个 `toolCallId`，天气那次丢失 | 改为带回 `List<Long> toolCallIds`，逐条 relink |
| `@WebMvcTest` 报 `No qualifying bean` | `TripController` 新增了 `ToolInvocationService` 构造参数 | 测试类补 `@MockitoBean` |

---

## 6. 与原有实现的边界

本次改动涉及的原有文件（均有备份在 `_agentfix-backup`）：

- `itinerary/application/TravelDataGateway.java`：`TravelContext` 增加 `List<Long> toolCallIds` 字段，保留 4 参构造兼容旧调用
- `itinerary/application/TravelAgentService.java`：`plan` 增加带 `userId` 的重载，`PlanningResult` 增加 `toolCallIds`
- `itinerary/api/TripController.java`：`plan` 注入 `ToolInvocationService`，保存后 relink 证据
- `itinerary/infrastructure/tool/ExternalTravelDataService.java`：整份重写为经工具层取数
- `tool/infrastructure/persistence/ToolCallMapper.java`：新增 `bindCallToUser` / `copyEvidenceToTrip` / `deleteEvidencesByRef`
- `tool/application/ToolInvocationService.java`：新增 `relinkCallToTrip` / `relinkCallsToTrip` / `clearTripEvidences`
- `config/application-prod.yml`、`src/test/resources/application.properties`：Flyway 迁移目录
- `infrastructure/DatabaseMigrationTest.java`：权限总数 17 → 25
- `tests/.../TripControllerTest.java`：补 `@MockitoBean` 与新签名

---

## 7. 后续可做

1. 接真实数据源：把 Mock 实现替换成高德/和风/12306 客户端，工具接口与 DTO 不需要动。
2. 缓存落 Redis：`ToolResultCache` 目前是进程内缓存，多实例部署时同一份数据会各查一次。
3. 空间查询优化：`ST_Contains` / `ST_Distance_Sphere` 已在 schema 就绪，可用于「附近景点」这类查询。
4. `tool_calls` 定期归档：审计表会无限增长，按月份分区或定期转入历史表。
