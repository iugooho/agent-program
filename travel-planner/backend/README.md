# travel-planner

旅游规划智能体系统的 Java 后端（Spring Boot 3 + Maven + JDK 21），
长期手写维护，不从模板重新生成。目录结构、依赖版本和代码规范以本目录为准。

## 快速开始

在 IDEA 中选择共享运行配置 `TripStar - 后端 (Java)` 即可直接启动；启动类会读取 `travel-planner/.env.local`。完整联调选择 `TripStar - 启动整套`，其中同时包含前端和智能体。

只调试后端时，本目录自带 Maven Wrapper（Maven 3.9.16），先确保 `JAVA_HOME` 指向 JDK 21+：

```bash
./mvnw.cmd -B -DskipTests compile     # 编译（Linux/macOS 用 ./mvnw）
./mvnw.cmd -B test                    # 单元测试 + MockMvc 集成测试
./mvnw.cmd -B -Pquality verify        # 测试 + Checkstyle + 打包
```

健康检查接口：`GET /api/v1/health`（默认由 `.env.local` 的 `SERVER_PORT=18080` 指定）。应用启动时自动读取上一级 `.env.local`，本地与生产都连接 MySQL 8；JWT、演示账号与数据库凭据均来自该文件；模板见 [`.env.local.example`](../.env.local.example)。

完整环境变量见上一级目录的 [`.env.example`](../.env.example) 和 [README](../README.md)。

当前认证与账号模块包括：

- 账号密码、邮箱验证码注册和登录。
- Access Token、Refresh Token、Redis 会话撤销。
- JWT 认证、URL 级后台保护和 `@PreAuthorize` 方法级权限。
- BCrypt 密码哈希。
- SVG CAPTCHA、登录失败风控和 Redis 限流。
- 用户资料、简介、头像、安全资料和长期偏好更新。
- 个人中心按“仅本人”聚合行程统计，避免受管理员部门数据范围影响。
- 登录会话列表与撤销、账号安全日志、通知偏好、数据导出和脱敏账号注销。
- 最小 RBAC 与超级管理员权限分配。
- 自定义角色创建、编辑、启停和软删除；停用角色不参与权限计算。

当前已实现接口以 [OpenAPI 契约](../docs/openapi.json) 为准。

## 目录结构

```
.
├── pom.xml                    # 依赖与构建配置（编码 / JDK 版本 / 插件）
├── config/checkstyle.xml      # 团队统一的 Java 代码校验规则
├── mvnw / mvnw.cmd            # Maven Wrapper
└── src
    ├── main/java/com/travelagent/travelplanner/
    │   ├── TravelPlannerApplication.java  # Spring Boot 应用入口
    │   ├── config/             # Spring、Web、安全、持久化配置
    │   ├── common/             # 跨模块公共能力
    │   ├── api/                # 全局 REST 响应与异常处理
    │   ├── auth/               # 注册、登录、JWT、验证码、用户资料和偏好
    │   ├── rbac/               # 角色、权限、用户角色和权限分配
    │   ├── demo/               # 示例模块，可删除
    │   ├── chat/               # 实时对话：会话、消息、SSE 与模型端口
    │   └── itinerary/          # 行程模块（按业务能力分层）
    ├── main/resources/         # application.yml、日志配置、数据库迁移脚本
    └── test/java/com/travelagent/travelplanner/
```

建议的分层依赖方向：`api → application → domain`，`infrastructure` 实现 `domain` 定义的接口。

标准 Spring Boot Web 约定：

- `TravelPlannerApplication` 只负责启动，不承载业务逻辑。
- `config/` 放全局配置；`common/` 放跨模块公共能力。
- 业务模块按 `api/application/domain/infrastructure` 分层，模块之间不直接依赖对方的 `infrastructure`。
- `api` 只负责 HTTP 适配，`application` 负责用例编排，`domain` 保持框架无关，`infrastructure` 负责数据库和外部服务。

## 依赖

当前已引入：spring-boot-starter-web, spring-boot-starter-security, spring-boot-starter-validation, spring-boot-starter-actuator, mybatis-plus-spring-boot3-starter, flyway-core, mysql-connector-j, springdoc-openapi-starter-webmvc-ui, spring-boot-starter-websocket, spring-ai-starter-model-deepseek, spring-boot-starter-amqp, kafka-clients, spring-boot-starter-test, logback-classic, flyway-mysql, mybatis-plus-jsqlparser。H2、PostgreSQL、Elasticsearch 驱动已移除。

## 数据库与测试

- 本地 `application-local.yml` 与生产 `application-prod.yml` 都用 MySQL 8；Flyway 自动执行 `db/migration` 与 `db/migration-mysql`，含 V40 知识图谱/种子和 V41 流窗口指标表。
- 自动化测试也跑真实 MySQL：`spring.factories` 注册 `MySqlTestDatabaseInitializer`，每个测试 JVM 首次加载上下文前重建 `travel_test`；`DatabaseMigrationTest` 的独立临时 schema 在用例后删除。测试连接从 `.env.local` 或 `DB_USERNAME`/`DB_PASSWORD`/`TEST_DB_URL` 读取。CI 需提供 MySQL 8 服务。
- 写事务统一声明 `@Transactional(rollbackFor = Exception.class)`，只读查询声明 `readOnly = true`；业务异常与运行时异常都回滚，外部调用/通知只在事务提交后执行。`TransactionRollbackIntegrationTest` 在真实 MySQL 上验证先写后失败不会留下半成品。
- 统计埋点主路径：RabbitMQ 开关 `APP_STATS_MQ_ENABLED=true` 时经队列落库，`false`/broker故障时直接落 MySQL；`APP_STATS_STREAM_ENABLED=true` 时 `KafkaStatsStreamPublisher` 独立发 Kafka，由同级 `streaming/` Flink 作业写 `stats_stream_window`。两条支路职责不同，Kafka 失败不影响 Rabbit 主埋点。
- 知识图谱 `kg_*` 与业务共用主数据源和事务，不再有独立 PG 数据源；搜索只用 MySQL。

- Spring Boot 官方依赖的版本由 `spring-boot-dependencies`（BOM 3.5.16）统一管理，dependency 里不写版本号。
- 第三方依赖（MyBatis-Plus、SpringDoc、Druid）的版本集中写在 `<properties>` 里，不要在 dependency 中重复写。

## 团队规范

- 源码与资源文件统一 UTF-8、LF 换行（见 `.editorconfig`）。
- 编译目标 JDK 21，编译参数固定带 `-parameters -Xlint:all`。
- `./mvnw.cmd -B -Pquality verify` 按 `config/checkstyle.xml` 检查代码，在 `verify` 阶段执行。
- 接口一律返回统一响应结构 `ApiResponse`（code / message / data），参数校验、异常处理、日志脱敏在接口层完成。
- 分页接口统一使用 `PageResult`（page / size / total / items）。
- 失败一律带业务错误码：抛 `BusinessException`（`common/error`）或让 `@Valid` 失败，
  由 `api/GlobalExceptionHandler` 统一转成 `ApiResponse`，码表见 `../docs/error-codes.md`，
  Controller 不要自己 try-catch 拼响应。
- 数据库表结构变更一律走迁移脚本，不要手工改库。
- 初始生成信息记录在上级目录的 `scaffold.json` 里，仅作追溯；当前代码以本目录为准。

## 接口契约（OpenAPI）

后端是接口契约的真源：springdoc 从 DTO 与 Controller 扫描出 `/v3/api-docs`，契约测试把它固化成
上一级目录的 `docs/openapi.json`，前端再从该文件生成 TypeScript 类型。

```bash
./mvnw.cmd -B test                          # 校验：后端实际输出与 ../docs/openapi.json 是否一致
./mvnw.cmd -B test -Dopenapi.write=true     # 更新：把最新结构写回 ../docs/openapi.json
```

改了 Controller 或 DTO 之后必须走一次 `-Dopenapi.write=true` 并把 `../docs/openapi.json` 一起提交，
否则 `OpenApiContractTest` 会在 CI 里失败。契约测试是 `@SpringBootTest`，不需要手动起服务。

写 DTO 的注意点：用 record 声明字段类型，字段上标 `@Schema(requiredMode = REQUIRED)` 才会进契约的
`required` 数组；漏标的话前端生成出来的字段会变成可选，等于把类型检查关掉。

## 开发指南：新增一个模块

按业务能力分包，一个模块一个包，包内再分四层（以 `itinerary` 为例）：

```
src/main/java/com/travelagent/travelplanner/itinerary/
├── api/                ItineraryController + 请求/响应 DTO（返回 ApiResponse，入参加 @Valid）
├── application/        ItineraryService：用例编排与事务边界
├── domain/             Itinerary、DayPlan 实体 + ItineraryRepository 接口（不写 SQL、不加框架注解）
└── infrastructure/     ItineraryRepositoryImpl、MyBatis-Plus Mapper、外部 API 客户端
```

新增步骤：

1. 先定 `domain` 的实体和仓储接口，再写 `application` 的用例，最后才写 `api` 与 `infrastructure`，保证依赖方向单向。
2. 建表 / 改表都写 `src/main/resources/db/migration/V<编号>__<描述>.sql`，编号递增，**已执行过的脚本不要改**，也不要手工改库。
3. Controller 统一返回 `ApiResponse`，异常交给全局异常处理，不要在方法里手拼响应结构。
4. 测试放 `src/test/java/com/travelagent/travelplanner/<模块>/`，和被测类同包；接口测试用 `@WebMvcTest` + MockMvc（不绑端口，CI 里可跑）。
5. 配置项加到 `application.yml`，环境相关值用 `${ENV_VAR:默认值}` 形式。

跨模块共用的东西放 `com/travelagent/travelplanner/common/`，模块之间不要直接引用对方的 `infrastructure`。
