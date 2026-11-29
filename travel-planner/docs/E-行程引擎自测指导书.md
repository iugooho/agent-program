# E 部分自测指导书（行程引擎与导出）

> 面向：要亲手验证 E 的人。不要求读懂全部代码，按顺序做就能走完整条链路。
> 全部命令都在 `D:\agent-program-codex-mysql-migration\travel-planner` 下执行。

---

## 0. 用一句话说清 E 在干什么

**E 把「一份规划」变成「一张能改、能导出、能分享的行程单」。**

数据是这样流动的：

```
对话框里说"从上海去杭州玩2天" → 生成规划，写进旧表 travel_plan
        ↓  采纳（POST /itineraries/adopt/{planId}）
新表 itineraries + itinerary_days + itinerary_items   ← 这一层是 E 的
        ↓
列表 / 详情 / 编辑（升版本）/ 导出（Word·PDF·长图·长文）/ 分享链接
```

**为什么要"采纳"这一步**：旧的生成链路写的是 `travel_plan` 表，E 的新表需要结构化数据（按天、按项、能单独改）。采纳就是一次转换，同一份规划重复采纳不会再生成新行程。

---

## 1. 起服务（两条命令）

```powershell
# 终端 1：后端（本地 H2 内存库，Redis 关闭，账号自动创建）
cd D:\agent-program-codex-mysql-migration\travel-planner
.\scripts\dev-backend.ps1

# 终端 2：前端
cd D:\agent-program-codex-mysql-migration\travel-planner\frontend
npm run dev
```

- 后端：http://localhost:8080 ｜ 前端：http://localhost:5174
- 账号：`demo` / `Travel@2026`（由 `.env.local` 里的 `APP_DEV_USER_PASSWORD` 决定）
- H2 控制台（想看表）：http://localhost:8080/h2-console ，JDBC URL `jdbc:h2:mem:travel-planner-backend`，用户 `sa`，密码空
- **注意**：H2 是内存库，后端一重启数据就清空，需要重新生成规划。

---

## 2. 在页面上走一遍（6 步，约 5 分钟）

| 步骤 | 操作 | 你应该看到 |
| --- | --- | --- |
| 1 | 打开 5174，用 `demo` / `Travel@2026` 登录 | 进入首页 |
| 2 | 点顶部「智能规划」，输入 `从上海去杭州玩2天，2个人，预算3000，不要购物，休闲一点` | 出现一份按天规划 |
| 3 | 点顶部「行程管理」→ 空态里点「采纳最近一次规划」 | 跳到行程详情，出现 2 天安排 |
| 4 | 看详情页 | 预算五类（交通/住宿/门票/餐饮/其他）、告警区、每天卡片（交通·景点·午晚餐·酒店·提示） |
| 5 | 点「导出」→ 依次选 Word / PDF / 长图 / 微信长文 | 约 1-2 秒后出现「下载」按钮，点开能打开文件 |
| 6 | 点「编辑」→ 改成 3 天 → 提交；再点「分享」 | 版本从 1 变 2；分享链接在新窗口（不登录）也能打开 |

第 6 步的第二个动作值得强调：**改完再改一次，会提示"版本已更新"** —— 那是正常的，说明旧页面拿的是过期版本，刷新即可。

---

## 3. 12 个接口速查

E 的接口都在 `/api/v1` 下（旧的 `/trips` 是生成链路，未改动）。

| # | 方法与路径 | 干什么 | 关键返回 |
| --- | --- | --- | --- |
| 1 | `GET /itineraries?keyword=&cursor=&size=` | 我的行程列表（游标分页） | `items[]`、`nextCursor`、`hasMore` |
| 2 | `GET /itineraries/{id}` | 行程详情 | `days[]`、`budget`、`warnings[]`、`evidences[]` |
| 3 | `DELETE /itineraries/{id}` | 删除（连同所有历史版本和明细） | `code=0` |
| 4 | `PATCH /itineraries/{id}/itinerary` | 手动编辑，版本 +1 | 新的 `version` |
| 5 | `POST /itineraries/{id}/optimize` | 增量重算（传空操作 = 只修时间轴） | 新的 `version` |
| 6 | `GET /itineraries/{id}/versions` | 历史版本 | `version`、`current`、`editor` |
| 7-10 | `POST /itineraries/{id}/export/{word,pdf,image,longtext}` | 提交导出任务 | `taskId`、`fileId`、`status` |
| 11 | `GET /export-tasks/{taskId}` | 导出进度 | `status`、`step`、`progress`、`file.downloadUrl` |
| 12 | `GET /export-files/{fileId}` | 文件信息 | `fileName`、`sizeBytes`、`downloadUrl`、`expiresAt` |

另外两个支撑端点：`POST /itineraries/{id}/share`（拿分享 token）、`GET /share/{token}`（匿名只读）、`GET /export-files/{fileId}/content?token=`（匿名下载）。

**6 类编辑操作**（`PATCH` 的 `operations[].operation`）：
`ADD_ATTRACTION` 加景点 ｜ `REMOVE_ATTRACTION` 删景点 ｜ `REPLACE_HOTEL` 换酒店 ｜ `CHANGE_DAYS` 改天数 ｜ `CHANGE_BUDGET` 改预算 ｜ `REORDER_ITEMS` 调顺序。

---

## 4. 一键自测（不用点页面）

后端起来后，在项目根目录：

```powershell
python scripts/e2e-itinerary.py
```

会依次跑：登录 → 生成规划 → 采纳 → 重复采纳(幂等) → 列表/详情 → 四类导出 → 改版本 → 版本冲突 → 版本列表 → 重算 → 分享匿名读 → 未登录 401。

预期结尾：`===== 汇总：16 通过 / 0 失败 =====`

脚本只是普通 HTTP 调用，没有魔法，可以照着改成自己的用例。

---

## 5. 自动化测试

```powershell
# 后端：204 个测试 + checkstyle
mvn -B -f backend/pom.xml -Pquality verify
# 前端：类型检查 / 规范 / 单元测试 / 构建
cd frontend; npm run typecheck; npm run lint:ci; npm run test; npm run build
```

关心的几个数字（本轮实测）：

- 后端 `Tests run: 204, Failures: 0, Errors: 0, Skipped: 3`（Skip 的是需要外部 API Key 的联调用例）
- 引擎四个核心类行覆盖：排期 87.6% / 预算 96.7% / 冲突校验 95.4% / 增量重算 87.0%
- 覆盖率报告：`backend/target/site/jacoco/index.html`

---

## 6. 代码怎么读（人话版）

一共 5 层，从上到下：

| 层 | 目录 | 一句话职责 |
| --- | --- | --- |
| 接口层 | `itinerary/api/trip/` | 收 HTTP 请求，转成对象，查权限，返回 JSON |
| 编排层 | `itinerary/application/engine/ItineraryApplicationService` | 一条条用例：列表/详情/编辑/重算/导出/分享 |
| 算法层 | 同目录 4 个类 | 排期、算钱、查冲突、改一处只重排一处 |
| 领域模型 | `itinerary/domain/plan/` | 纯数据 + 小规则，不认识数据库也不认识 Spring |
| 存储层 | `itinerary/infrastructure/persistence/` | MyBatis 注解 SQL，行 ←→ 对象转换 |

**四个算法类分别干嘛：**

- `ItineraryScheduler`：把景点塞进每天的时间轴。早上 9 点开始，中午 12 点自动插午餐，18 点插晚餐，跨城那天先放 3 小时交通。
- `BudgetCalculator`：把每项花费按人数加起来，分成交通/住宿/门票/餐饮/其他五类；超预算就生成几条"能省多少"的建议。
- `ConflictValidator`：7 条规则 + 2 条附加，产出结构化告警（例如"同日两次换乘"、"时间重叠"、"命中禁忌：购物"）。
- `IncrementalRecomputer`：6 类编辑操作，**只重排受影响的那一天**，其他天原样保留。

**三个值得记住的设计：**

1. **版本不是原地改，是复制一份新版本。** 改一次 = 老版本置为非当前 + 插入一条 version+1 的新行。好处是历史可查、并发安全（两个人同时改，后一个会拿到 409 而不是覆盖）。
2. **导出是异步的。** 提交后立刻返回 `taskId`，后台线程渲染、落盘、生成带 token 的下载链接；前端每 1.5 秒问一次进度。
3. **四类导出都是自己写的**，没有引入 POI / docx4j / iText / RabbitMQ / MinIO 依赖：Word 手写 OOXML 打包，PDF 自研 PDF 语法并嵌中文字体（字体太大时自动切位图，体积从 9.7 MB 降到 39 KB），长图用 AWT 画，长文就是 Markdown。

---

## 7. 常见问题

| 现象 | 原因 / 处理 |
| --- | --- |
| 行程管理是空的 | 还没"采纳"。先走一次智能规划，再点采纳 |
| 编辑报「行程版本已更新」 | 页面拿的版本过期了，刷新详情再改 |
| 401 未登录 | 先登录；下载链接和分享页不需要登录 |
| PDF 只有几十 KB | 正常：中文字体超 4 MB 时走位图 PDF，中文不乱码、体积小 |
| PDF 变成 9.7 MB | 说明用的是小体积字体或在阈值内，走了矢量嵌入（文字可选中） |
| 后端起不来，报 class file version 65.0 | 用了 JDK 17，`dev-backend.ps1` 会自动挑 JDK 21；手敲命令时注意 `JAVA_HOME` |
| 生成规划报「请提供目的地」 | 规则解析器需要"从 A 去 B 玩 N 天"这类句式 |

---

## 8. 已知未做 / 待定

- **路径未统一**：方案写的是 `/api/v1/trips`，但旧的 TripController 已占用，新接口用 `/api/v1/itineraries`（新开一个会启动失败）。是否合并由你们决定。
- **MinIO / RabbitMQ 未接**：方案要求异步任务走 RabbitMQ、文件存 MinIO。当前是线程池 + 本地目录，端口 `ExportTaskDispatcher` / `ExportFileStorage` 已抽象好，换成真实中间件只需补两个实现类。
- **SSE 未做**：`planning_tasks` 表已建，导出进度目前是前端轮询。
