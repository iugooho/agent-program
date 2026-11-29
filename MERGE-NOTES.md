# 八份目录合并说明（TripStar）

合并日期：2026-11-30　｜　产物目录：`D:\大学\软件工程\TripStar`　｜　当前分支：`merge/integration`　｜　提交数：35

## 一句话结论

八个目录本来就是**同一个仓库 `iugooho/agent-program` 的不同分支检出**（外加成员 C 一份未提交的工作区）。所以合并的做法不是把八个文件夹摞在一起，而是：**以 `codex/mysql-migration` 为底座，把其余分支独有的内容并进来，同路径文件只保留一份**。现在 TripStar 里是一套可直接构建的统一工程：后端 319 个测试全过，前端构建与 55 个单测全过。**全程只在本地 git 操作，没有 push，也没有在 GitHub 上做任何合并。**

## 八份来源与处理方式

| 来源目录 | 实际身份 | 处理 |
| --- | --- | --- |
| `agent-program` | 分支 `main`（MySQL 切换提交 `be2a6dd`） | 基线来源，已包含在 mysql 主干里 |
| `agent-program-codex-mysql-migration` | 分支 `codex/mysql-migration`（`ce24c67`） | **合并底座** |
| `agent-program-feature-b-planning-progress` | 分支 `feature/b-planning-progress` | 与 mysql 主干树完全一致（`dd138b81`），不重复合并 |
| `agent-program-feat-realtime-chat` | 分支 `feat/realtime-chat` | 无主干之外的文件，内容已在主干 |
| `agent-program-E` | 分支 `E`（独立 root `7b18a85`） | 合并：行程引擎、版本、导出、分享 |
| `agent-program-D` | 分支 `D`（独立 root `4f79ead`） | 合并：旅行工具、空间数据 |
| `agent-program-F` | 分支 `F`（`025d1c0`） | 合并：统计大屏、性能门禁、内部令牌通道 |
| `agent-program-C`（桌面） | `main` 的工作副本 + 124 个未跟踪文件 | 以快照提交带入：智能体内核、规划表单 |

原八个目录**全部原样保留，一个字节都没动**。

## 去重做了什么

1. **同路径文件只留一份**：用 git 三方合并，同名文件不会出现两份；前端重复的视图、后端重复的 Mapper/Service 都按路径收敛。
2. **迁移脚本撞号重排**（这是最硬的重复）：合并后出现 3 份 `V13`、两份 `V2`、两份 `V3`，Flyway 直接拒绝启动。按“主干不动、外来顺延”的顺序改成
   `V15__itinerary_engine_and_exports`（E）、`V16__travel_tools_and_spatial_data`（D）、`V17__agent_module`（C）、`V18__product_line`（C）。最终 V1–V18 共 18 份脚本、36 张表，表名无重复。
3. **重复分支不重复合并**：`feature/b-planning-progress` 与 mysql 主干逐字节同树，`feat/realtime-chat` 无独有文件，两者都只算一次。

## 合并中真正需要动手的地方

- **错误码统一**：E 用到的导出/分享错误码、C 用到的智能体错误码，主干里没有，补了 `2002–2006`（产出行程版本冲突/导出/分享）和 `2200–2206`（智能体）两段。
- **WebSocket 握手**：F 的实现调用 `claims.role()`，而主干的 `AccessTokenClaims` 只有 5 个字段没有 role。改为按 `RbacAuthorizationCache` 取主角色，和 `JwtAuthenticationFilter` 同一口径。
- **安全配置**：放行 `/internal/**` 并挂上 `InternalTokenFilter`，Python 智能体服务才能回调。
- **测试装配**：C 的 5 个 `@WebMvcTest` 切片没有安全过滤器所需的协作者替身，统一继承仓库既有的 `WebMvcSecurityTestSupport`；内部接口断言从硬编码数字改为引用 `ErrorCode` 常量，避免以后再次对不上。
- **迁移断言**：D 的 `V16` 新增 8 项工具权限，权限总数断言从 17 更新为 25。
- **契约重新生成**：`docs/openapi.json` 与 `frontend/src/api/schema.ts` 都是生成物，按仓库规矩不手改——先 `mvn test -Dopenapi.write=true` 由后端 DTO 出契约，再 `npm run gen:api` 生成 193 个 TS 类型，前端 40 条类型错误因此一次性消失。

## 验证结果

- 后端：`mvn clean test` → **319 项通过，0 失败，5 跳过**（跳过的是需要真实 Redis/SMTP 的活体测试）。
- 迁移：`DatabaseMigrationTest` 在 H2(MySQL 模式) 上把 V1–V18 全量跑通。
- 前端：`npm run build`（`vue-tsc --noEmit` + vite）通过；`npm test` → **19 个文件 / 55 个测试通过**。

## 需要你知道的一处取舍

E 和 D 与主干**没有共同祖先**，只能 `--allow-unrelated-histories -X ours` 合并：同路径冲突取主干（mysql 基线），只吸收对方独有文件。代价是两边都改过的同一批文件里，对方的改动被主干覆盖——E 有 34 个、D 有 45 个这样的共享文件（多为 chat 模块、SecurityConfig、application.yml、ErrorCode 等）。完整清单在 `merge-shared-path-took-trunk.txt`。功能层面靠“补错误码 + 改握手 + 重生成契约”补齐后测试全绿，但如果某个共享文件里对方做过主干没有的细节优化，需要单独看一眼那份清单再决定是否移植。

## 怎么用

```powershell
# 后端
$env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.9-hotspot'
D:\java\apache-maven-4.0.0-rc-6-bin\apache-maven-4.0.0-rc-6\bin\mvn.cmd -f travel-planner\backend\pom.xml test

# 前端
cd travel-planner\frontend
npm install
npm run dev      # 本地起前端
npm run build    # 类型检查 + 打包
```

远端 `origin` 仍指向 GitHub，但本次**没有执行任何 push/fetch 后合并**；如果想彻底断掉误推的可能，可以自行 `git remote remove origin`。

## 分支与提交

- `main`：原始主干检出
- `import/C`：成员 C 工作区快照
- `merge/integration`：**合并结果，当前所在分支**

关键提交：`ddb42a1` 合并 F → `b511d2b` 合并 E → `9df9ce6` 补错误码与握手 → `fd89a71` 合并 D → `c723c1e` C 工作区快照 → `39d1fd8` 合并 C → 最新一次“集成收口”（迁移重排、测试装配、契约重生成）。
