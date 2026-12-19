# agent_core · 多智能体旅游规划引擎

FastAPI + LangGraph 实现的旅游规划服务。它把口语化需求整理成结构化条件，调用地图、交通、天气等工具，经过规划、质检和修订后输出行程与证据；后端通过 `/internal/*` 调用，浏览器不直连本服务。

## 日常使用

在完整应用里由 IDEA 的共享运行配置 `TripStar - 启动整套` 统一启动；它的 Python 子配置使用项目内 `.venv`，加载 `travel-planner/.env.local` 并直接运行 `uvicorn server:app`。也可以在 IDEA 中单独运行 `TripStar - 智能体 (Python)`。

只有做终端调试时才单独运行 CLI。使用项目内已经安装好依赖的 `.venv`，在本目录执行：

```powershell
# 一次生成并导出全部格式
../.venv/Scripts/python.exe main.py -q "成都出发，去云南5天4晚，两个人，预算8000，休闲不累" --export all

# 交互模式
../.venv/Scripts/python.exe main.py
```

Linux/macOS 使用 `../.venv/bin/python`。单独使用 CLI 时，模型与地图密钥可放在本目录的 `.env`（模板见 [`.env.example`](.env.example)）；完整应用统一维护上一级的 `.env.local`。

交互命令：

| 命令 | 用途 |
| --- | --- |
| 直接输入需求 | 新建、继续或调整行程 |
| `/show` | 查看当前行程草稿/成稿 |
| `/edit <要求>` | 精确修改，如替换某天景点、换酒店、调顺序 |
| `/ask <问题>` | 行前问答 |
| `/export [md\|txt\|pdf\|png\|all]` | 导出当前行程 |
| `/state`、`/new`、`/admin`、`/quit` | 状态、新会话、后台数据和退出 |

常用一次性参数：`-q/--query`、`--thread`、`--export`、`--no-echo`。

## 内部结构

```text
agent_core/
├── server.py                 # FastAPI 外壳：/healthz、/internal/runs、行程与 SSE
├── main.py                   # 可选终端入口
├── adapter.py / events.py    # 行程适配与事件通道
├── rework.py                 # 编辑列表 -> 确定性重排（不把手工改稿交给模型随意发挥）
├── app/
│   ├── config.py             # 配置与路径（默认基于本目录）
│   ├── engine.py / graph.py  # 会话引擎与 LangGraph 编排
│   ├── agents/               # intake / clarify / research / planner / critic / adjust / finalize 等
│   ├── tools/                # 高德、路线、天气、住宿、火车、知识图谱、Java 桥、导出
│   ├── mysql.py              # MySQL 连接与 SQL 执行；业务记录统一写 tripstar_agent
│   ├── storage/db.py         # 行程/咨询/线路的 MySQL 数据访问
│   └── utils/                # 地理、文本、行政区等纯函数
├── data/                     # 省份、风格、城市说明与大理约束等静态语料
├── eval/                     # 回归样例
├── scripts/                  # 评估与检查辅助
└── tests/                    # 离线 pytest 用例
```

主要职责：

- **需求理解**：抽取目的地、天数、人数、预算、偏好、硬约束；关键信息缺失时先澄清。
- **检索与工具调用**：外部工具集中在 `app/tools/` 且可降级；未配置高德/模型/火车接口时使用本地规则与估算，不伪装成实时数据。
- **编排与质检**：Supervisor 按意图路由，Critic 检查预算、时间冲突、闭馆与路线；必要时回到修订。
- **确定性改稿**：`rework.py` 对前端提交的完整编辑清单本地重算，不让模型推翻用户明确改动。
- **导出**：Markdown、微信文本、PDF、长图 PNG；字体通过当前系统发现的字体名解析，亦可用 `APP_AGENT_FONT_FILE` 指向私有字体，不依赖机器绝对路径。
- **持久化**：业务记录（行程、咨询、线路、run 台账、长期记忆）全部写同实例 MySQL `tripstar_agent`；LangGraph 多轮图状态按约定只留进程内 `InMemorySaver`。服务固定单实例单 worker（SSE 订阅在进程内）。

## 配置

完整应用的有效配置来自环境变量与 `travel-planner/.env.local`：

- `DEEPSEEK_API_KEY`：未配置时 `llm_enabled=false`，走规则/估算。
- `AMAP_API_KEY`：地图查询与路线；未配置自动降级。
- `TAVILY_API_KEY`：核实时效信息，未配置时相应内容标注需核实。
- `APP_AGENT_INTERNAL_TOKEN`：与后端相同，保存于 `.env.local`，IDEA 的智能体运行配置负责加载。
- `APP_AGENT_DB_URL`：MySQL `tripstar_agent` 的 JDBC/mysql URL；`DB_USERNAME`、`DB_PASSWORD` 与后端共用。缺少连接配置或驱动时服务启动报错，不再退回 SQLite/内存持久化。
- `APP_AGENT_CACHE_DIR`、`APP_AGENT_OUTPUT_DIR`、`APP_AGENT_LOG_DIR`：产物与日志路径覆盖；它们不是数据库。
- `pymysql`、`cryptography` 已在 `requirements.txt`，项目 `.venv` 已安装；`app/config.py` 自动读取上一级 `travel-planner/.env.local` 的数据库、令牌与密钥，部署时进程环境变量优先。IDEA 原生运行配置通过 `SDK_NAME=TripStar Agent` 绑定项目 `.venv`，不要再退回只装少量包的 conda 基础解释器。

独立运行时完整变量说明见 [`.env.example`](.env.example)。

## 测试与静态检查

只测本目录：

```powershell
cd agent_core
../.venv/Scripts/python.exe -m pytest tests -q
../.venv/Scripts/python.exe -m ruff check app server.py main.py adapter.py events.py rework.py tests
```

用例通过 monkeypatch 回放固定报文，不需要真实 API Key 或外网。`scripts/eval_runs.py` 等回归评估会调用真实模型，属于可选手工评估。

## 成稿回调（`app/java_callback.py`）

出稿完成后，智能体主动调用 Java 的 `POST /internal/v1/agent/runs/{runId}/complete`，把成稿推入业务库 `itineraries`；请求携带 `run_id`、`trip_id` 与成稿，Java 侧按 `run_id` 幂等落库，并与 Java 订阅事件流时自行拉取的路径互为兜底。

- 仅在 `completed` 时推送；追问、失败、取消没有成稿，不写空版本。
- 使用后台线程异步发送，超时 5 秒；5xx 重试一次，4xx 不重试，发送失败只记日志，不影响已经完成的规划结果。
- `APP_BACKEND_BASE_URL` 是回调与知识图谱共用的 Java 基地址；`APP_ITINERARY_CALLBACK_ENABLED` 默认开启，离线评测或批量测试关闭，避免把样例行程写进业务库。测试夹具已默认关闭。
- `APP_ITINERARY_CALLBACK_ENABLED` 的模板已加入 [`.env.example`](.env.example)。回调只落新成稿，后续改稿仍走 Java 自己的修订持久化通道，不混用同一个 run 的多个版本。

## 已知边界

- 票价为估算或已配置数据源结果，不替代 12306、航司、酒店实时库存与下单；出行前需要再次核实价格、天气、开放时间和预约要求。
- 行程、咨询、线路、run 台账与用户记忆在 MySQL 中跨重启保留；LangGraph 多轮会话存档只在进程内，重启未完成会话需重开，SSE 旧连接不能跨进程续接。
- 跨境行程仅提供城市框架、交通口径与出行清单，签证和入境政策以官方渠道为准。
- 模型调用会产生费用，长行程和多轮修订会增加调用次数；预算不可行时系统如实给出缺口，不擅自降低出行标准凑数。

容器镜像定义见 [`Dockerfile`](Dockerfile)，完整编排见上一级 `docker-compose.yml`。
