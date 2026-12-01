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

---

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
    SUP -->|缺数据| RESEARCH[Research 信息采集]
    SUP -->|缺草稿| PLANNER[Planner 行程编排]
    PLANNER --> CRITIC[Critic 质检]
    SUP -->|有 P0 问题| PLANNER
    SUP -->|调整意图| ADJUST[Adjust 调整]
    SUP -->|问答意图| QA[QA 行前问答]
    SUP -->|质检通过| FINAL[Finalize 锦囊与出稿]
    INTAKE --> SUP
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

状态由 LangGraph `TripState` 传递，`InMemorySaver` + `thread_id` 支持多轮；`/new` 会切换新线程。

工具集与工具调用循环：

- 共 12 个工具（`app/tools/registry.py`）：景点/酒店检索、天气、地名解析、驾车/步行/骑行/电动车/公交五类路径规划 2.0、大交通估算、实时车次、城市一键采集。
- 问答节点（QA）对"怎么走 / 多远 / 打车还是地铁"这类问题会走 `app/agents/tool_loop.py` 的工具循环：模型先挑工具取真实距离与耗时，再组织答案；拿不到数据就退回普通生成，回答不会中断。
- 排程节点（Planner）对市内 2~12 km 的段用 `app/tools/local_route.py` 实测一次（每天最多 2 段、整份行程最多 4 段），命中后时间轴与交通费用一起用真实值，失败自动回退几何估算。

事件与轨迹（`events.py` + `app/engine.py`）：

- 每个节点跑完会发 `agent.result`，载荷带 `agent / round / status / ms / digest / reason / output`；它是 Java 侧 `agent_traces` 表的**唯一数据源**，调试台靠它显示每个 Agent 的耗时、状态与降级原因。
- `step.start` / `step.end` 只服务前端进度动画，不带结果信息，落不了库——排查"轨迹表为空"时先看这两类事件的差别。
- 耗时按相邻 chunk 间隔计算（`stream_mode="updates"` 每吐一个 chunk 即代表一个节点完成），`output` 截断 480 字后入库，全文只留在响应里。

并发与失败处理：

- LLM 调用 3 次重试 + 退避；JSON 解析失败会做修复重试。
- 高德接口带 TTL 磁盘缓存（POI 7~30 天、天气 3 小时、路径 12 小时），断网时命中缓存。
- 修订轮模型失败时，会**自动修复上一版**（去重、单日减负、剔除夜间远点、压缩高价门票），而不是退回低质量兜底排程。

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
| `AMAP_JS_KEY` | 高德 JS Key（预留给前端地图，终端版不调用） |
| `FEIZHU_API_KEY` / `FEIZHU_BASE_URL` | 飞猪适配层；未配置网关时大交通走估算 |
| `DEFAULT_ORIGIN` | 默认出发城市，默认成都 |
| `MAX_REVISIONS` | 质检-修订最大轮数，默认 2 |
| `REQUEST_TIMEOUT` | 单次外部请求超时（秒） |
| `PRECISE_LOCAL_ROUTE` | 市内交通是否用高德路径 2.0 实测覆盖估算，默认 `1`；设为 `0` 则全部走几何估算 |

> 不要把 `.env` 提交到公开仓库；`.gitignore` 已忽略。

---

## 七、测试

```powershell
python tests\test_smoke.py          # 不联网、不耗 API：JSON 解析、距离、排序、渲染、四种导出
```

端到端验收（会调用真实 API，首次约 1~3 分钟）：

```powershell
python main.py -q "成都出发，去云南5天4晚，两个人，预算8000，休闲不累" --export all
```

产物写入 `outputs/`，同时落库 `data/trip_planner.db`。

---

## 八、已知限制

1. **票价非实时**：未接飞猪/12306 网关时，机票高铁按距离与公开区间估算，出行前必须自行锁价。
2. **天气窗口有限**：高德预报约 4 天，超出部分标注为参考。
3. **POI 信息可能滞后**：门票、开放时间、预约要求以景区官方渠道为准；行程单末尾会列出质检遗留问题。
4. **多轮状态在内存**：`InMemorySaver` 随进程结束丢失；长期会话可换持久化 checkpointer。
5. **跨境行程**：签证、入境卡、国际交通需人工补充，系统只做城市框架与地面安排。
6. **成本**：一次完整生成约 6~8 次 LLM 调用，长行程或多次修订会增加消耗。

---

*本项目仅用于行程规划辅助，不构成任何预订承诺；出行前请核实证件、票务、天气与景区公告。*
