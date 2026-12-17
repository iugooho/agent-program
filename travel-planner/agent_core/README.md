# TripPlanner Agent · 多智能体旅游规划系统（终端版）

一句话生成可出行方案：**告诉它去哪、几天、几人、预算，智能体自动查、自动算、自动排、自动出稿。**

- 架构：LangGraph `StateGraph` + 7 个专职 Agent（Supervisor 路由，支持质检-修订闭环与多轮调整）
- 数据：高德地图（POI / 天气 / 驾车 / 公交 / 周边）+ DeepSeek（理解、编排、评审、问答）
- 交付：终端对话，或一次性生成 Markdown / 微信长文 / PDF / 长图 PNG
- 工程：按职责拆分模块，不把所有代码塞进一个文件

> 定位说明：本项目是**可运行的工程原型**，用于验证多智能体编排与真实工具链。票价为公开信息与规则估算，不替代 12306 / 航司 / 酒店的实时下单。

---

## 一、快速开始

```powershell
# 1. 安装依赖（Python 3.10+）
python -m pip install -r requirements.txt

# 2. 配置密钥：复制 .env.example 为 .env，填入 DeepSeek 与高德 Key
#    DEEPSEEK_API_KEY / AMAP_API_KEY

# 3. 一次性生成
python main.py -q "成都出发，去云南5天4晚，两个人，预算8000，休闲不累"

# 4. 生成并同时导出 PDF / 图片 / 微信长文
python main.py -q "成都出发，去云南5天4晚，两个人，预算8000，休闲不累" --export all

# 5. 交互模式（推荐体验多轮调整）
python main.py
```

Windows 也可以直接双击 `run.bat` 进入交互模式。

## 二、终端命令

| 命令 | 作用 |
| --- | --- |
| 直接输入需求 | 新建/继续规划，如「加一天丽江」「不要购物」 |
| `/show` | 查看当前行程单 |
| `/edit <要求>` | 修改行程，如 `/edit 把第2天的大理古城换成喜洲古镇` |
| `/ask <问题>` | 行前问答，如 `/ask 玉龙雪山要带氧气瓶吗` |
| `/export [md\|txt\|pdf\|png\|all]` | 导出当前行程 |
| `/new` | 开启新行程（新的会话线程） |
| `/state` | 查看已解析需求与采集数据量 |
| `/admin` | 后台统计概览 |
| `/quit` | 退出 |

一次性模式参数：`-q/--query`、`--thread`、`--export`、`--no-echo`（不打印智能体过程）。

后台管理：

```powershell
python main.py admin stats                     # 统计看板
python main.py admin itineraries               # 行程记录
python main.py admin routes                    # 线路库
python main.py admin styles                    # 风格配置
python main.py admin add-route --name "云南经典5日" --from-itinerary 1 --publish
python main.py admin publish 1                 # 上架/下架线路
```

---

## 三、多智能体架构

```mermaid
flowchart TD
    START([用户输入]) --> SUP[Supervisor 路由]
    SUP -->|缺需求| INTAKE[Intake 需求解析]
    SUP -->|缺关键信息| CLARIFY[Clarify 原地挂起<br/>interrupt 等回答]
    SUP -->|缺数据| RESEARCH[Research 信息采集]
    SUP -->|缺草稿| PLANNER[Planner 行程编排]
    PLANNER --> CRITIC[Critic 质检]
    SUP -->|有 P0 问题| PLANNER
    SUP -->|调整意图| ADJUST[Adjust 调整]
    SUP -->|问答意图| QA[QA 行前问答]
    SUP -->|质检通过| FINAL[Finalize 锦囊与出稿]
    INTAKE --> SUP
    CLARIFY --> SUP
    RESEARCH --> SUP
    CRITIC --> SUP
    ADJUST --> SUP
    QA --> END([回答])
    FINAL --> END
```

| Agent | 职责 | 关键实现 |
| --- | --- | --- |
| Supervisor | 规则路由，决定下一个节点 | `app/agents/supervisor.py` |
| Intake | 解析人数/天数/城市/预算/风格/禁忌/饮食 | LLM JSON + 规则兜底 |
| Research | 每城采集景点/酒店/餐饮/天气/医院派出所，补门票与时长 | 高德 API + LLM 富化 + 磁盘缓存 |
| Planner | 分日分配城市与 POI，落地时间轴、交通腿、餐饮、住宿、预算 | LLM 只出 assignment，Python 负责可执行排程 |
| Critic | 规则体检（预算、跨度、重复、距离、禁忌、雨天…）+ 模型评审 | P0 触发修订，最多 `MAX_REVISIONS` 轮 |
| Adjust | 解析「加一天 / 不要购物 / 换酒店 / 新增景点」并改需求与资源 | 高德补搜 + 物理剔除 |
| QA | 基于行程上下文回答行前问题 | `app/agents/qa_agent.py` |
| Finalize | 生成锦囊/打包/避坑/预约清单并渲染 Markdown | 本地知识库兜底 |
| Clarify | 缺关键信息时原地挂起，答案回来接着跑 | LangGraph `interrupt` + `Command(resume)` |

状态由 LangGraph `TripState` 传递，`thread_id` 支撑多轮；`/new` 会切换新线程。
存档（checkpointer）由 `app/checkpoint.py` 装配：配了 `CHECKPOINT_DB_URL` 就用 PostgreSQL
（`PostgresSaver` + 连接池，启动时建 `checkpoints` / `checkpoint_blobs` / `checkpoint_writes` 三张表），
没配则退回 `InMemorySaver`。`/healthz` 的 `checkpointer` 字段会如实显示 `memory` 或 `postgres:host/db`。

另有两张业务表（同一个库，`app/pg.py` 单独开一个小连接池，不和 saver 抢连接）：

- `agent_run`：一次运行的状态、行程、追问、草稿（`app/run_store.py`）。进程重启后仍能按 `run_id` 取回结果并续跑；启动时会把残留的 `running` 改成 `failed/interrupted`，避免前端永远转圈。`/healthz` 的 `runs.backend` 会显示 `memory` 或 `postgres:...`。
- `user_memory`：跨行程长期偏好（`app/memory.py`），见第十三节。

工具集与工具调用循环：

- 共 14 个工具（`app/tools/registry.py`）：景点/酒店检索、天气、地名解析、驾车/步行/骑行/电动车/公交五类路径规划 2.0、大交通估算、实时车次、城市一键采集，以及知识库查询 `query_knowledge` / 邻居展开 `explore_knowledge`（`app/tools/kg.py`，底层是 Java 的 `kg-query`，未配内部令牌时自动降级为不可用）。
- 问答节点（QA）对"怎么走 / 多远 / 打车还是地铁"这类问题会走 `app/agents/tool_loop.py` 的工具循环：模型先挑工具取真实距离与耗时，再组织答案；拿不到数据就退回普通生成，回答不会中断。
- "北京有什么景点 / 云南有哪些地方值得去"这类不带天数、人数、预算的地名清单问句，由 `engine.looks_like_place_lookup()` 直接判给 QA（不进规划追问），QA 用 `_place_in()` 抽省市后查知识库，把名单写进 prompt 让模型据此作答。
- 排程节点（Planner）对市内 2~12 km 的段用 `app/tools/local_route.py` 实测一次（每天最多 2 段、整份行程最多 4 段），命中后时间轴与交通费用一起用真实值，失败自动回退几何估算。

事件与轨迹（`events.py` + `app/engine.py`）：

- 每个节点跑完会发 `agent.result`，载荷带 `agent / round / status / ms / digest / reason / output`；它是 Java 侧 `agent_traces` 表的**唯一数据源**，调试台靠它显示每个 Agent 的耗时、状态与降级原因。
- `step.start` / `step.end` 只服务前端进度动画，不带结果信息，落不了库——排查"轨迹表为空"时先看这两类事件的差别。
- 耗时按相邻 chunk 间隔计算（`stream_mode="updates"` 每吐一个 chunk 即代表一个节点完成），`output` 截断 480 字后入库，全文只留在响应里。

并发与失败处理：

- LLM 调用 3 次重试 + 退避；JSON 解析失败会做修复重试。
- 高德接口带 TTL 磁盘缓存（POI 7~30 天、天气 3 小时、路径 12 小时），断网时命中缓存。
- 修订轮模型失败时，会**自动修复上一版**（去重、单日减负、剔除夜间远点、压缩高价门票），而不是退回低质量兜底排程。
- 节点抛异常会写进 `TripState.error` + `error_agent`，supervisor 立刻收尾，`/internal/runs/{runId}` 回 `status=failed`、`errorCode=node_error`，并带上是哪个节点挂的；轨迹表里该步的 `status` 也是 `error`。以前只往 trace 写一行，外部看到的是 `empty_result`，排查时根本不知道是 intake 还是 planner 没跑完。

---

## 四、目录结构

```
TripPlanner Agent/
├─ main.py                  # 终端入口：argparse + rich REPL
├─ run.bat                  # Windows 一键启动
├─ requirements.txt
├─ .env / .env.example      # 密钥与运行参数
├─ app/
│  ├─ config.py             # 配置、风格库、省份映射、城市锦囊
│  ├─ schemas.py            # 需求与行程数据模型（pydantic）
│  ├─ state.py              # LangGraph 状态定义
│  ├─ graph.py              # 图构建与 mermaid 导出
│  ├─ engine.py             # 引擎：对话、追踪、持久化、导出
│  ├─ llm.py                # DeepSeek（OpenAI 兼容）封装与重试
│  ├─ prompts.py            # 各 Agent 提示词
│  ├─ render.py             # Markdown 行程单渲染
│  ├─ admin.py              # 后台统计/线路库/上架
│  ├─ agents/               # 7 个智能体 + supervisor + 公共工具
│  ├─ tools/                # 高德、交通、住宿、美食、路线、采集、导出
│  ├─ storage/              # SQLite 与磁盘缓存
│  └─ utils/                # 地理计算、文本处理
├─ data/                    # 风格库、省份映射、城市锦囊、SQLite
├─ outputs/                 # 导出的行程单（md/txt/pdf/png）
└─ tests/test_smoke.py      # 离线冒烟测试（不耗 API）
```

---

## 五、核心能力与实现口径

**1）自然语言规划**：一句话抽取目的地、天数、人数、预算、节奏、风格、禁忌、饮食；信息缺失时终端追问，不硬编。

**2）分天排程**：每天输出上午/下午/晚上/住宿/交通/餐饮；按「酒店 → 最近邻 → 2-opt」排点，避免走回头路；景点按市中心 70 km 过滤，同日剔除 >55 km 的远点，夜间不跨 15 km。

**3）实时信息**：景点门票、开放时间、电话、评分来自高德 `place/text`（`extensions=all`）；天气用 `weather/weatherInfo` 4 天预报；缺失字段由模型补全并标注「需核实」。

**4）交通**：往返大交通按城市对路距（高德驾车路径优先，失败用球面距离×1.35）估算高铁/飞机时长与价格区间；市内按距离给步行/打车方案与费用。

**5）住宿**：按预算带、评分、距景点距离、偏好（近地铁/近景区/亲子/早餐）打分排序；有 ≥3 个 4 分以上房源时过滤低分选项。

**6）美食**：按辣/素/清真偏好过滤，优先当天景点 6 km 内，输出人均与整桌合计，并说明选择理由（远距离会提示打车）。

**7）预算**：大交通（去+返+城际，按人数）+ 住宿（每晚×房间数×过夜数）+ 门票（按人数）+ 餐饮（人均×人数）+ 市内交通 + 8% 机动；超预算 5% 触发 P0 修订。

**8）导出**：`/export` 或 `--export` 生成 Markdown、微信纯文本、A4 PDF、1080 宽长图（中文字体 simhei/等距备选），内容同源。

**9）编辑与再优化**：`/edit` 走 Adjust → Planner → Critic，改完自动重排并复核。

**10）锦囊与安全**：当地风俗、避坑、必备物品、预约清单；紧急电话、医院、派出所按城市采集。

**11）多目的地**：支持川→渝→黔这类跨省连线，按城市顺序分配天数与城际交通；跨境行程同样走城市框架，签证与入境政策需人工确认。

**12）后台管理**：SQLite 记录行程与咨询，统计总量/近 7 天/转化率/平均预算/热门目的地；线路库支持从历史行程复制、上架/下架；风格库（自由行/亲子/情侣/家庭/徒步/摄影/美食/高端/平价）可在 `data/styles.json` 调整。

**13）闲聊与身份问答**：问候、自我介绍、能力询问、感谢告别走「小风」对话，不进规划流水线、不写回状态；只在无旅行信号时触发，含地名/天数/预算/景点等强信号的句子一律按需求处理。遇到与旅行无关的请求（写代码、做 PPT、投资医疗等）一句话说明能力边界并引回旅行。

---

## 六、配置项（.env）

| 变量 | 说明 |
| --- | --- |
| `DEEPSEEK_API_KEY` / `DEEPSEEK_BASE_URL` / `DEEPSEEK_MODEL` | 大模型（OpenAI 兼容协议） |
| `AMAP_API_KEY` | 高德 Web 服务 Key（POI/天气/路径） |
| `FEIZHU_API_KEY` / `FEIZHU_BASE_URL` | 飞猪适配层；未配置网关时大交通走估算 |
| `DEFAULT_ORIGIN` | 默认出发城市，默认成都 |
| `MAX_REVISIONS` | 质检-修订最大轮数，默认 2 |
| `REQUEST_TIMEOUT` | 单次外部请求超时（秒） |
| `PRECISE_LOCAL_ROUTE` | 市内交通是否用高德路径 2.0 实测覆盖估算，默认 `1`；设为 `0` 则全部走几何估算 |
| `APP_AGENT_JAVA_BASE_URL` | 后端地址，默认 `http://127.0.0.1:8080`；配了它 + 内部令牌才会走 Java 工具层 |
| `APP_AGENT_INTERNAL_TOKEN` | 与后端同值的内部令牌；**为空时工具桥自动关闭**，直接本地直连高德 |
| `APP_AGENT_TOOL_BRIDGE` | 设为 `off` 强制回到本地直连，便于对比排查 |
| `CHECKPOINT_DB_URL` | 多轮存档的 PostgreSQL 连接串；**留空则退回内存**，重启即丢上下文 |
| `CHECKPOINT_POOL_SIZE` | 存档连接池大小，默认 `4` |

### 多轮存档落到 PostgreSQL

`app/checkpoint.py` 是唯一的装配点：有 `CHECKPOINT_DB_URL` 就用 `PostgresSaver` + 连接池，
没有就用 `InMemorySaver`。`/healthz` 的 `checkpointer` 字段会如实回报：

```json
{"checkpointer": "postgres:127.0.0.1:5434/tripstar_checkpoint"}
```

三个设计决定，改动前先想清楚：

1. **进程级单例**。同一 thread 换 engine 实例必须读到同一份存档，所以 saver 挂在模块级，
   不是每个 engine 各建一个；连接串变化会 close 旧的池再重建。
2. **响亮失败**。配了连接串却连不上，直接抛错让服务起不来。悄悄退回内存最危险——
   用户以为行程存着，重启后说"再加一天"，系统却从零重排且无人报错。
3. **`setup()` 只在启动时跑**。建表建索引是 DDL，不能进请求路径；`server.py` 的
   `startup` 钩子里已经调过一次，幂等。

建库与启动（本机自建独立实例，别和业务库共用）：

```powershell
# 便携包：https://get.enterprisedb.com/postgresql/postgresql-16.4-1-windows-x64-binaries.zip
$bin = "D:\pg16portable\unzip\pgsql\bin"
& "$bin\initdb.exe" -D D:\pgdata\tripstar-checkpoint -U postgres --auth=trust --encoding=UTF8 --locale=C
Start-Process "$bin\postgres.exe" -ArgumentList '-D','D:\pgdata\tripstar-checkpoint','-p','5434','-c','listen_addresses=127.0.0.1' -WindowStyle Hidden
& "$bin\createdb.exe" -h 127.0.0.1 -p 5434 -U postgres tripstar_checkpoint
```

验证存档确实生效（换进程能读回同一 thread）：

```powershell
$env:CHECKPOINT_DB_URL="postgresql://postgres@127.0.0.1:5434/tripstar_checkpoint"
..\.venv\Scripts\python.exe scripts\checkpoint_smoke.py write
..\.venv\Scripts\python.exe scripts\checkpoint_smoke.py read   # 新进程读到 → OK
..\.venv\Scripts\python.exe scripts\checkpoint_state.py trip:1 # 查某次真实行程的存档
```

**清理**：`checkpoint_blobs` 会随轮次增长（实测一次 5 天行程约 15 个 checkpoint、约 300 KB）。
行程定稿后只留最后几个就够了：

```sql
DELETE FROM checkpoints WHERE thread_id = :thread
  AND checkpoint_id NOT IN (
    SELECT checkpoint_id FROM checkpoints WHERE thread_id = :thread
    ORDER BY checkpoint_id DESC LIMIT 3);
-- checkpoint_blobs 靠写入时同一事务的引用，删 checkpoints 后需另行清理孤儿行
```

> 不要把 `.env` 提交到公开仓库；`.gitignore` 已忽略。

### 取数走 Java 工具层（推荐）

高德请求默认经 `POST /internal/v1/tools/amap-proxy` 由后端代理，Key 只需配在 Java 侧
（`AMAP_API_KEY`），限流与 `tool_calls` 溯源也集中在后端；代理只放行 `/v3/`、`/v4/`、`/v5/`
查询路径，拒绝绝对地址与目录穿越。后端不可达、业务码非 0 或超时会自动回落本地直连
（见 `app/tools/java_bridge.py`），所以单独跑 `python main.py` 无需后端在跑。

> 不要把 `.env` 提交到公开仓库；`.gitignore` 已忽略。

---

## 七、测试与静态检查

```powershell
python -m pytest tests -q          # 158 条离线用例，不联网、不耗 API
python -m ruff check .             # 规则集在 pyproject.toml：E9/F/I
python scripts\eval_runs.py        # 回归评估（会调真实 API，见第十一节）
```

`pytest` 用例全部用 monkeypatch 回放固定报文（JSON 解析、距离、排序、渲染、四种导出、
工具级轨迹），所以 CI 不需要 `DEEPSEEK_API_KEY` / `AMAP_API_KEY`。

端到端验收（会调用真实 API，首次约 1~3 分钟）：

```powershell
python main.py -q "成都出发，去云南5天4晚，两个人，预算8000，休闲不累" --export all
```

产物写入 `outputs/`，同时落库 `data/trip_planner.db`。

---

## 八、容器化

镜像定义在 `Dockerfile`：`python:3.12-slim-bookworm` + 中文字体 + 只装 `requirements.txt`
（pytest / ruff 这类开发依赖不进镜像）+ 非 root 用户（uid 10001）+ 内置 `HEALTHCHECK` 打 `/healthz`。

```powershell
# 单独构建与运行（必须给内网令牌，否则只能本地开发用默认值）
docker build -t travel-planner-agent ./agent_core
docker run --rm -p 8100:8100 -e APP_AGENT_INTERNAL_TOKEN=<与后端同值> travel-planner-agent
```

完整栈用仓库根目录的 compose（`agent-core` 服务由 backend 通过
`http://agent-core:8100` 访问，浏览器不直连）：

```powershell
cd ..
docker compose up -d --build
```

智能体只暴露在 Compose 内网，不映射宿主机端口。SQLite、缓存和导出文件分别持久化到
`agent-state`、`agent-cache`、`agent-outputs` volume。LangGraph 状态和 SSE 订阅保存在进程内，
因此服务固定为单实例、单 worker，不能通过 `docker compose up --scale agent-core=2` 扩容。

镜像里不含 `.env`、`tests/`、`outputs/` 与本地 sqlite（见 `.dockerignore`），配置全部由环境变量注入；
没配 `DEEPSEEK_API_KEY` / `AMAP_API_KEY` 也能起，`/healthz` 会如实返回
`llm_enabled=false` / `amap_enabled=false`，工具走估算降级。

---

## 九、按天点名（"第二天换成沙溪古镇"）

多轮调整里最容易失效的一类指令是"第 N 天改成某个地方"——模型只会回一句"已更新偏好"，
重排后哪天都没变。现在走规则兜底，链路是：

1. `adjust_agent.parse_day_focus` 抠出 `{day, keyword, mode}`，`replace`（吃掉原安排）与
   `append`（加进当天）两种语义靠"换成 / 再加上"区分。
2. 用高德检索该点并塞进该城市候选池：先按 city+分类搜，搜不到就放开分类、再放开
   `citylimit`（「沙溪古镇」属剑川县，用大理市 adcode 加 citylimit 直接查不到），
   最后按 250 km 距离卡住，防止匹配到外省同名地。
3. 锁定信息写进 `requirements["_day_focus"]`（day → POI id），planner 里三处配合：
   `build_candidates` 让远郊锁定点绕过 70 km 候选墙；`apply_day_focus` 硬塞进那天并清空
   原景点；`_prune_far_groups` 不剪锁定点。锁定日也不再"就近补一个"，否则城市点会混进来。
4. 远郊日单独处理：`local_leg` 对 >20 km 的段按 55 km/h 包车均速算（原来 24 km/h 的市区
   速度会把 76 km 估成 3 小时，景点被推到傍晚）；`build_day_activities` 对 >50 km 的日子
   把开工时间提前到 07:30。行程里会写明"专程远郊：距市区约 X km，建议包车，返程先和司机确认"。

> 仍未解决：锁定日只改景点，不改住宿。用户若真想"住沙溪一晚"，需要另说"第 2 天住沙溪"，
> 目前 `_day_focus` 不接管住宿，critic 会按"当天往返"口径报 P0。

---

## 十、已知限制

1. **票价非实时**：未接飞猪/12306 网关时，机票高铁按距离与公开区间估算，出行前必须自行锁价。
2. **天气窗口有限**：高德预报约 4 天，超出部分标注为参考。
3. **POI 信息可能滞后**：门票、开放时间、预约要求以景区官方渠道为准；行程单末尾会列出质检遗留问题。
4. **多轮状态**：默认 `InMemorySaver`，进程重启即丢；配 `CHECKPOINT_DB_URL` 指向 PostgreSQL 后
   落库可跨重启续跑。仍未解决的是**同一 thread 的并发**——锁在进程内，多实例要挪到 Redis 或
   DB 行锁，否则两条 run 会互相覆盖存档。run 台账（第十二节）已落库，重启不丢单；但**事件流
   仍在进程内存**，重启后旧的 SSE 连接无法续接，只能改用轮询取结果。
5. **跨境行程**：只做城市框架——日期、城市、国际航班口径与跨境清单（护照、保险、海关、12308），
   并明确标注 `framework=True`；签证与入境政策一律指向使领馆/移民局官网，系统不下结论，
   境外景点、餐厅、住宿待接入当地数据源后才会自动排点。
6. **成本**：一次完整生成约 6~8 次 LLM 调用，长行程或多次修订会增加消耗。
7. **预算不可行时不自动降档**：目标与预算差距过大时（如北京三口之家三亚 5 天给 16000），
   系统会算出真实缺口，并在摘要开头与「使用说明」里给出三个选项（加预算 / 减 1 天 / 换目的地），
   但不会擅自换成红眼航班或远郊住宿去"凑进预算"。critic 仍会按 P0 报超预算、评分偏低——
   这是设计取向：宁可如实说缺口，也不交付一份到现场才发现钱不够的行程。

---

*本项目仅用于行程规划辅助，不构成任何预订承诺；出行前请核实证件、票务、天气与景区公告。*

---

## 十一、回归评估（改完必须跑）

改 prompt、改排程规则、换模型之后，不要再用"手测几遍感觉还行"验收——跑一遍评估集，通过率就是基线，掉下来的那几条直接看 detail 定位。

```powershell
cd agent_core
..\.venv\Scripts\python.exe scripts\eval_runs.py                      # 全部 20 条
..\.venv\Scripts\python.exe scripts\eval_runs.py --tags adjust        # 只跑调整类
..\.venv\Scripts\python.exe scripts\eval_runs.py --only cd-dali-5d --verbose
..\.venv\Scripts\python.exe scripts\eval_runs.py --replay eval\reports\eval-xxx.json   # 不调模型，只复核断言
```

- `eval/cases.json`：20 条真实说法，覆盖单城 / 多城 / 亲子 / 跨境 / 按天点名 / 加天 / 问答 / 闲聊；每条 3–8 个硬断言（天数、预算不超 5%、每日两顿餐、单日跨度 ≤12h、点名日命中、跨境走框架版等）。
- 断言实现在 `app/eval_assertions.py`，**只算可计算的事实、不调模型**，所以同一份产物跑两遍通过率完全一致，能当基线用。
- 报告落 `eval/reports/eval-<时间>.json`，含每条 case 的 draft 全文，可 `--replay` 复核。
- 退出码：全过 `0`，有失败 `1`，可以直接挂 CI。
- 评估自带 `MemorySaver`，不依赖 PostgreSQL 是否启动，也不会污染生产 thread。
- 断言口径要跟着需求演进：新增一类需求，先写断言再改实现；断言写宽了等于没写（预算那条别放过 15% 的偏差）。

### 第一次跑基线的收获（6/20 → 20/20）

首次全量只有 6 条通过，但每一条失败都指向一个真缺陷，不是"模型今天心情不好"：

| 现象 | 根因 | 修法 |
|---|---|---|
| 11 条 0.8–1.7 秒秒败、0 天无草稿、`error` 为空 | `_origin_from_text` 只认"从X出发"，"北京出发去三亚"被判成没说出发地 → `missing_info` 非空 → supervisor 直接结束 | 正则补"X出发""X去Y"两档，仍挂城市白名单避免"酒店到景区"误判 |
| 超预算类 3 条（最多超 45%） | 不是估算错，是需求本身不可行，系统却没有"如实交代"的出口 | 新增 `_budget_note`：超 5% 就写清缺口与三个选项；断言改成 `budget_ok_or_disclosed` |
| `cd-banna` "2大1小" 没进人数 | `_people_stated` 只认"两大一小" | 正则加 `\d+\s*大\s*\d+\s*小`，人数 = 大 + 小 |
| `xa-dunhuang` 某天整天没活动，两次跑还是不同的天 | 当天主题是 70 km 外的玉门关，被 55 km 剪枝线整组剪光 → 有主题、没活动的空白日 | `_prune_far_groups` 末尾回退：全被剪光时保留最远一组 |
| `xian-add-one-day` 最后一天没活动 | 返程日不排景点是合理设计 | 断言用 `each_day_has_activity` 的 `except_last` |

大量原则：**断言写宽了就没意义，写窄了会逼模型做错事**（比如逼它假装压进预算）；
**同一条用例两次跑出不同结果，本身就是缺陷信号**（`xa-dunhuang` 一次空 D5、一次空 D4）。

当前基线：**20/20 全过**，报告 `eval/reports/baseline-20of20.json`（含每条 draft 全文，可直接 `--replay` 复核）。
下次改动后掉一条就说明动了不该动的东西，先比这份再改。

**末日口径**（2026-12-02 统一）：`each_day_has_activity` 一律带 `except_last`，因为
planner 里 `is_last_day` 明确把返程日改成"上午退房、机场简餐、不再排景点"；同时补了一条
`last_day_is_return`——末日可以不排景点，但备注/主题/交通里必须出现返程信号（机场、车站、退房、
返程日）。这样既不会被合理设计误伤，也不会放过"最后一天一片空白还什么都不说"。

---

## 十二、run 台账：重启不丢单

改之前 `server.py` 的 `_RUNS` 是个普通字典：进程一重启，前端手里所有 `run_id` 全部 404，
用户等了一分半的规划凭空消失，而且没有任何报错——这是最伤体验的一类故障。

现在每次状态变化都写 `agent_run`（`app/run_store.py`），内存只当缓存：

```text
POST /internal/runs          → 立刻写一条 status=running
每次 patch(status/…)         → upsert 一次（含 state 全文，约 80 KB）
服务启动                     → 把残留的 running 标成 failed/interrupted
GET  /internal/runs/{id}     → 内存没有就读库，重建 Run 对象
```

几个刻意的地方：

- **JSON 存 TEXT 不存 JSONB**：只需要整份取回，不按字段查；少一层适配，也避免 psycopg 的类型坑。
- **写库失败不挡业务**：落库挂了用户仍要拿到行程，错误只记日志并计数，`/healthz` 的 `runs.write_errors` 能看到。
- **没有 PG 就退回内存**：`runs.backend=memory`，行为和以前一样，但至少不再是"悄悄丢"。
- **无效的只有事件流**：重启后 `GET .../events` 会 404（缓冲在进程内存里），但 `GET .../itinerary`、`.../markdown` 都还在。这一条写进了 404 文案，前端不用猜。

验证方式（本地起服务后）：

```powershell
# 1) 发起一单，记下 run_id
# 2) 杀掉进程、重新 uvicorn
# 3) 同一个 run_id 仍能取到
curl -H "X-Internal-Token: dev-internal-token" http://127.0.0.1:8100/internal/runs/<run_id>
curl -H "X-Internal-Token: dev-internal-token" http://127.0.0.1:8100/internal/runs/<run_id>/itinerary
```

实测：重启后 `status=completed`、`itinerary` 完整返回（标题 + 3 天），事件流按上述口径 404。

---

## 十三、跨行程长期记忆

目标不是"记得上次去了哪"，而是"记得这个人一贯怎么玩"：不吃辣、带娃、讨厌赶、住要近景区。
下次他只说"成都去西安 3 天"，这些不用再说。

**存什么**（`user_memory`，只存稳定事实）：故意不存目的地、日期、这一趟的预算数字——那是一次性输入。

| kind | 例子 | 来源 |
| --- | --- | --- |
| `dietary` | 不吃辣、素食、清真 | requirements.dietary |
| `taboo` | 不购物、不爬山 | requirements.taboos |
| `travel_type` | 亲子、情侣、家庭 | requirements.travel_type（非"自由行"才算） |
| `pace` | 轻松 / 紧凑 | requirements.pace（"适中"是默认值，不记） |
| `hotel` | 近景区、带早餐 | requirements.hotel_preference（默认值不记） |
| `interest` | 古城、自然风光、博物馆 | requirements.interests |
| `budget_habit` | 人均每天约 500 元 | 由 budget/人数/天数算出的量级 |

**怎么用**：只在"首轮规划"且"这一轮没说这个维度"时补。合并规则是**只补不覆盖**：

- 忌口/禁忌是追加语义——他说"这次随便吃"，上次的"不吃辣"仍然成立，去重后合并。
- 节奏/出行类型/住宿是替换语义——他说"这次要特种兵"，上次记的"轻松"让位。
- `budget_habit` 只写进 notes 当参考，**不会替这一趟定预算**。

合并结果会进 `requirements`，planner 与 adjust 都从那里读，所以不用改 prompt。
trace 里会留一行实证：`[intake] 沿用历史偏好：兴趣积累「古城」…`。

**接口**：

```powershell
GET    /internal/memory/{user_id}                    # 看记住了什么 + 一句话画像
DELETE /internal/memory/{user_id}?kind=dietary       # 删某一类
DELETE /internal/memory/{user_id}                    # 全清
```

**为什么先不做向量检索**：一个人几十条、维度固定、查询条件就是"这个用户 + 这个维度"，
精确匹配比向量召回更准、更好解释、零额外依赖。要接 BGE-M3 + pgvector 时只换 `memory.load()`
与 `merge()` 的实现，调用方（intake/engine）不用动。

**边界**：记忆按 `user_id` 归档，`POST /internal/runs` 的 `user_id` 为空就不读也不写；
没有用户体系时这一层是透明的，不会凭空造画像。

---

## 十四、澄清：interrupt 原地挂起

改之前：intake 发现缺人数 → supervisor 直接 `END` → server 报 awaiting → 前端把答案拼成
一句话**再发一次 plan**。用户只是补了个人数，系统却把 intake、research 全重跑了一遍，
体感像"又从头开始"。而且旧代码注释里自己也写着"v2 没有 interrupt 挂起"。

现在：`clarify` 节点调 `interrupt(questions)`，图停在那里，状态存进 checkpointer；
`POST /internal/runs/{id}/resume` 用 `Command(resume=answers)` 从**那一行**继续，
答案拼进 query 后只重跑 intake 之后的部分。

```text
缺信息 → supervisor → clarify → interrupt（挂起，状态已存档）
                            ↓  resume(answers)
                          clarify 返回 → supervisor → intake（带着补充信息）
```

几个必须踩准的点：

- **clarify 节点不能包 `graph._node`**：那层 `try/except` 会把 `interrupt()` 的挂起信号吞成 `error`。
- **最多问两轮**：`clarify_round >= 2` 后 intake 不再追问天数/人数/预算，按默认值往下走（缺什么写进使用说明）。目的地是硬缺，仍然要问。
- **兼容老数据**：`state.interrupted` 为假的旧 run 走原来的"合并句子重排"路径，升级后不会变成死路。
- **重启也能续**：挂起状态在 PG 里，杀进程后重新 `resume` 一样能接着跑（实测通过）。

**端到端实测**（本地 8100）：

| 步骤 | 结果 |
| --- | --- |
| `POST /runs` "想去云南玩" | 25 秒后 `awaiting`，4 个追问（天数/人数/出发地/预算） |
| `POST /runs/{id}/resume` 只答天数+人数 | `mode=resume`，出发地/预算按默认补；约 110 秒后 `completed` |
| 重启服务后再 `resume` 另一条挂起的 run | 仍是 `mode=resume`，`completed`，行程完整 |

## 十五、三层联调：Java 后端 ⇄ 本服务

前端只认 `/api`，永远不直连 8100。所以"Python 自测通过"只说明契约的一半成立，真正要验的是
后端那一跳有没有把字段接住。本轮把三层（Vue → Spring Boot 8080 → 这里 8100）真跑了一遍，
方式是：登录 demo 账号 → `POST /api/v1/trips/{tripId}/generate` → 轮询 `/runs/{runId}` →
`POST /runs/{runId}/resume` → 取 `/itinerary` 和 `/history`。

结论与三处踩坑：

- **字段命名必须两边都给**：Java 的 `RunPayload` / `ItineraryPayload` 按 `run_id`、`trip_id`、
  `error_code` 反序列化（snake_case），而本服务早先的 `GET /runs/{id}`、`/itinerary` 返回的是
  `runId`（camelCase）。结果：`trip_id` 恒为空、成稿的 `status` 恒为 `unknown`（前端据此多显示一次
  "生成中"）。现在这几个响应**同时给两种命名**，任何一边都不该因为改名而崩。
- **`user_id` 不能用 `principal.getName()`**：Java 的 principal 是 `AuthenticatedUser` record，
  没实现 `Principal`，`getName()` 退化成 `toString()`——带 sessionId 和权限清单，**每次登录都不一样**。
  这个串当 user_id 传下来，`user_memory` 里就会攒出一堆一次性 key，跨行程记忆永远命中不了。
  已改为传用户主键（`1`）。
- **`trip_id` 要落库**：之前 `StartRunBody.trip_id` 收下了却没存，进程重建的 run 丢了 trip_id，
  状态接口只能回空串。台账表已加 `trip_id`、`user_id` 两列，`init()` 用
  `ALTER TABLE ... ADD COLUMN IF NOT EXISTS` 补老库。

实测链路（本地 H2 + 关闭 Redis）：

| 步骤 | 结果 |
| --- | --- |
| `POST /api/v1/trips/{id}/generate` "想去西安玩" | 8 秒后 `awaiting`，事件流推来 `clarify` 帧，含 4 个追问（field/question/hint/optional） |
| 只补天数再 resume | 又停在 `awaiting`，**第二轮只问人数**（出发地/预算已按默认补） |
| 补人数再 resume | 约 50 秒后 `completed`，`/itinerary` 取回「西安 3 天 2 晚 · 古城慢游（修订版）」 |
| `/history` | 4 条：用户原话 → 第一轮追问 → 第二轮追问 → 成稿摘要（由 `run.end` 回写） |
| 换一单再发（同账号） | trace 出现 `[intake] 沿用历史偏好：历史消费水平：人均每天约 500 元、节奏沿用「轻松」、兴趣积累「安静」` |

一个容易误判的点：`PlannerView` 的 tripId 是 `trip-20261202-abcd` 这种字符串，而后端
`AgentRunStageTracker` 只把**数字** tripId 折成七段进度（纯对话 run 不该点亮任何一段）。
这不算 bug——新的规划页不用七段进度，它自己按 SSE 事件算时间线；走七段的是 ChatView 那条链路，
它的 tripId 是数字主键。

## 十六、地点约束兜底：语料补高德缺的字段

高德给得了坐标、门票、营业时间，给不了「双廊镇内车辆限行要停外围」「海舌每日限流 200 人、
必须提前 1 天在游云南预约」——而这类约束才是行程被判不可行的真实原因。

这些字段来自离线语料实验（`experiments/graphrag/`，17 篇大理攻略 → 311 条约束、44 个地点有硬约束），
抽取规则在 `experiments/graphrag/extract_constraints.py`，产物拷到 `data/constraints/dali.json`。

接入只有两处，都在 `app/tools/route.py` 的 `schedule_period` 循环里：

```python
poi = constraints.enrich_poi(poi)      # 高德没给 open_time / booking 时补上
warnings = constraints.notes_for(poi)  # 限行、闭馆、票价分歧转成排期提醒
```

三条硬规则：

- **只补空、不覆盖**。`enrich_poi` 只在字段为空时写入，高德有值就用高德的（实时优先于离线快照）。
- **「预约」要认准**。语料里「无需预约」「预订海景房」都会命中 `reservation` 字段，只认
  `advance_days` 或「必须预约/预约制/实名预约」这类强信号，其余一律不填——宁可漏，不要吓人。
- **重复要挡**。预约信息落进 `booking` 后由行程单「提示」行展示，`notes_for` 就不再重复，
  只留提示行放不下的（限行、闭馆、票价区间）。

实测（`cd-dali-5d`，2026-12-02）：三塔补到 `07:30-18:30`；海舌排在 19:33 时直接报
「已过开放结束 18:00，需改次日或换点」——这条在接入前不可能出现，因为高德没给海舌的开放时间。
160 条单测与 `cd-dali-5d` 评估均通过，未改动任何调度逻辑。

### 闭环怎么走（少哪一段都会漏）

一条约束要在四个环节都落地，才算真的闭环：

| 环节 | 位置 | 状态 |
| --- | --- | --- |
| ① 排程补字段 | `route.schedule_period` → `constraints.enrich_poi` | 新增 |
| ② 排不下就换点 | `planner._swap_overdue`：已过闭馆且同城有候补 → 当场替换并重排 | 新增 |
| ③ 质检判 P0 | `critic.rule_issues`：`已过开放结束`／`固定闭馆日` → P0 | 原有 |
| ④ 重排兜底剔除 | `planner.repair_assignment` → supervisor 回 planner | 原有，补了无 `poi_id` 按标题剔 |
| ⑤ 用户收到行动项 | `finalize._constraint_checklist` → `booking_checklist` | 新增 |

②之所以必要：重排走的是模型，`call_planner` 拿到的是**质检的问题文本**，看不到"这个点 18:00 关门"
的原始数据，很可能照着原样再排一遍；`repair_assignment` 又只在"模型修订不可用"时才触发。
所以在排程阶段就换掉，把 P0 消灭在产生之前——换不掉（没有同城候补）才落警告，交给后面三环。

⑤补的是确定性：LLM 写的预约清单只覆盖它想到的点，行程里排了「必须提前 1 天在游云南预约」的点，
清单里就必须有这一条；已有同类条目（同景点 + 同诉求）的不重复加。

对应测试在 `tests/test_schedule_open_hours.py`：闭馆剔除（含无 `poi_id`）、换点成功、
无候补时放弃（不硬塞远处景点）、未报警告的点不被误删。

数据更新方式：重跑实验目录的 `extract_constraints.py`，再把 `constraints.json` 覆盖
`data/constraints/dali.json` 即可；新增城市按同样格式加 `data/constraints/<city>.json`，
需同步扩 `constraints.py` 的加载逻辑（当前只加载大理，非大理城市查不到就是空，不影响主流程）。

## 十七、景点池不放住宿 POI

`cd-dali-5d` 的 review 抓到过一条 P0：第 2 天 16:22–17:22 排了一个「景点」，名字是
「大理云瑶·View设计师智能观景美宿(龙龛码头洱海生态廊道店)」，而当天住宿字段写的是古城解花隅——
行程单自己跟自己打架。

根子在高德：这家民宿的 `typecode` 是 **110000**（风景名胜；风景名胜相关；旅游景点），
所以 `text_search(types="风景名胜")` 和 typecode 前缀过滤都挡不住它，只能看名字。

`gather.collect_city_bundle` 现在两道关，都在景点截断到 `limit` **之前**：

1. `_is_lodging(name)`：名字含 酒店／民宿／客栈／宾馆／旅馆／青旅／青年旅舍／美宿／公寓／招待所 的直接丢；
2. 住宿采完后按 `id` 交叉剔一遍：同一个 POI 不可能既是景点又是住宿，这条比名称规则可靠，
   用来兜住名字里看不出来的（「XX·View」这种）。

别把这个判断塞进 `_is_junk`——`_is_junk` 还兼管住宿采集，加进去会把酒店全过滤掉。

对应测试在 `tests/test_gather_lodging.py`（名称识别、不误伤景点、按 id 剔、空集不动）。

### 同一个景区的子节点只留两个

高德把「大理古城」拆成十几个子节点：`大理古城-南门楼` 77.2、`-玉洱园` 77.2、`-红龙井门` 77.2、
`-人民英雄纪念碑` 74.8、`-大理基督教堂` 73.6、`-诚心井` 73.6……父节点「大理古城」79.6，
只高 2~4 分。111 个候选里前 24 名有 11 个是它，14 个名额被一个景区吃掉了 9 个，
排出来的行程"看着景点很多，其实没走出几百米"——review 里「节奏空」「动线折返」两条就是这么来的。

`_collapse_sub_pois(attrs, cap=2)`：名字形如 `父-子` 或 `父·子` 的归到一组，每组留分数最高的 2 个
（通常是父节点 + 一个子节点），折叠在截断到 `limit` **之前**做，腾出的名额由别的景区补上。

只认 `-` 和 `·` 两种分隔符：靠名字直接拼接的（`大理古城红龙井`）不归组，
否则「洱海」会把独立的「洱海生态廊道」当成子节点吃掉。

实测（大理，limit=14）：古城子节点 **9 → 1**，双廊古镇、苍山、崇圣寺三塔、喜洲古镇、
理想邦、苍山门、南诏风情岛、龙龛古渡、洱海公园全部进来。

测试在 `tests/test_gather_subpois.py`（最长父名前缀、`·` 分隔、无分隔符不归组、
父 + 最优子保留、无子节点时不动、父没采到时子节点自己成组）。

## 十八、把饭排进时间轴，别留说不清的空档

`cd-dali-5d` 的 review 里，同一件事被报了三次：P0「10:21 结束、16:22 才开始，空档近 3.5 小时」、
P1「第 3 天玉洱园与三塔之间空档 4 小时」、P1「午餐未指定具体餐厅」。
根因是一个：**`meals` 只挂在 `day.meals` 上，`activities` 里没有它**——行程时间轴中午饭是不存在的，
质检读时间轴就是一段空白，用户读就是"中午没饭吃、店也没定"。

两处一起改：

1. `planner._splice_meals(activities, meals)`：把午餐/晚餐作为 `kind="meal"` 的条目插进时间轴。
   午餐跟上午最后一个活动，晚餐插在晚上活动之前；默认 12:00 / 18:30，与下一活动冲突就压缩到最少 20 分钟。
   餐条目的 `cost` 恒为 0——餐费在 `meals` 里独立汇总，否则会重复计进门票。`meals[i]["time"]` 同步改成真实时段。
2. `route.build_day_activities`：下午起点不再写死 `starts["下午"]`，改成
   `min(max(上午结束 + 50, 12:00), starts["下午"])`——上午收得早，吃完午饭就直接接下午，不干等到 14:00。
   没有上午活动的抵达日保持原样。

配套的三处"别把自己插的饭当成景点"：
- `critic.rule_issues`：重复景点、轻松节奏数点、转场日数点，全部排除 `kind="meal"`；
- `common.day_span_minutes`：跳过 meal，否则一顿 19:30 的晚饭会把全天判成"10 小时偏紧"；
- `schemas.Activity` 加 `kind` 字段（默认 `sight`），前端可以据此区分景点与餐。

测试在 `tests/test_meal_timeline.py`（9 条：插位、迟到压缩、不重叠、无晚上活动时追加、
不计钱、空输入不动、critic 不数饭）与 `tests/test_day_pacing.py`（3 条：上午短则下午提前、
上午长则等午饭、抵达日不变）。

## 十九、三处口径修正：谁算热门、钱算谁的、返程几点

都不是新功能，是同一份 review 里被模型误判或说不清的地方。

**① 「避开网红点」要影响候选排序。** 用户说了"避开人多的网红点"，候选里最高分的还是
崇圣寺三塔，质检自然判"与诉求自相矛盾"。没有热度数据，用高德评分做代理：
`rating ≥ 4.5` 记 `CROWD_RATING`，命中时 `score - 12`（`CROWD_PENALTY`，只压一档不剔除），
并在候选里加 `crowd_warning` 让模型看见冲突。触发词 `CROWD_WORDS`（网红/人多/拥挤/排队/清静/小众…）
从 `taboos`、`notes`、`pace` 里找。

**② 金额口径写进摘要。** 质检说过"简餐按 120 元/人计偏高"，其实是 2 人小计 120、人均 60。
`common.digest` 里把 `meals` 拆成 `人均` / `小计`，payload 顶部加 `party`：
`{people: N, note: "activities.cost、meals.小计、day_cost、total_cost 都是全队合计"}`。

**③ 返程班次要落到 notes。** 原来只写"留足去机场时间"，等于没说，质检判"未给返程时刻、
无法判断是否冲突"。最后一天改成读 `research.long_transport.return`：有 `trainno + depart`
就写"返程 G1234 16:00 出发，提前 2 小时到站"，只有 `depart_time` 也写上，都没有才保留通用提示。

顺带：`digest` 里最后一天没有酒店时显示"返程日不住宿"，而不是留空让模型当成漏排。

测试在 `tests/test_crowd_and_budget.py`（7 条）。

## 二十、把「行程看起来说得通」变成硬约束

review 的 issue 数会随模型采样上下飘，但有一类反复出现的 P0 不属于采样噪声——
它们每次都指向同一件事：**模型写出来的行程，几何上/时间上根本不成立**。
这一节把这些都改成代码层规则，不再指望 prompt 或事后 revise。

**① 出行方式决定交通估算。** `local_route.prime_local_legs` 原来不分方式，一律先查公交、
查不到再查步行，于是自驾 10 公里被写成「步行 136 分钟」、包车去海东被写成「地铁/公交 144 分钟」，
当地交通费被压到 94 元。现在 `_mode_of(travel_type)` 把方式归成 `transit`/`walking`/`driving`，
按方式调 `transit_v5`/`walking_v5`/`driving_v5`，缓存里记 `mode`，`lookup` 发现方式不符就
返回 `None`（防止同一段坐标在公交行程与自驾行程之间串用）。

**② 返程日收着排。** `RETURN_DAY_MAX_MINUTES = 180`：最后一天白天逛点累计超过 3 小时就不排，
要留给退房、取行李、赶车。`_trim_day(..., keep_first=False)` 连第一个点也砍——
「4 小时苍山 + 返程航班」不该出现在同一份行程里。

**③ 节奏上限落到分钟。** `PACE_MAX_MINUTES = {轻松: 330, 适中: 420, 紧凑: 540}`。
每天只有 2-3 个点，但每个都 3-4 小时，「轻松」就成了空话。`_trim_by_pace` 按原顺序累加，
超了就不排后一个，至少保留一个（`keep_first=True`）。

**④ 跨天近似重名算重复。** `_near_duplicate`：短名 ≥4 字、长名以短名开头、多出 ≤4 字，
就算同一处（「龙龛码头」vs「龙龛码头观景台」），不让它占两天。阈值卡这么紧是为了不误伤
「洱海公园」与「洱海生态廊道」。

**⑤ 喧闹街区不进候选。** 评分再高也只是「热门」；`CROWD_NAME_HINTS`（红龙井/人民路/护国路/
洋人街/酒吧街/夜市/步行街）本身就是人挤人的地方，用户说「避开人多」时直接剔出候选，
用户点名的点除外。

**⑥ 摘要不许撒谎。** 模型一边写「全程避开双廊、理想邦」，一边把双廊排进 Day4。
`_sanitize_summary` 现在多挡一道 `_drop_false_avoid`：把行程里其实去了的点从「避开」清单里划掉，
全被划掉就连这半句一起删。原有的「住沙溪一晚但房订在大理」由 `STAY_CLAIM` 处理，同一处。

**⑦ 返程日按最后一晚的住处算动线。** 最后一天 `hotel_obj` 为 `None`，动线锚点会退回城市中心
（大理州中心在下关东侧），于是「海东理想邦」看着只有 10 公里。现在 `stay_point` 跨天保留
最后一晚的住址，返程日按它判断远近。

**⑧ 住宿候选要覆盖片区。** 按城市 `text_search` 只会回老城聚集的客栈（大理实测 8 家全在古城），
洱海东岸、喜洲一家都进不来，planner 就只能全程住古城、东岸日必然折返。现在
`_far_districts` 拿景点当锚点补采周边住宿，`_diversify_hotels` 再按距主锚点分档保底名额
（≤8km / ≤25km / 更远各留 2 家）；`rank_hotels` 必须先全量排再挑，否则远片区距离扣分重，
提前截断就永远进不来。

**⑨ 单日片区约束（含实测车程）。** `_enforce_district`：每天以「模型给这天定的主题点」为锚，
直线超 20 公里（`DISTRICT_KM`）的点不排；直线在 8~20 公里之间的，再查一次
`route.local_leg` 的真实车程，超过 45 分钟同样不排——直线判据挡不住「三塔↔理想邦」这种
直线 13 公里、实际绕湖 40 分钟的组合。**这里踩过一个坑**：第一版写的是
`local_route.local_leg`，但 `local_leg` 定义在 `app.tools.route`，模块上没有这个属性，
`except Exception` 把 `AttributeError` 全吞了，等于车程判据从来没生效过。现在直接
`from app.tools.route import local_leg`，并用 `monkeypatch` 把「车程 50 分钟剔除 / 28 分钟保留」
两条行为钉进测试。

**⑩ 剔除之后要给当天收尾。** 片区约束和节奏上限都会把点砍掉，砍完只剩一个远点，
用户就是「开一小时车逛两小时」。`_fill_same_district` 在当天只剩一个点、且该点距住处
超过 12 公里时，从候选里补一个同片区（距该点 15 公里内）的点；返程日则不补远点，
改为「8 公里内找不到就放宽到 12 公里」，让最后一天至少有个近处活动。

**⑪ 晚餐锚点：近处回住处，远端就地吃。** `_build_meals` 原来按「当天最后一个活动」选餐厅，
于是「在喜洲吃完晚饭、再摸黑开 40 分钟回古城」；后来改成「距酒店超 5 公里就锚回酒店」，
又矫枉过正：白天在双廊（东岸，直线 24 公里、绕海 45 分钟），晚上 18:30 被排回古城人民路吃饭，
等于「先返程 40 分钟、再出门找饭」，凭空多一趟跨岸往返——质检直接判 P0 折返。
现在按**回程车程**分段（`DINNER_BACKTRACK_MIN = 35`）：先查 `local_leg` 实测分钟，
没缓存按远郊均速估；车程 ≤ 35 分钟锚回住处（吃完就回房），超过 35 分钟就**原地吃完再返程**，
只跑一趟，并在晚餐 `why` 里写明「餐后约 N 分钟车程回住处」。直线判据在这里没用：
双廊到古城直线 24 公里，喜洲 19 公里，两者差不出「隔不隔湖」。

**⑫ 住宿跟着当天最后停的地方走。** `_resolve_hotel` 原来按城市只选一次
（`cache[city_name]`），四晚全钉在古城：白天跑到双廊、喜洲，晚上照样回古城睡，
第二天早上再横穿一趟。现在改成排完当天动线再定住宿（`_last_stop`），规则三条：
①锚点是**当天最后一个有坐标的活动**，不是次日第一站——按次日选会为了明早省一趟，
把今晚变成再跨一次湖；②昨晚住处距今天结束点 ≤ `STAY_SAME_KM`（8 km）就连住，不搬行李；
③换宿必须把到结束点的距离缩短 `STAY_GAIN_KM`（5 km）以上，否则维持原酒店。
**踩过的坑**：第一版按"次日锚点"选，结果第 3 天在西岸玩完、为次日的东岸景点搬到东岸住，
次日又被片区约束拉回西岸，一天两次跨海——锚点方向错了，比不换更糟。
动线仍按**前一晚住处**算（`hotel_point = stay_point`），当晚住哪只用于晚餐返程判据。

**⑬ 换宿声明也要对账。** 摘要写「第三晚起换宿双廊海东」，`days[].hotel` 却四晚都是古城。
`SWITCH_STAY_CLAIM`（换宿/改住/移住/搬到/换到）抽出来的地名必须能在某晚的酒店名或地址里
找到前两个字；找不到就删这半句。顺带把 `STAY_CLAIM` 的对账从「城市名」改成「城市名 +
酒店名/地址」——大理全境的 `city` 都叫「大理」，只比城市等于没比。

**⑭ 说了避开热门，就压一大档。** `CROWD_PENALTY` 从 12 分提到 25 分：热门点之间的分差
常有 20+，压 12 分等于没压，候选前十名还是清一色网红点。

**⑮ 片区是排期的单位，也是补采的单位。** 逐日自洽有个死穴：模型把双廊塞进西岸日，
全天围着双廊转，当天的点之间当然都不远，`_enforce_district` 挑不出毛病——但它跟住处、
跟返程日的关系没人管。纯几何也判不出隔湖（双廊—喜洲直线 8 公里，绕湖 45 分钟）。
所以改成先归片区再排：

- `app/utils/district.py` 从高德 `address` 抽「XX镇/乡/街道」，抽不到按最近有标签点 ≤6 km 归属，
  最后把重心 5 km 内的片区合并。实测大理：市区 5 / 双廊 5 / 喜洲 3 / 挖色 1。
- `_balance_districts` 找每天的主片区，不属于主片区的点先挪到主玩那片的那天，挪不走才丢，
  记进 `_district_drops`；同片拆成两天时再按点数匀一次，别让一天 3 个、一天 1 个空转一下午。
- `_district_anchors` 给「有景点但 3 km 内房源不足 2 家」的片区补采住宿，
  `_diversify_hotels(priority=)` 每片保底一家——按距离分桶时双廊总被海东、喜洲挤掉。
- `_top_up_attractions` 反过来给「景点数不足 3」的片区补景点：市区按分数截断后常只剩
  古城、苍山门、三塔三个点，分给两天必有一天空转。补进来的点直接沿用该片区标签。
- `build_candidates` 的 `scored[:12]` 改成「每片先取 2 个再按分数补」，否则刚补进来的点
  分数低、整片被截掉，等于白补。

**⑯ 三处「到了就关门」的兜底。** ①18:00 后才开始的景点一律不排（`_drop_late_pois`）：
高德很多寺庙没有 `open_time`，`_swap_overdue` 判不出闭门，排出过「19:03 游本主庙」。
夜游、夜市、演出、酒吧不在此列。②返程日不再排前一天刚去过的点（`_drop_repeat_of_prev`，
同名或 3 km 内都算重复），返程日上限从 180 分钟压到 120。③`_hotel_reason` 首位写「位于X片区」、
末尾带门牌，摘要里「住宿跟着次日走」统一改写成「跟当天收尾走」。

**⑰ 质检必须看到坐标，否则它会凭店名猜。** `digest()` 原来只给 `hotel` 一个店名，
质检于是把「北风摩旅驿站」（实际在小宁邑，距洱海生态廊道 2.1 km）判成「在古城、当天折返 20 公里」。
现在 activities 与 hotel 都带 `location`（"经度,纬度"）和 address，
`CRITIC_SYSTEM` 也写死：判位置只能用地址与坐标推算，拿不到就按 P1「信息待核实」，
不许凭店名/路名推测。

测试：`tests/test_return_day.py`（3 条）、`tests/test_summary_honesty.py`（6 条）、
`tests/test_district.py`（6 条，含实测车程两条）、
`tests/test_district_balance.py`（6 条）、`tests/test_next_day_claims.py`（3 条）、
`tests/test_return_day_repeat.py`（4 条）、`tests/test_late_pois.py`（5 条）、
`tests/test_tool_loop.py` 新增 `test_lookup_ignores_measured_leg_of_another_mode`。

**一条实测校正：critic 说的「跨湖」并不总是真的。** 探针量过：喜洲→双廊走海北公路只有
8.8 公里、自驾 25 分钟，并不是 critic 说的「40 公里 1 小时」。所以这一节的阈值只按
高德实测车程定，不按 review 的措辞定——按 critic 收紧到 30 分钟，会把「古城→喜洲 43 分钟」
这种正常一日游也砍掉，反而制造更多「白天空档」。

## 二十一、官方口径层：能回到原页查到的价，才叫「官方」

攻略语料能回答「哪里好玩」，回答不了「到底多少钱」——同一天三塔的票价有 73、75、110 三个说法，
索道费干脆不在语料里。这一层只收**政府部门批复、景区官网、机场/运营方公告**，并且加了一条
比「标个 tier 字段」更硬的规矩：**每条事实的引文必须真的出现在抓下来的正文里**。

**目录与分工**（`experiments/graphrag/official/`）

- `sources.json`：源清单。加一条源必须同时登记 `issuer` / `tier` / `publish`，
  没有出处的链接进不来。tier 分 `gov`（政府批复）/ `operator`（运营方）/ `operator_archive`
  （运营方历史价表）/ `official_media`（州级官方账号发布）。
- `fetch_official.py`：抓取并复用 `clean_corpus.clean` 洗成纯文本，落 `official/raw/<id>.txt`。
- `manual_facts.json`：人工核过的事实条目，每条带 `source_id` + `quote`。
- `extract_official.py`：**校验引文**。`norm(quote) in norm(正文)` 不成立就丢弃并记进
  `dropped`，输出 `official_constraints.json`，同时复制到 `data/constraints/dali_official.json`。

**已经落地的官方事实（7 条）**

| 对象 | 字段 | 口径 | 出处 |
|---|---|---|---|
| 苍山感通索道 | cable_fare | 单程 65 元 / 往返 100 元 | 大理市发改局〔2025〕6 号批复 |
| 苍山洗马潭索道 | cable_fare | 往返 335 元（含天龙八部城、地质公园、电瓶车） | 景区官网 2019 价格表（标 stale） |
| 崇圣寺三塔 | ticket | 75 元 / 含电瓶车 110 元 | 同上（标 stale） |
| 洱海大游船 | ticket | 142 元 | 同上（标 stale） |
| 大理机场 | shuttle_schedule | 古城→机场 20 元（原价 25，8 折）、下关 12 元、机场→大理站 15 元 | 大理市融媒体中心 2026-10 公告 |
| 大理机场 | checkin_deadline | 起飞前 90 分钟开始办票、30 分钟截止 | 云南机场集团服务承诺 |

**接进排程的三条规则**（`app/tools/constraints.py`）

1. **官方价优先**：有政府批复/官网挂牌价时，`notes_for` 直接给「官方价：单程 65 元、往返 100 元
   （大理市发改局 批复）」，不再输出「门票各来源不一，以官方为准」这种没结论的话。
2. **旧口径不重复报**：2019 官网的「感通 115 元含地质公园」已被 2025 批复取代，
   只要新源在场就跳过旧条目；仍在用的历史价一律带「以最新公示为准」。
3. **索道不是门票的一部分**：`CABLE_BY_AREA` 把苍山类景点挂到对应索道上，
   行程提示变成「苍山感通索道另计：单程 65 元、往返 100 元」——这是预算最常漏的一块。

**这一层故意留白的地方**：餐饮没有官方逐店数据（只有零星「滇菜名店」获奖名单，
覆盖不到古城里的具体餐馆），所以「午餐：就近解决」不能靠官方库解决；
它要靠点评类语料，而那类数据没有官方背书，不放进这一层。

测试：`tests/test_official_constraints.py`（4 条）——引文可追溯、政府条目必须自动校验通过、
官方价压过第三方区间、苍山门票不含索道、历史价必须标注。



## 二十二、出稿后回传命中：让前端知道「这次用了知识库的哪几条」

出稿之后，`app/kg_report.py` 从成稿的 `segments[].poi_id` 收集本趟真正用到的地点，
转成图谱节点键 `poi:<id>`，异步 POST 到 Java 后端的 `/internal/v1/knowledge/hits`。

三条设计取舍：

1. **只回传节点，不回传边**。agent 手里只有 POI id，没有图谱的边键；哪两条边算"这次走过"
   要看节点之间在库里连没连，这件事后端一条 SQL 就能算，agent 自己拼容易和后端对不上。
2. **异步 + 静默失败**。上报走 `threading.Thread`，超时 3 秒，连不上只写 debug 日志——
   知识图谱是展示层，不能因为它挂了让用户拿不到行程。`APP_KG_REPORT_ENABLED=false` 可整体关掉。
3. **库里没有的点由后端丢掉**。图谱只覆盖 GraphRAG 试验集（839 个实体），而规划用的是高德
   全量 POI，一份 3 天行程里常常只有一半不到在库内。硬写进去会在图上留下一堆没有名字的空点，
   所以后端按 `kg_node` 过滤一遍，把丢掉的键放进响应的 `missing` 里。

配置（`app/config.py`）：`APP_BACKEND_BASE_URL`（默认 `http://127.0.0.1:8080`）、
`APP_KG_REPORT_ENABLED`（默认开）。改稿接口 `/internal/runs/{id}/edit` 出稿后同样会上报，
保证"点了改稿"之后图上的点亮跟着换。

实测：大理三天两晚 `606dbe02c7b3`，9 个 POI 里 5 个不在库内，落库 4 节点 + 3 条边。

## 成稿回调（`app/java_callback.py`）

出稿后把成稿推给 Java 的 `POST /internal/v1/agent/runs/{runId}/complete`，让这次规划真正落进
`itineraries`。在此之前成稿只活在 agent 进程内的 run 台账里，服务一重启，"生成过的行程"就从
历史里消失了——聊天记录里只剩一句"行程已生成"。

与 Java 侧的事件流路径互为兜底：Java 在 `run.end` 时也会自己拉一次成稿，但它依赖"收尾那一刻
Java 正挂着这条 run 的流"。Java 先重启、流断了、或者从另一台机器触发，那条路就接不到；
agent 主动推的这一条不受影响。

三条设计取舍：

1. **只在 `completed` 时推**。追问、失败、取消都没有成稿，推上去只会写出一堆点不开的空版本。
2. **异步 + 失败只记日志**。走 `threading.Thread`，超时 5 秒，5xx 重试一次、4xx 不重试
   （报文错了再发也一样）。推送挂掉不能把已经跑完的一轮判死。
3. **按 `run_id` 幂等**。Java 侧 `itinerary_runs.run_id` 是主键，重复推送不会写第二版；
   改稿（`PUT /internal/runs/{id}/itinerary`）不走这条通道，避免把同一个 run 的多个版本混在一起。

配置：`APP_BACKEND_BASE_URL`（与知识图谱回传同一项）、`APP_ITINERARY_CALLBACK_ENABLED`（默认开；
离线跑评测时关掉，否则会往业务库写假行程）。测试里 `tests/conftest.py` 默认把它关掉——
否则跑一遍测试就会往开发库灌一堆假行程。

