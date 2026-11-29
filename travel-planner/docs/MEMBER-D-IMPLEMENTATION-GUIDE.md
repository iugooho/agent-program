# 成员 D 功能实现详解：步骤 · 方法 · 作用

本文按「一个功能从需求到可运行」的完整链路展开，每一步给出**具体操作**、**所用方法或命令**、**这一步的作用（为什么必须这么做）**。
所有路径相对 `travel-planner/backend/src/main/java/com/travelagent/travelplanner/`。

---

## 目录

- [第一部分：环境与骨架](#第一部分环境与骨架)
- [第二部分：数据库表怎么建](#第二部分数据库表怎么建)
- [第三部分：领域模型与统一契约](#第三部分领域模型与统一契约)
- [第四部分：8 个工具的实现](#第四部分8-个工具的实现)
- [第五部分：容错层（超时熔断限流缓存）](#第五部分容错层超时熔断限流缓存)
- [第六部分：调用落库与溯源](#第六部分调用落库与溯源)
- [第七部分：HTTP 接口](#第七部分http-接口)
- [第八部分：把行程生成接进工具层](#第八部分把行程生成接进工具层)
- [第九部分：前端展示](#第九部分前端展示)
- [第十部分：契约同步与测试](#第十部分契约同步与测试)
- [附录：全流程时序](#附录全流程时序)

---

## 第一部分：环境与骨架

### 步骤 1.1 确认 JDK 版本

**具体操作**

```powershell
$env:JAVA_HOME="D:\jdks\jdk-21.0.13.1+2"
$env:PATH="$env:JAVA_HOME\bin;$env:PATH"
mvn -v
```

**方法**：`pom.xml` 第 17 行 `<maven.compiler.release>21</maven.compiler.release>` 要求 JDK 21。

**作用**：Maven 用 JDK 17 也能凭 `--release 21` 编译成功（`mvn compile` 会通过、`javap` 显示 major version 65），但**运行**时才炸：

```
java.lang.UnsupportedClassVersionError: ... class file version 65.0,
this version of the Java Runtime only recognizes class file versions up to 61.0
```

编译不报错、启动才报错，是最容易卡住的一天。所以第一步先固化 JDK。

### 步骤 1.2 确认 Maven 离线可用

**具体操作**

```powershell
Select-String -Path $env:USERPROFILE\.m2\settings.xml -Pattern "localRepository"
```

**方法**：确认 `localRepository` 指向哪个目录（本机是 `D:/maven-repository`，IDEA 侧另用 `C:\Users\l\.m2\repository`）。

**作用**：后续所有命令都用 `-o`（离线），避免网络抖动导致构建随机失败；也让验证结果只反映代码变化。

### 步骤 1.3 建立包结构

**具体操作**

```
domain/tool/            接口与 DTO（无任何 Spring 注解，纯 POJO）
domain/tool/dto/        每组工具的入参与出参 record
domain/geo/             几何计算
tool/application/       注册表、执行保护、缓存、调用服务
tool/infrastructure/mock/      8 个工具的演示实现
tool/infrastructure/persistence/   MyBatis Mapper
tool/infrastructure/search/        全文检索抽象
tool/api/               REST 控制器
tool/api/dto/           HTTP 响应 record
```

**作用**：把「铁律」写进目录结构——`domain` 不依赖 Spring，`infrastructure` 才碰数据库和外部 HTTP，`api` 只做参数接收和响应包装。这样将来把 Mock 换成真实数据源，只改 `infrastructure/mock`，接口和 DTO 一行不动。

---

## 第二部分：数据库表怎么建

### 步骤 2.1 写通用 DDL（V13）

**具体操作**：新建 `src/main/resources/db/migration/V13__travel_tools_and_spatial_data.sql`，四张表全部用纯 `CREATE TABLE` + 独立 `CREATE INDEX`，**不写内联索引、不写内联外键**。

**方法**：关键在于**不用 `POINT` 类型**，改用两列数值：

```sql
latitude  DECIMAL(10,7) NOT NULL,
longitude DECIMAL(10,7) NOT NULL,
CONSTRAINT ck_attractions_latitude  CHECK (latitude  BETWEEN -90  AND 90),
CONSTRAINT ck_attractions_longitude CHECK (longitude BETWEEN -180 AND 180),
```

**作用**：H2 的 `MODE=MySQL` **不支持 `POINT` 类型**，实测报错：

```
Caused by: org.h2.jdbc.JdbcSQLNonTransientException: Unknown data type: "POINT"
Error Code: 50004, SQL State: HY004
Location: db/migration/V13__travel_tools_and_spatial_data.sql, Line: 11
```

如果 V13 里写了 `POINT NOT NULL SRID 4326`，`mvn test` 会在 Flyway 阶段直接崩，54 个 error 全指向这里。拆成「数值列 + 后续 ALTER」后，H2 和 MySQL 走同一套迁移流程。

四张表字段（节选关键列）：

| 表 | 关键字段 |
| --- | --- |
| `attractions` | `id` / `name` / `city` / `address` / `category` / `tags JSON` / `open_info` / `play_duration` / `ticket` / `latitude` / `longitude` / `reservation_required` / `closed_notice` / `source_id` / `source_name` |
| `hotels` | 同构，另有 `location`（位置描述文字）/ `price_per_night` / `score` / `recommend_reason` / `booking_url` |
| `tool_calls` | `conversation_id` / `message_id` / `user_id` / `tool_name` / `request_param JSON` / `response_body JSON` / `status` / `cost_ms` / `degraded` / `degrade_reason` / `error_message` |
| `source_evidences` | `ref_type` / `ref_id` / `tool_call_id` / `source_name` / `source_url` / `query_time` / `expires_at` / `degraded` / `disclaimer` / `raw_response_json` |

### 步骤 2.2 把 MySQL 专属能力单独放（V14）

**具体操作**：新建目录 `src/main/resources/db/migration-mysql/`，写 `V14__mysql_spatial_and_fulltext_indexes.sql`：

```sql
ALTER TABLE attractions
    ADD COLUMN location POINT GENERATED ALWAYS AS (POINT(longitude, latitude)) STORED NOT NULL;
ALTER TABLE attractions ADD SPATIAL INDEX idx_attractions_location (location);
ALTER TABLE attractions ADD FULLTEXT INDEX ftx_attractions_name (name, address) WITH PARSER ngram;
```

hotels 表同构（`point` 列 + `idx_hotels_point` + `ftx_hotels_name`）。

**方法**：用**生成列**而不是业务列。`POINT(longitude, latitude)` 由经纬度自动派生，业务代码永远只写 `latitude` / `longitude` 两列。

**作用**：经纬度是唯一写入源，不可能出现「坐标改了、POINT 忘更新」的数据不一致。这里还有个坑要避开：**MySQL 生成列表达式不能调用 `ST_SRID`**（被判定为非确定性函数），所以只能生成裸 `POINT`，SRID 在查询侧用 `ST_SRID(...)` 标注。

### 步骤 2.3 按数据库类型切换迁移目录

**具体操作**：新建 `config/FlywayVendorConfig.java`：

```java
@Bean
public FlywayConfigurationCustomizer flywayVendorLocations(DataSource dataSource) {
    return configuration -> {
        String product = detectProductName(dataSource);
        List<String> locations = isMySql(product)
                ? List.of(BASE_LOCATION, MYSQL_LOCATION)
                : List.of(BASE_LOCATION);
        configuration.locations(locations.toArray(String[]::new));
    };
}

static boolean isMySql(String productName) {
    String lower = productName == null ? "" : productName.toLowerCase(Locale.ROOT);
    return lower.contains("mysql") || lower.contains("mariadb");
}
```

**方法**：读 `DatabaseMetaData.getDatabaseProductName()`，MySQL 时加载两个目录，其他库只加载基础目录。

**作用**：为什么不用 Flyway 自带的厂商后缀（`V14__xxx.sql.mysql.sql`）？**实测无效**——H2 不在 Flyway 的已知厂商列表里，后缀不参与匹配，H2 依然会执行那份含 `POINT` 的脚本，报同样的错。所以只能自己在 Java 侧切目录。

顺带在 `application-prod.yml` 里补一行兜底：

```yaml
spring:
  flyway:
    locations: classpath:db/migration
```

### 步骤 2.4 迁移失败后的清理流程（必须掌握）

**具体操作**：

```sql
-- 1) 删掉半建成的表
drop table if exists source_evidences;
drop table if exists tool_calls;
drop table if exists hotels;
drop table if exists attractions;
-- 2) 删掉已插入的工具权限
delete from sys_role_permission
 where permission_id in (select id from sys_permission where code like 'tool.%');
delete from sys_permission where code like 'tool.%';
-- 3) 删掉历史记录行
delete from flyway_schema_history where version = '13';
```

然后 `mvn clean test`。

**作用**：**MySQL 的 DDL 不回滚**。Flyway 迁移失败时，已经执行的 `CREATE TABLE` 会留在库里，重跑就报 `Table 'attractions' already exists`；权限行已插入就报 `Duplicate entry 'tool.attraction' for key 'sys_permission.uk_sys_permission_code'`；改过内容还会报 `Migration checksum mismatch for migration version 13 -> Applied to database : -612754666 / Resolved locally : -1277471537`。

三个坑我都踩过一遍，所以清理必须三件事一起做。

另外：改迁移目录后**必须 `mvn clean test`**，否则 `target/classes/db/migration/` 残留旧文件名会报 `Found more than one migration with version 14`。

### 步骤 2.5 注册 8 个工具权限点

**具体操作**：在 V13 末尾插入权限并授权：

```sql
INSERT INTO sys_permission (code, name, category, description, sort_order, built_in) VALUES
  ('tool.attraction', '查询景点工具', '旅行工具', '...', 100, 0),
  ('tool.transport',  '查询交通工具', '旅行工具', '...', 101, 0),
  ('tool.hotel',      '查询住宿工具', '旅行工具', '...', 102, 0),
  ('tool.weather',    '查询天气工具', '旅行工具', '...', 103, 0),
  ('tool.restaurant', '查询餐饮工具', '旅行工具', '...', 104, 0),
  ('tool.route',      '路径矩阵工具', '旅行工具', '...', 105, 0),
  ('tool.evidence',   '查看数据来源', '旅行工具', '...', 106, 0),
  ('tool.audit',      '审计工具调用', '旅行工具', '...', 107, 0);

-- 前 7 个授给三种角色，审计只给管理员
INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r CROSS JOIN sys_permission p
 WHERE p.code IN ('tool.attraction','tool.transport','tool.hotel','tool.weather',
                  'tool.restaurant','tool.route','tool.evidence')
   AND r.code IN ('USER','ADMIN','SUPER_ADMIN');

INSERT INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r CROSS JOIN sys_permission p
 WHERE p.code = 'tool.audit' AND r.code IN ('ADMIN','SUPER_ADMIN');
```

**作用**：工具接口不能只靠 `authenticated()` 放行——那样任何登录用户都能调所有工具。挂权限点后，未来要限制「普通用户不能查酒店」只需改角色授权表，不用改代码。

注意 `built_in = 0`：这些是业务权限，不是内置权限。相应地 `DatabaseMigrationTest` 里「内置权限数」保持 15，「权限总数」从 17 改成 25。

---

## 第三部分：领域模型与统一契约

### 步骤 3.1 定义工具接口

**具体操作**：`domain/tool/TravelTool.java`：

```java
public interface TravelTool<Q, R> {
    String name();
    ToolResult<R> execute(Q request);
}
```

**方法**：签名与技术方案 4.4 节**逐字一致**。

**作用**：Agent 侧按字符串名调用，签名一变 C 侧编排就崩。把接口固定死，8 个实现类各自泛型参数化（`TravelTool<WeatherRequest, WeatherForecast>`），编译期就能检查入参出参是否匹配。

### 步骤 3.2 集中管理工具名

**具体操作**：`domain/tool/ToolNames.java` 8 个常量：

```java
public static final String SEARCH_ATTRACTIONS   = "search_attractions";
public static final String GET_ATTRACTION_DETAIL = "get_attraction_detail";
public static final String SEARCH_TRANSPORT     = "search_transport";
public static final String SEARCH_HOTELS        = "search_hotels";
public static final String GET_WEATHER          = "get_weather";
public static final String SEARCH_RESTAURANTS   = "search_restaurants";
public static final String GET_ROUTE_MATRIX     = "get_route_matrix";
public static final String CHECK_RESERVATION    = "check_reservation";
```

**作用**：这 8 个字符串是对外契约，散落在 8 个实现类里各自写一遍，改一个名字必然漏一处。集中定义一次，实现类、控制器、编排代码都引用常量。

### 步骤 3.3 定义统一返回包装

**具体操作**：`domain/tool/ToolResult.java`：

```java
public record ToolResult<T>(T data, ToolProvenance provenance, List<String> warnings) {
    public static <T> ToolResult<T> ok(T data, ToolProvenance provenance);
    public static <T> ToolResult<T> ok(T data, ToolProvenance provenance, List<String> warnings);
    public static <T> ToolResult<T> degraded(T data, ToolProvenance provenance, List<String> warnings);
    public boolean isDegraded();
}
```

**作用**：需求文档要求「外部数据源不可用时降级处理并标注来源与有效期」。这意味着**失败不能抛异常**——一抛异常，上游排期逻辑就断了。所以失败也走同一个返回类型，用 `provenance.degraded()` 表达状态，上游照样拿到数据（哪怕是空列表）继续算。

### 步骤 3.4 定义来源标注

**具体操作**：`domain/tool/ToolProvenance.java`：

```java
public record ToolProvenance(
        String sourceName,       // "高德地图" / "和风天气" / "本地演示数据"
        String sourceUrl,
        Instant queryTime,       // 本次查询时刻
        Instant expiresAt,       // 视为有效的截止时刻
        boolean degraded,
        ToolDegradeReason degradeReason,
        String disclaimer) {

    public static final String PRICE_DISCLAIMER = "价格与库存实时变动，请以实际预订页面为准";
    public static ToolProvenance fresh(String sourceName, Instant queryTime, Instant expiresAt);
    public static ToolProvenance priced(...);   // 带价格免责文案
    public static ToolProvenance degraded(String sourceName, ToolDegradeReason reason, Instant queryTime);
}
```

**作用**：需求文档原话是「所有实时事实数据标注来源和更新时间，不把模型生成内容当作实时事实；对航班、酒店和门票价格明确提示以实际预订页面为准」。这个 record 就是那句话的代码化——前端拿它渲染来源角标、有效期提示、降级提示。

### 步骤 3.5 定义降级原因枚举

**具体操作**：`domain/tool/ToolDegradeReason.java`：

```java
NONE("数据正常"),
TIMEOUT("外部接口超时"),
CIRCUIT_OPEN("外部接口已熔断"),
RATE_LIMITED("外部接口调用受限"),
SOURCE_ERROR("外部数据源返回错误"),
NOT_CONFIGURED("未配置数据源，使用演示数据"),
STALE_CACHE("返回的是已过期的缓存数据");
```

**作用**：把「未接入真实数据源」和「真实接口挂了」区分开。前者是开发阶段必然出现，后者是线上故障——两者的处理动作完全不同，混成一个 `degraded=true` 就没法运维。

### 步骤 3.6 定义 8 组 DTO

**具体操作**：`domain/tool/dto/` 下 16 个 record（8 入参 + 8 出参），全部在紧凑构造器里做规范化。

以 `AttractionSearchRequest` 为例：

```java
public record AttractionSearchRequest(
        String city, LocalDate date, List<String> styles,
        Integer maxDurationHours, Integer limit) {

    public AttractionSearchRequest {
        city = city == null ? "" : city.trim();
        styles = styles == null ? List.of() : styles.stream()
                .filter(s -> s != null && !s.isBlank()).map(String::trim).toList();
        limit = limit == null || limit <= 0 ? 20 : Math.min(limit, 50);
    }
}
```

`WeatherRequest` 在构造器里直接处理区间问题：

```java
public WeatherRequest {
    city = city == null ? "" : city.trim();
    if (startDate != null && endDate != null && endDate.isBefore(startDate)) { /* 互换 */ }
    if (startDate != null && endDate != null && endDate.isAfter(startDate.plusDays(14))) {
        endDate = startDate.plusDays(14);   // 需求文档规定最长 15 天
    }
}
```

**作用**：DTO 自己保证自己合法。8 个工具、2 个控制器、无数测试都构造这些对象，把规范化放在紧凑构造器里只需写一次，调用方永远拿到干净数据。若放到 Service 里做，迟早有路径漏掉。

注意 `limit` 上限 50——外部接口按条数计费，不限上限迟早被一个 `limit=99999` 打穿。

---

## 第四部分：8 个工具的实现

### 通用实现步骤（8 个工具都一样）

**具体操作**：每个工具类照这个骨架写：

```java
@Component
public class GetWeatherTool implements TravelTool<WeatherRequest, WeatherForecast> {

    @Override
    public String name() {
        return ToolNames.GET_WEATHER;
    }

    @Override
    public ToolResult<WeatherForecast> execute(WeatherRequest request) {
        // 1) 校验入参
        if (request == null || request.city().isBlank()) {
            return ToolResult.degraded(null,
                    MockProvenance.of("天气"), List.of("查询城市不能为空"));
        }
        // 2) 走演示数据，返回带溯源的结果
        WeatherForecast forecast = MockCatalog.weather(request.city(), request.startDate(), request.endDate());
        return ToolResult.degraded(forecast,
                MockProvenance.of("天气"), MockProvenance.warning("天气"));
    }
}
```

**方法**：`@Component` 让 Spring 自动收进注册表；`name()` 返回常量；`execute()` **永不抛异常**，任何异常路径都返回 `degraded`。

**作用**：`@Component` + 构造器注入 `List<TravelTool<?, ?>>` = 新增工具零配置。删掉这个类，注册表自动少一项，编排代码不用改。

### 各工具的关键处理

| 工具 | 关键实现点 | 对应需求 |
| --- | --- | --- |
| `SearchAttractionsTool` | 按城市 + 风格标签筛选；未知城市返回空列表 + 告警而非报错 | FR-3.1 |
| `GetAttractionDetailTool` | 按主键查；不存在时 `data=null` + 告警；返回门票、开放时间、预约要求、建议时长、临时闭园 | FR-3.2 |
| `SearchTransportTool` | `sortBy` 参数切两种排序：`TIME_FIRST` 按总时长、`PRICE_FIRST` 按价格；无直达线路返回空 + 告警；`disclaimer` 固定为「以实际预订页面为准」 | FR-3.3 |
| `GetRouteMatrixTool` | 起点 × 终点两两组合；`MAX_POINTS = 25`，**超出直接抛 `IllegalArgumentException`**；`REACHABLE_METERS = 300_000`，远距离标 `reachable=false` | FR-3.4 |
| `search_transport` 的本地段 | 包车 / 打车 / 公交地铁 / 景区直通车 | FR-3.5 |
| `SearchHotelsTool` | 按 `maxPricePerNight` 与 `facilities` 过滤；`recommendReason` 透传数据源原文，**不自造文案** | FR-3.6 |
| `GetWeatherTool` | 逐日预报 + 穿衣建议 + 降雨提示 + 恶劣天气提示 | FR-3.7 |
| `SearchRestaurantsTool` | 按 `dietary` 过滤（不吃辣 / 清真 / 素食）；按 `anchorLatitude/anchorLongitude` + `maxDistanceMeters` 做顺路裁剪 | FR-3.8 |
| `CheckReservationTool` | 需预约但未给渠道时返回渠道信息；周一闭馆时 `visitable=false` | FR-3.2 补充 |

### 一个必须注意的实现细节

`GetRouteMatrixTool` 原本写的是：

```java
List<GeoPoint> origins = request.origins().stream().limit(MAX_POINTS).toList();  // ❌
```

**问题**：静默截断。用户传 30 个点，只算前 25 个，返回的矩阵看起来正常，实际上少了 5 个点——这种 bug 极难发现。

**改成**：

```java
if (request.origins().size() > MAX_POINTS || request.destinations().size() > MAX_POINTS) {
    throw new IllegalArgumentException("坐标点数量超出上限，单次最多 " + MAX_POINTS + " 个起点与 " + MAX_POINTS + " 个终点");
}
```

**作用**：宁可报错也不要给一份不完整的矩阵。上层怎么处理由调用方决定，但「我算漏了」这件事必须让人知道。

---

## 第五部分：容错层（超时熔断限流缓存）

### 步骤 5.1 工具注册表

**具体操作**：`tool/application/ToolRegistry.java`：

```java
@Component
public class ToolRegistry {
    private final Map<String, TravelTool<?, ?>> tools;

    public ToolRegistry(List<TravelTool<?, ?>> toolList) {
        Map<String, TravelTool<?, ?>> map = new HashMap<>();
        for (TravelTool<?, ?> tool : toolList) {
            TravelTool<?, ?> previous = map.put(tool.name(), tool);
            if (previous != null) {
                throw new IllegalStateException("工具名称重复注册: " + tool.name());
            }
        }
        this.tools = Map.copyOf(map);
    }

    public Optional<TravelTool<?, ?>> find(String name);
    public boolean contains(String name);
    public Set<String> names();
}
```

**方法**：Spring 注入 `List<TravelTool<?, ?>>` 拿到全部实现，按 `name()` 建索引；重名在**构造时**抛异常。

**作用**：重名若不在启动时拦，运行期就会「调 `get_weather` 却执行了别的工具」——这种问题排查起来极痛。启动即失败，是最便宜的防御。`Map.copyOf` 保证外部拿到的集合不可变，防止有人运行时偷偷塞工具进来。

### 步骤 5.2 执行保护（熔断 + 限流）

**具体操作**：`tool/application/ToolExecutionGuard.java`，常量先定死：

```java
private static final int  FAILURE_THRESHOLD  = 5;      // 连续失败几次熔断
private static final long COOLDOWN_SECONDS   = 30L;    // 熔断持续多久
private static final int  PERMITS_PER_SECOND = 5;      // 每秒最多调几次
```

主流程：

```java
public <T> ToolResult<T> call(String toolName, String fallback,
                              Supplier<ToolResult<T>> supplier, T empty) {
    Instant now = Instant.now();
    if (isCircuitOpen(toolName, now)) {
        return degraded(toolName, fallback, ToolDegradeReason.CIRCUIT_OPEN, empty, null);
    }
    if (!acquire(toolName, now)) {
        return degraded(toolName, fallback, ToolDegradeReason.RATE_LIMITED, empty, null);
    }
    try {
        ToolResult<T> result = supplier.get();
        recordSuccess(toolName);
        return result;
    } catch (RuntimeException ex) {
        recordFailure(toolName, now);
        return degraded(toolName, fallback, classify(ex), empty, ex.getMessage());
    }
}
```

异常归类：

```java
private ToolDegradeReason classify(Throwable error) {
    Throwable cursor = error;
    while (cursor != null) {
        if (cursor instanceof java.net.http.HttpTimeoutException
                || cursor instanceof java.net.SocketTimeoutException
                || cursor instanceof java.util.concurrent.TimeoutException) {
            return ToolDegradeReason.TIMEOUT;
        }
        if (cursor instanceof java.net.ConnectException
                || cursor instanceof java.io.IOException) {
            return ToolDegradeReason.SOURCE_ERROR;
        }
        cursor = cursor.getCause();
    }
    return ToolDegradeReason.SOURCE_ERROR;
}
```

**作用**：

1. **熔断**——外部接口连续 5 次失败后，30 秒内不再尝试，直接返回降级。避免一个挂掉的数据源把线程池全占死（雪崩）。
2. **限流**——每秒最多 5 次。外部接口按调用计费，也有限 QPS，不加这道闸迟早被封。
3. **异常归类走异常链**——外部调用统一包成 `Supplier`，受检异常被实现类转成 `RuntimeException`，所以必须沿 `getCause()` 一路找，才能判断出「其实是超时」。

### 步骤 5.3 降级结果必须保留原始错误

**具体操作**：

```java
private <T> ToolResult<T> degraded(String toolName, String fallback,
                                   ToolDegradeReason reason, T empty, String detail) {
    List<String> warnings = new ArrayList<>();
    if (detail != null && !detail.isBlank()) {
        warnings.add(detail);          // 先放原始错误
    }
    warnings.add(reason.description()); // 再放归类说明
    log.warn("工具调用降级: tool={}, reason={}, detail={}", toolName, reason, detail);
    ...
}
```

**作用**：代码注释里写明了理由——「运维排查时『数据源炸了』比『数据源返回错误』有用得多」。如果只返回 `reason.description()`，排查时只能看到「外部数据源返回错误」，完全不知道是 DNS 挂了、证书过期还是返回了 500。保留原始信息，前端也能把它展示给用户，说明这次为什么是降级数据。

### 步骤 5.4 结果缓存与 TTL

**具体操作**：`tool/application/ToolCacheTtl.java` 定义每个工具的缓存时长：

```java
public static final Duration ATTRACTION  = Duration.ofHours(1);    // 景点，变化慢
public static final Duration HOTEL       = Duration.ofMinutes(30);
public static final Duration RESTAURANT  = Duration.ofHours(2);
public static final Duration WEATHER     = Duration.ofMinutes(15); // 天气，变化快
public static final Duration TRANSPORT   = Duration.ofMinutes(10);
public static final Duration ROUTE_MATRIX= Duration.ofHours(12);   // 矩阵，几乎不变
public static final Duration RESERVATION = Duration.ofHours(6);
```

`ToolResultCache`（`tool/application/ToolResultCache.java`）：

```java
private static final int MAX_ENTRIES = 2048;
public void put(String key, ToolResult<?> value, Duration ttl);
public Optional<CacheEntry> get(String key);
public record CacheEntry(ToolResult<?> value, Instant expiresAt) {
    public boolean stale() { ... }   // 过期但不丢弃
}
```

**作用**：TTL 按数据变化速度定，不是随手写。需求文档要求「提示信息有效期」，所以**每个工具必须有明确 TTL，不允许无限期缓存**。过期的条目标记 `stale` 而不是直接删——外部接口挂了的时候，一份 20 分钟前的天气比什么都没有有用，但要明确标注 `STALE_CACHE`。

### 步骤 5.5 全文检索抽象

**具体操作**：

```java
// tool/application/SearchService.java
public interface SearchService {
    List<Long> searchAttractionIds(String keyword, String city, int limit);
    List<Long> searchHotelIds(String keyword, String city, int limit);
    boolean available();
}
```

`MySqlSearchService` 用 `@Service @Primary`，内嵌 Mapper：

```java
@Select("""
        SELECT id FROM attractions
        WHERE MATCH(name, address) AGAINST (#{keyword} IN BOOLEAN MODE)
        <if test="city != null">AND city = #{city}</if>
        ORDER BY MATCH(name, address) AGAINST (#{keyword} IN BOOLEAN MODE) DESC
        LIMIT #{limit}
        """)
```

任何 `RuntimeException` 都 catch 成 `List.of()` + `log.warn`；`InMemorySearchService` 作为兜底（`available()` 返回 false）。

**方法**：技术方案明确写了「全文检索用 MySQL FULLTEXT + ngram，**暂缓 Elasticsearch**，搜索能力封装为 `SearchService` 接口」。

**作用**：封装成接口有两点好处——其一，将来真的上 ES 只需加一个实现类；其二，`MAX_LIMIT = 50` 的限制写在实现里，防止调用方传超大 limit 让 `MATCH ... AGAINST` 扫全表。

---

## 第六部分：调用落库与溯源

### 步骤 6.1 调用上下文

**具体操作**：`tool/application/ToolInvocationContext.java`：

```java
public final class ToolInvocationContext {
    private final Long userId, conversationId, messageId;
    private final String toolName;
    private Long toolCallId;                        // 执行后回填

    public static ToolInvocationContext ofUser(long userId, String toolName);
    public static ToolInvocationContext ofMessage(long userId, String toolName,
                                                  Long conversationId, Long messageId);
    void attachToolCallId(Long id);                 // 包私有
}
```

**作用**：工具执行前主键还不存在，执行后才由数据库回填。这个可变字段是「先执行、后落库」链条上的必要一环。`attachToolCallId` 设成包私有，只有同包的 `ToolInvocationService` 能改，外部改不了。

### 步骤 6.2 唯一写入口

**具体操作**：`tool/application/ToolInvocationService.java`：

```java
@Transactional(rollbackFor = Exception.class)
public <Q, R> ToolResult<R> invoke(ToolInvocationContext context, Q request) {
    TravelTool<Q, R> tool = requireTool(context.toolName());
    long started = System.nanoTime();
    ToolResult<R> result;
    try {
        result = tool.execute(request);
        if (result == null) {
            result = ToolResult.degraded(null,
                    degradedProvenance(context.toolName(), ToolDegradeReason.SOURCE_ERROR),
                    List.of("工具返回空结果"));
        }
    } catch (BusinessException ex) {
        throw ex;                                    // 业务异常继续上抛
    } catch (RuntimeException ex) {
        log.warn("工具执行异常，按降级返回: tool={}, cause={}", context.toolName(), ex.getMessage());
        result = ToolResult.degraded(null,
                degradedProvenance(context.toolName(), ToolDegradeReason.SOURCE_ERROR),
                List.of("工具执行失败：" + safeMessage(ex)));
    }
    int costMs = (int) ((System.nanoTime() - started) / 1_000_000L);
    persist(context, request, result, costMs);
    return result;
}
```

`persist` 里：

```java
try {
    toolCallMapper.insertCall(params);
    Object generatedId = params.get("id");
    if (generatedId instanceof Number number && context.toolCallId() == null) {
        context.attachToolCallId(number.longValue());
        persistEvidence(context, result);
    }
} catch (RuntimeException ex) {
    log.warn("工具调用记录写入失败，不影响业务返回: tool={}, cause={}",
            context.toolName(), ex.getMessage());
}
```

**作用**：

- `@Transactional(rollbackFor = Exception.class)`：需求文档要求「`tool_calls` 与 `source_evidences` 与业务操作**同事务提交**，保证可审计」。两条写入必须原子。
- `BusinessException` 单独 catch 后 rethrow：参数错误这类业务异常应该让用户看到 400，不能悄悄降级成「工具返回空」。
- `persist` 整体包 try/catch：记录写入失败不应让用户的查询直接失败。这是「审计重要，但不比业务更重要」的取舍，日志里留痕。
- 计时用 `System.nanoTime()` 不用 `currentTimeMillis()`：纳秒单调时钟，不受系统时间调整影响。

### 步骤 6.3 状态判定

**具体操作**：

```java
private static String statusOf(ToolResult<?> result, int costMs) {
    if (result == null)                        return "FAILED";
    if (!result.isDegraded())                  return "SUCCESS";
    if (result.degradeReason() == ToolDegradeReason.TIMEOUT) return "TIMEOUT";
    if (result.data() == null)                 return "FAILED";
    return "SUCCESS";   // 降级但有兜底数据，仍算成功
}
```

**作用**：这里我改过一次。最初写成 `return costMs > 0 ? "FAILED" : "SUCCESS"`，结果「降级但拿到了兜底数据」全被记成 `FAILED`——那样 `status` 字段就失去意义了。真正的判据是**有没有数据**，不是耗时。

### 步骤 6.4 溯源证据落库

**具体操作**：`persistEvidence`：

```java
params.put("refType", "tool_call");
params.put("refId", context.toolCallId());
params.put("toolCallId", context.toolCallId());
params.put("sourceName", provenance.sourceName());
params.put("queryTime", toTimestamp(provenance.queryTime()));
params.put("expiresAt", toTimestamp(provenance.expiresAt()));
params.put("degraded", provenance.degraded());
params.put("disclaimer", provenance.disclaimer());
params.put("rawResponse", truncate(serialize(summarize(result)), 60000));
```

**方法**：`truncate(..., 60000)` 限制原始响应大小；时间用 `toTimestamp` 统一转 `LocalDateTime.ofInstant(instant, ZoneOffset.UTC)`。

**作用**：`raw_response_json` 存的是「摘要 + 前 50 条数据预览」而不是完整响应。完整响应可能有几 MB，全存进去表会迅速膨胀；摘要足够回答「这次到底查到了什么」这个审计问题。

---

## 第七部分：HTTP 接口

### 步骤 7.1 工具目录接口

**具体操作**：`tool/api/ToolCatalogController.java`：

```java
@RestController
@RequestMapping("/api/v1/tools")
@Tag(name = "旅行工具-景点与交通")
public class ToolCatalogController {

    @PostMapping("/attractions/search")
    @PreAuthorize("hasAuthority('tool.attraction')")
    public ApiResponse<ToolResult<List<AttractionSummary>>> searchAttractions(
            @RequestBody AttractionSearchRequest request) {
        long userId = userProvider.require().id();
        return ApiResponse.ok(invocationService.invoke(
                ToolInvocationContext.ofUser(userId, ToolNames.SEARCH_ATTRACTIONS), request));
    }
}
```

同前缀另有 `POST /attractions/detail`、`/transport/search`、`/restaurants/search`、`/reservations/check`、`GET /names`。

**作用**：每个方法做且只做三件事——取当前用户、拼上下文、调一个服务。业务全在工具层，控制器不写任何判断逻辑，这样 `@WebMvcTest` 才好测。

注意 `userProvider.require().id()`：`AuthenticatedUser` 是 record，取主键用 `.id()` 而不是 `.userId()`，这是踩过的坑。

### 步骤 7.2 规划类工具接口

**具体操作**：`tool/api/ToolPlanningController.java`：`POST /hotels/search`、`POST /weather`、`POST /routes/matrix`。

**作用**：按用途拆成两个控制器。工具多了以后单个类会过长，checkstyle 的行数上限会先撑不住。

### 步骤 7.3 证据与审计接口

**具体操作**：`tool/api/ToolEvidenceController.java`：

```java
@GetMapping("/trips/{tripId}/sources")
@PreAuthorize("hasAuthority('tool.evidence')")
public ApiResponse<TripSourceResponse> tripSources(@PathVariable long tripId) {
    long userId = userProvider.require().id();
    travelPlanService.requireVisible(userId, tripId);      // 归属校验
    List<EvidenceItemResponse> items =
            invocationService.findEvidenceItems(REF_TYPE_TRAVEL_PLAN, tripId);
    return ApiResponse.ok(new TripSourceResponse(tripId, items, items.size()));
}

@GetMapping("/tools/calls/{toolCallId}/evidence")
@PreAuthorize("hasAuthority('tool.attraction')")
public ApiResponse<ToolCallEvidenceResponse> callEvidence(@PathVariable long toolCallId) {
    long userId = userProvider.require().id();
    if (!invocationService.ownedByUser(userId, toolCallId)) {
        throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "工具调用记录不存在");
    }
    ...
}
```

**作用**：两个归属校验，缺一不可。

- `/trips/{tripId}/sources`：先调 `travelPlanService.requireVisible`，复用 RBAC 的行程数据权限（含部门数据范围）。
- `/tools/calls/{id}/evidence`：不属于自己的调用记录**返回 404 而不是 403**。403 等于告诉攻击者「这个 id 存在但不归你」，可以拿来枚举；404 什么都不泄露。

### 步骤 7.4 响应全部用具体 record

**具体操作**：`tool/api/dto/` 下五个 record：

```java
public record EvidenceItemResponse(long id, String refType, long refId, Long toolCallId,
        String sourceName, String sourceUrl, Instant queryTime, Instant expiresAt,
        boolean degraded, String disclaimer) {}

public record ToolCallItemResponse(long id, String toolName, long userId,
        Long conversationId, Long messageId, Object requestParam, String status,
        int costMs, boolean degraded, String degradeReason, String errorMessage,
        Instant createTime) {}

public record PageResponse<T>(List<T> items, long total, int page, int size) {}
public record TripSourceResponse(long tripId, List<EvidenceItemResponse> items, int total) {}
public record ToolCallEvidenceResponse(long toolCallId, List<EvidenceItemResponse> items, int total) {}
```

**作用**：这里踩过一个坑。最初这些接口返回 `ApiResponse<Map<String, Object>>`，OpenAPI 只能生成 `Record<string, unknown>`，前端拿到的类型没有任何字段提示，写代码全靠翻文档。换成具体 record 后，OpenAPI 生成 `ApiResponsePageResponseToolCallItemResponse` 这类具名类型，前端 `schema.ts` 直接从 124 个类型涨到 130 个，`item.toolName` 有自动补全。

---

## 第八部分：把行程生成接进工具层

这一部分是整块工作里最容易被忽略、但影响最大的一环。

### 问题发现

**现象**：`POST /api/v1/trips/plan` 生成行程成功（`savedPlanId=2`），但 `GET /api/v1/trips/2/sources` 返回：

```json
{"tripId":2,"items":[],"total":0}
```

`travel.tool_calls` 表总数始终不变——生成行程**没有写任何调用记录**。

**根因**：`itinerary/application/TravelAgentService.java` 走的是 `travelDataGateway.collect(request)`，而实现类 `itinerary/infrastructure/tool/ExternalTravelDataService.java` 直接调 `AmapClient.findAttractions(city)` / `QWeatherClient.forecast(location)`，**完全绕开** `ToolInvocationService`。

**后果**：违反需求文档「`tool_calls` 与 `source_evidences` 与业务操作同事务提交，保证可审计」。用户看到的行程没有任何来源追溯，整块工具工作等于白做。

### 步骤 8.1 在网关上补 userId 与调用主键

**具体操作**：`itinerary/application/TravelDataGateway.java`：

```java
public interface TravelDataGateway {
    TravelContext collect(TripRequest request);

    default TravelContext collect(Long userId, TripRequest request) {
        return collect(request);          // 默认忽略 userId
    }

    record TravelContext(
            List<AttractionFact> attractions,
            List<WeatherFact> weather,
            List<ToolEvidence> evidences,
            List<String> warnings,
            List<Long> toolCallIds) {     // ← 新增

        public TravelContext {
            toolCallIds = toolCallIds == null ? List.of() : List.copyOf(toolCallIds);
        }

        public TravelContext(List<AttractionFact> a, List<WeatherFact> w,
                             List<ToolEvidence> e, List<String> s) {
            this(a, w, e, s, List.of());  // 兼容旧调用方
        }
    }
}
```

**作用**：为什么是 `List<Long>` 而不是单个 `Long`？因为**一次规划会调两个工具**（景点 + 天气）。我第一版写的是单个 `Long firstToolCallId`，结果实测：

```
plan code=0 tripId=4
sources total=1        ← 只关联上天气那条，景点那条丢了
```

改成列表后：

```
plan code=0 tripId=5
sources total=2
   - travel_plan refId=5 toolCallId=43 source=本地演示数据
   - travel_plan refId=5 toolCallId=44 source=本地演示数据
```

四点五参构造器保留，是为了不破坏原有 4 参调用点（`PlanningResult` 的旧构造、若干测试）。

### 步骤 8.2 重写数据服务，改走工具层

**具体操作**：`itinerary/infrastructure/tool/ExternalTravelDataService.java` 整份重写：

```java
@Component
public class ExternalTravelDataService implements TravelDataGateway {

    private final ToolInvocationService invocationService;

    public ExternalTravelDataService(ToolInvocationService invocationService) {
        this.invocationService = invocationService;
    }

    @Override
    public TravelContext collect(TripRequest request) {
        return collect(null, request);
    }

    @Override
    public TravelContext collect(Long userId, TripRequest request) {
        List<Long> toolCallIds = new ArrayList<>();

        for (String city : request.destinations()) {
            ToolCallOutcome<List<AttractionSummary>> outcome =
                    searchAttractions(userId, city, warnings);
            if (outcome.toolCallId() != null) {
                toolCallIds.add(outcome.toolCallId());
            }
            ...
        }

        ToolCallOutcome<WeatherForecast> weatherOutcome =
                queryWeather(userId, firstCity, request.startDate(), warnings);
        if (weatherOutcome.toolCallId() != null) {
            toolCallIds.add(weatherOutcome.toolCallId());
        }
        ...
        return new TravelContext(List.copyOf(attractions), weather,
                List.copyOf(evidences), List.copyOf(warnings), List.copyOf(toolCallIds));
    }

    private ToolCallOutcome<List<AttractionSummary>> searchAttractions(
            Long userId, String city, List<String> warnings) {
        long ownerId = userId == null ? 0L : userId;
        ToolInvocationContext context =
                ToolInvocationContext.ofUser(ownerId, ToolNames.SEARCH_ATTRACTIONS);
        try {
            ToolResult<List<AttractionSummary>> result = invocationService.invoke(
                    context, new AttractionSearchRequest(city, null, List.of(), null, 20));
            if (result.warnings() != null) {
                warnings.addAll(result.warnings());
            }
            List<AttractionSummary> data = result.data() == null ? List.of() : result.data();
            return new ToolCallOutcome<>(data, context.toolCallId(), sourceNameOf(result));
        } catch (RuntimeException exception) {
            log.warn("景点工具调用失败 city={} cause={}", city, exception.getMessage());
            warnings.add(city + "景点查询失败，已使用演示数据");
            return new ToolCallOutcome<>(List.of(), context.toolCallId(), null);
        }
    }

    private record ToolCallOutcome<T>(T data, Long toolCallId, String sourceName) {}
}
```

**作用**：

- 工具层负责超时、熔断、降级、落库，这里只做「工具结果 → 行程事实」的翻译。
- 工具不可用时会自己返回降级结果，所以**演示数据兜底仍然保留**，保证行程一定能生成。
- `userId == null` 时用 `0L`，调用记录仍会写入，只是归属为空——这是为了兼容内部调用场景。

### 步骤 8.3 在服务层传递 userId

**具体操作**：`itinerary/application/TravelAgentService.java`：

```java
public PlanningResult plan(String message) {
    return plan(message, null);
}

public PlanningResult plan(String message, Long userId) {
    ...
    TravelContext context = travelDataGateway.collect(userId, request);
    ...
    return new PlanningResult(request, itinerary,
            modelRequest.isPresent() ? "deepseek+java" : "rule+java", context.toolCallIds());
}

public record PlanningResult(TripRequest request, Itinerary itinerary,
                             String mode, List<Long> toolCallIds) {
    public PlanningResult {
        toolCallIds = toolCallIds == null ? List.of() : List.copyOf(toolCallIds);
    }
    public PlanningResult(TripRequest request, Itinerary itinerary, String mode) {
        this(request, itinerary, mode, List.of());
    }
}
```

**作用**：保留单参 `plan(message)` 避免破坏所有现有调用点与测试；新增双参重载承载 `userId`。

### 步骤 8.4 保存后逐条关联证据

**具体操作**：`ToolCallMapper` 加三个方法：

```java
@Update("""
        UPDATE tool_calls SET user_id = #{userId}
        WHERE id = #{toolCallId} AND (user_id = #{userId} OR user_id = 0)
        """)
int bindCallToUser(@Param("tripId") long tripId,
                   @Param("userId") long userId,
                   @Param("toolCallId") long toolCallId);

@Insert("""
        INSERT INTO source_evidences
            (ref_type, ref_id, tool_call_id, source_name, source_url, query_time,
             expires_at, degraded, disclaimer, raw_response_json)
        SELECT 'travel_plan', #{tripId}, tool_call_id, source_name, source_url, query_time,
               expires_at, degraded, disclaimer, raw_response_json
        FROM source_evidences
        WHERE ref_type = 'tool_call' AND tool_call_id = #{toolCallId}
        """)
int copyEvidenceToTrip(@Param("tripId") long tripId, @Param("toolCallId") long toolCallId);

@Delete("DELETE FROM source_evidences WHERE ref_type = #{refType} AND ref_id = #{tripId}")
int deleteEvidencesByRef(@Param("tripId") long tripId, @Param("refType") String refType);
```

`ToolInvocationService` 加：

```java
@Transactional(rollbackFor = Exception.class)
public int relinkCallToTrip(long tripId, long userId, Long toolCallId) {
    if (toolCallId == null) return 0;
    try {
        toolCallMapper.bindCallToUser(tripId, userId, toolCallId);
        return toolCallMapper.copyEvidenceToTrip(tripId, toolCallId);
    } catch (RuntimeException ex) {
        log.warn("行程证据关联失败: tripId={}, toolCallId={}, cause={}",
                tripId, toolCallId, ex.getMessage());
        return 0;
    }
}

@Transactional(rollbackFor = Exception.class)
public int relinkCallsToTrip(long tripId, long userId, List<Long> toolCallIds) {
    if (toolCallIds == null || toolCallIds.isEmpty()) return 0;
    int copied = 0;
    for (Long toolCallId : toolCallIds) {
        copied += relinkCallToTrip(tripId, userId, toolCallId);
    }
    return copied;
}
```

**这里有个真实 bug 必须记住**：我最初写的复制语句是

```sql
SELECT 'travel_plan', #{tripId}, id, source_name, ...   -- ❌ id
```

那个 `id` 是 `source_evidences` 自己的自增主键，不是源行的 `tool_call_id`。执行后直接撞外键：

```
java.sql.SQLIntegrityConstraintViolationException: Cannot add or update a child row:
a foreign key constraint fails (`travel`.`source_evidences`,
CONSTRAINT `fk_source_evidences_tool_call` FOREIGN KEY (`tool_call_id`)
REFERENCES `tool_calls` (`id`) ON DELETE SET NULL)
```

改成 `tool_call_id` 后正常。**教训**：`INSERT ... SELECT` 里每一列都要明确写的是哪张表的列，不能凭「这里应该是 id」猜。

### 步骤 8.5 控制器串起来

**具体操作**：`itinerary/api/TripController.java`：

```java
@PostMapping("/plan")
@PreAuthorize("hasAuthority('trip.create')")
public ApiResponse<TripPlanResponse> plan(@Valid @RequestBody TripPlanRequest request) {
    long userId = currentUserProvider.require().id();
    var result = travelAgentService.plan(request.message(), userId);
    SavedTravelPlan saved = travelPlanService.save(userId, result);
    toolInvocationService.relinkCallsToTrip(saved.id(), userId, result.toolCallIds());
    return ApiResponse.ok(TripPlanResponse.from(result, saved.id()));
}
```

**作用**：三步顺序不能变——先规划（产生调用记录）、再保存（产生行程主键）、最后关联（此时才有 `tripId` 可用）。`relink` 显式写在保存之后而不是塞进 `save` 里，是因为 `TravelPlanService` 不该知道工具层存在，职责边界要清楚。

---

## 第九部分：前端展示

### 步骤 9.1 接口封装

**具体操作**：`src/api/tools.ts`：

```typescript
export async function fetchTripSources(tripId: number): Promise<TripSourceResponse> {
  const response = await http.get<ApiResponseTripSourceResponse>(`/v1/trips/${tripId}/sources`)
  if (response.data.code !== 0) {
    throw new Error(response.data.message ?? '行程数据来源加载失败')
  }
  return response.data.data
}
```

同类另有 `fetchToolCalls(page, size)` 与 `fetchCallEvidence(toolCallId)`，私有函数 `toolRequestError(error, fallback)` 统一提取错误信息。

**作用**：三处都检查 `code !== 0` 再抛错。不检查的话接口返回 `code=1000` 时前端会拿一个空对象当成功结果，页面显示空白但不报错。

### 步骤 9.2 证据面板组件

**具体操作**：`src/components/evidence/EvidencePanel.vue`：

```vue
<script setup lang="ts">
const props = defineProps<{ items: EvidenceItemResponse[]; hint?: string }>()

function isExpired(item: EvidenceItemResponse): boolean {
  const time = Date.parse(item.expiresAt ?? '')
  return !Number.isNaN(time) && time < Date.now()
}

function formatTime(time?: string): string {
  if (!time) return '未知'
  const parsed = new Date(time)
  if (Number.isNaN(parsed.getTime())) return '未知'
  return parsed.toLocaleString('zh-CN', { hour12: false })
}
</script>

<template>
  <section v-if="items.length > 0" class="evidence">
    <header class="evidence-head">
      <h4>数据来源</h4>
      <span v-if="hint">{{ hint }}</span>
    </header>
    <ul class="evidence-list">
      <li v-for="item in items" :key="item.id"
          class="evidence-item" :class="{ expired: isExpired(item) }">
        <span class="evidence-source">{{ item.sourceName }}</span>
        <span class="badge badge-warn" v-if="item.degraded">降级数据</span>
        <span class="badge badge-expired" v-if="isExpired(item)">已过期</span>
        <span class="evidence-meta">取数 {{ formatTime(item.queryTime) }}</span>
        <a v-if="item.sourceUrl" :href="item.sourceUrl" target="_blank" rel="noreferrer">查看来源</a>
        <p class="evidence-disclaimer" v-if="item.disclaimer">{{ item.disclaimer }}</p>
      </li>
    </ul>
  </section>
</template>
```

**作用**：

- `v-if="items.length > 0"`：没有数据时整块不渲染，而不是显示一个空框。
- `isExpired` 用 `Date.parse` 并判 `Number.isNaN`：`expiresAt` 缺失或格式非法时不会出现 `Invalid Date` 这种英文占位符（专门有测试盯着这条）。
- `rel="noreferrer"`：外链必须带，否则目标页能通过 `document.referrer` 拿到当前地址。

### 步骤 9.3 接入行程页面

**具体操作**：`src/views/TripPlannerView.vue` 加：

```typescript
const tripSources = ref<EvidenceItemResponse[]>([])
const tripSourcesLoading = ref(false)
const tripSourcesError = ref('')

async function loadTripSources(tripId: number) {
  tripSourcesLoading.value = true
  tripSourcesError.value = ''
  try {
    const data = await fetchTripSources(tripId)
    tripSources.value = data.items ?? []
  } catch (error) {
    tripSources.value = []
    tripSourcesError.value = '行程数据来源加载失败'
  } finally {
    tripSourcesLoading.value = false
  }
}
```

`submit()` 里 `planTrip` 成功后若拿到 `savedPlanId` 就 `await loadTripSources(...)`；`openSavedPlan(planId)` 里 `fetchTripPlan` 成功后同样调用；`removeSavedPlan` 删掉当前选中项时清空 `tripSources`。

模板在两处插入面板：`.saved-detail` 的 `.detail-days` 之后（查看历史计划）与 `v-if="result"` 区块的 `.notes` 之后（刚生成的计划）。

**作用**：来源加载失败**不阻断行程展示**——`catch` 里只写错误提示，不动 `result`。用户要看的是行程，来源是附加信息，不能因为附属接口挂了就让人看不到主体内容。

---

## 第十部分：契约同步与测试

### 步骤 10.1 重新生成后端契约

**具体操作**：

```bash
mvn -B -o test -Dopenapi.write=true -Dtest=OpenApiContractTest
```

**方法**：`OpenApiContractTest.CONTRACT = Path.of("..", "docs", "openapi.json")`，路径相对 backend 模块目录。

**作用**：改了响应类型不重新生成，前端 `schema.ts` 就会和实际接口不一致，`vue-tsc` 查不出问题，运行时才炸。当前 `openapi.json` 136 KB，包含 130 个 schema。

### 步骤 10.2 重新生成前端类型

**具体操作**：

```bash
cd travel-planner/frontend
npm run gen:api
```

**方法**：`scripts/gen-api-types.mjs` 只依赖 Node 内置模块，从 `../../docs/openapi.json` 读，输出 `src/api/schema.ts`，文件头写明「请勿手动修改」。

**作用**：130 个 `export interface`。生成器刻意不引第三方依赖，避免「工具链自身装不上」这类问题。

### 步骤 10.3 后端测试

**具体操作**：

```powershell
mvn -B -o -Pquality verify
```

`-Pquality` 会跑 checkstyle（`config/checkstyle.xml`，`violationSeverity=warning` 但 `failOnViolation=true`，即警告也算失败）。

**结果**：

```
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
| `MockToolsTest` | 20 | 8 个工具正常路径、排序、过滤、区间倒置、超限报错、降级标记 |

**踩过的测试坑**（写测试时会再遇到）：

- `java.net.http.HttpConnectTimeoutException` 是**受检异常**，lambda 里抛不出去（编译报「未报告的异常错误」），要包成 `new java.io.UncheckedIOException(new java.net.SocketTimeoutException("read timeout"))`。
- `GeoCalculator.gridKey` 参数是 `BigDecimal`，测试里必须写 `new BigDecimal("30.2475")`，不能写 `30.2475`。
- `@WebMvcTest` 下控制器新增构造参数必须补 `@MockitoBean`，否则报 `No qualifying bean of type '...'`。
- 并发错误的真实根因永远在 `Caused by: org.h2...` 或 `Message :` 行里，`ApplicationContext failure threshold (1) exceeded: skipping repeated attempt` 只是同一批测试里第一个失败后的连锁跳过。

### 步骤 10.4 前端测试

**具体操作**：

```bash
cd travel-planner/frontend
npx vitest run
npx vue-tsc --noEmit
npx vite build
```

**结果**：

```
Test Files  14 passed (14)
Tests       29 passed (29)
tsc exit=0
✓ built in 4.18s
```

`EvidencePanel.spec.ts` 5 个用例：渲染来源与免责与外链、空列表整块不渲染、降级与过期分别标记、时间字段缺失时不出现 `Invalid Date`、`hint` 渲染。

`TripPlannerView.spec.ts` 2 个用例：来源接口正常时展示来源名与免责文本、来源接口报错时行程照常展示并出现错误提示。

**注意**：vitest 输出里出现 `AggregateError ... jsdom/virtual-console` 是 ECharts 轮询的噪声，不影响退出码。

### 步骤 10.5 MySQL 端到端验证

**具体操作**：启动（10 个环境变量缺一不可）：

```powershell
$env:JAVA_HOME="D:\jdks\jdk-21.0.13.1+2"
$env:SPRING_PROFILES_ACTIVE="prod"
$env:DB_URL="jdbc:mysql://localhost:3306/travel?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&rewriteBatchedStatements=true"
$env:DB_USERNAME="travel"; $env:DB_PASSWORD="<你的本地数据库密码>"
$env:APP_AUTH_REDIS_ENABLED="false"; $env:APP_EMAIL_MODE="local"
$env:APP_JWT_SECRET="<本地开发用随机串，至少 32 字符>"
$env:APP_DEV_USER_PASSWORD="<演示账号密码>"; $env:APP_DEV_ADMIN_PASSWORD="<管理员账号密码>"
$env:APP_RATE_LIMIT_ENABLED="false"
cd travel-planner\backend
cmd /c "mvn -B -o -Dspring-boot.run.useTestClasspath=false -Dspring-boot.run.arguments=--server.port=18080 spring-boot:run"
```

**为什么必须这么长**：

- 裸跑 `mvn spring-boot:run` 必崩 `app.auth.jwt.secret 必须配置`（`JwtTokenService.java:49` 构造器里校验）。
- `-Dspring-boot.run.useTestClasspath=false`：不加这个，`target/test-classes` 会被放进 classpath，`src/test/resources/application.properties` 里的测试密码会覆盖真实配置。
- PowerShell 下 `"-Dspring-boot.run.arguments=..."` 会被拆词成 `Unknown lifecycle phase ".run.useTestClasspath=false"`，必须用 `cmd /c "..."` 包裹。

**验证脚本要用 `HttpWebRequest` 而不是 `Invoke-WebRequest`**：

```powershell
function Invoke-Json($method, $url, $body, $token) {
  $req = [System.Net.HttpWebRequest]::Create($url)
  $req.Method = $method
  $req.ContentType = "application/json; charset=utf-8"
  if ($token) { $req.Headers.Add("Authorization", "Bearer $token") }
  ...
  $ms = New-Object System.IO.MemoryStream
  $resp.GetResponseStream().CopyTo($ms)
  return [System.Text.Encoding]::UTF8.GetString($ms.ToArray())
}
```

**作用**：响应头是 `application/json` 且**不带 charset**，PowerShell 5.1 的 `Invoke-WebRequest.Content` 按 ISO-8859-1 解码，中文显示成 `æå·`。看起来像后端乱码，实际库里是好的。用 `HttpWebRequest` + `UTF8.GetString` 手动解码才是真实数据。

同理，**含中文的 .ps1 必须显式按 UTF-8 无 BOM 写入**：

```powershell
[System.IO.File]::WriteAllText($path, $text, (New-Object System.Text.UTF8Encoding($false)))
```

否则脚本被 GBK 读入，中文全成 `鏉窞`，发出去的 JSON 本身就是损坏的。

**最终结果**：

```
POST /api/v1/trips/plan        → code=0  tripId=5
GET  /api/v1/trips/5/sources   → total=2
   - travel_plan refId=5 toolCallId=43 source=本地演示数据 degraded=True
   - travel_plan refId=5 toolCallId=44 source=本地演示数据 degraded=True
```

数据库侧核对：

```sql
select id,user_id,tool_name,status,degraded from tool_calls order by id desc limit 4;
-- 44  get_weather         SUCCESS  1
-- 43  search_attractions  SUCCESS  1

select id,ref_type,ref_id,tool_call_id from source_evidences where ref_id=5;
-- 46  travel_plan  5  44
-- 45  travel_plan  5  43
```

---

## 附录：全流程时序

一次「我要去杭州玩 2 天」的完整路径：

```
1. 用户输入
   POST /api/v1/trips/plan  {"message":"我想去杭州玩2天，预算3000元，喜欢自然风光"}
   ↓ @PreAuthorize("hasAuthority('trip.create')") 校验权限
   ↓
2. TripController.plan()
   ↓ userId = currentUserProvider.require().id()
   ↓
3. TravelAgentService.plan(message, userId)
   ↓ RequirementModel.extract() / RuleBasedRequirementParser.parse()  → TripRequest
   ↓ ItineraryValidator.validateRequest()                              → 参数合法性
   ↓
4. ExternalTravelDataService.collect(userId, request)
   ↓
   ├─ 5a. ToolInvocationService.invoke(ofUser(userId,"search_attractions"), AttractionSearchRequest)
   │      ↓ ToolRegistry.find("search_attractions")
   │      ↓ SearchAttractionsTool.execute()  → ToolResult<List<AttractionSummary>>
   │      ├─ ToolExecutionGuard: 熔断检查 → 限流检查 → 执行 → 成功重置计数
   │      ├─ persist(): INSERT tool_calls → 回填 id=43
   │      └─ persistEvidence(): INSERT source_evidences (ref_type='tool_call', ref_id=43)
   │      → 返回 context.toolCallId() = 43
   │
   └─ 5b. 同上，"get_weather" → toolCallId = 44
   ↓ 返回 TravelContext(attractions, weather, evidences, warnings, [43, 44])
   ↓
6. ItineraryComposer.compose(request, context)    → Itinerary（按天排程 + 预算计算）
   ↓ ItineraryValidator.validateItinerary()        → 时间冲突、预算超限校验
   ↓
7. TravelPlanService.save(userId, result)          → INSERT travel_plan，得到 tripId=5
   ↓
8. ToolInvocationService.relinkCallsToTrip(5, userId, [43,44])
   ├─ bindCallToUser(5, userId, 43)   UPDATE tool_calls SET user_id
   ├─ copyEvidenceToTrip(5, 43)       INSERT source_evidences (ref_type='travel_plan', ref_id=5)
   ├─ bindCallToUser(5, userId, 44)
   └─ copyEvidenceToTrip(5, 44)
   ↓
9. 返回 TripPlanResponse(request, itinerary, "rule+java", savedPlanId=5)
   ↓
10. 前端 TripPlannerView
    ↓ loadTripSources(5)
    ↓ GET /api/v1/trips/5/sources
    ↓ EvidencePanel 渲染："本地演示数据 · 降级数据 · 取数 2026-11-26 18:51:59"
```

---

## 一句话总结每一步的必要性

| 步骤 | 若省略会怎样 |
| --- | --- |
| 固化 JDK 21 | 编译通过、启动崩 `UnsupportedClassVersionError` |
| 拆 V13/V14 | H2 测试全挂，`POINT` 类型不存在 |
| Flyway 自定义 locations | `.mysql.sql` 后缀在 H2 上无效，照样执行 |
| DTO 紧凑构造器规范化 | 8 个工具各自校验，必有路径漏掉 |
| 工具永不抛异常 | 上游排程逻辑被中断，用户拿不到任何结果 |
| 重名启动即失败 | 运行期调错工具，排查困难 |
| 熔断 + 限流 | 一个挂掉的数据源占满线程池 |
| 降级保留原始错误 | 运维只能看到「外部数据源返回错误」，无法判断是 DNS 还是 500 |
| 具体 record 响应 | OpenAPI 生成 `Record<string, unknown>`，前端无类型提示 |
| 行程走工具层 | 生成的行程没有来源追溯，整块工具工作等于白做 |
| `toolCallIds` 用列表 | 一次规划只关联一半证据 |
| `copyEvidenceToTrip` 写 `tool_call_id` | 外键约束直接失败 |
