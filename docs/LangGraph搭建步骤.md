# 用 LangGraph 搭 Agent：一步一步做

> 配套答案文件：`C:\Users\xxx\Desktop\TropPlanneragent.py`
> 配套设计文档：`docs/LangGraph智能体服务设计.md`
> 适用版本：`langgraph>=1.2,<1.3`（Python 3.10+，本机 3.13）

这份手册是从零到「能跑的旅游规划 agent」的十一步。每一步只做一件事，做完就能跑、能看到结果，再进下一步。

**别一上来就抄答案文件。** 建议在 `Desktop\lg-lab\` 里按步骤敲，每步一个独立 `.py`；走完十一步，你会发现答案文件就是这些步骤拼起来的。旧代码留着不删，出错时好回退。

每步的格式固定：**目标 → 写什么 → 跑什么 → 验收 → 坑**。

---

## Step 0 · 环境（10 分钟）

**目标**：一个能跑 LangGraph 的干净环境，版本锁死，别被小版本 API 变动坑到。

```powershell
cd C:\Users\xxx\Desktop
mkdir lg-lab; cd lg-lab
uv venv .venv --python 3.13
uv pip install --python .venv "langgraph>=1.2,<1.3" langchain-openai python-dotenv
.\.venv\Scripts\Activate.ps1
python -c "import langgraph, importlib.metadata as m; print(m.version('langgraph'))"
```

**验收**：最后一行打印出 `1.2.x`。

**坑**：
- 不要装 `langgraph` 最新大版本却不锁小版本。1.x 里 checkpoint 与流式接口还在动，锁 `>=1.2,<1.3` 最省心。
- Windows 上 `Activate.ps1` 可能被执行策略拦，改用 `.\.venv\Scripts\python.exe 脚本.py` 直接跑，别去改全局执行策略。
- `langchain-openai` 只是「用 OpenAI 协议调模型」的壳，DeepSeek 也用它，不需要装 `langchain` 全家桶。

---

## Step 1 · 第一个图：两个节点（20 分钟）

**目标**：搞清 LangGraph 的最小单位——节点是函数、边是顺序、`invoke` 是执行。

`01_hello.py`：

```python
from typing import TypedDict
from langgraph.graph import StateGraph, START, END

class S(TypedDict):
    text: str

def upper(s: S) -> dict:
    return {"text": s["text"].upper()}

def mark(s: S) -> dict:
    return {"text": s["text"] + " OK"}

builder = StateGraph(S)
builder.add_node("upper", upper)
builder.add_node("mark", mark)
builder.add_edge(START, "upper")
builder.add_edge("upper", "mark")
builder.add_edge("mark", END)

app = builder.compile()
print(app.invoke({"text": "hello langgraph"}))
```

```powershell
python 01_hello.py
```

**验收**：输出 `{'text': 'HELLO LANGGRAPH OK'}`。

**要理解的三句话**：
1. 节点返回值是**状态的增量**，不是整个状态。返回 `{"text": ...}` 就只改这个字段。
2. 节点之间只能通过 state 传递数据，不能靠全局变量或函数参数。
3. `START` / `END` 是虚拟节点，用来标记入口出口；没有 `END` 的图编译时会报错。

**坑**：节点函数返回 `None` 也行（表示不改状态），但别返回整个 state 对象——那会把别的节点刚写的东西覆盖掉。

---

## Step 2 · State 与 reducer（30 分钟）

**目标**：多个节点往同一个字段写时，谁覆盖谁、谁累加。

`02_state.py`：

```python
import operator
from typing import Annotated, TypedDict
from langgraph.graph import StateGraph, START, END

class S(TypedDict):
    text: str
    steps: Annotated[list[str], operator.add]   # reducer：追加，不覆盖

def a(s: S): return {"text": s["text"] + "A", "steps": ["a"]}
def b(s: S): return {"text": s["text"] + "B", "steps": ["b"]}

g = StateGraph(S)
g.add_node("a", a); g.add_node("b", b)
g.add_edge(START, "a"); g.add_edge("a", "b"); g.add_edge("b", END)
print(g.compile().invoke({"text": "", "steps": []}))
```

**验收**：`text` 是 `"AB"`，`steps` 是 `['a', 'b']`（两条都在）。把 `Annotated[list[str], operator.add]` 改成裸 `list[str]` 再跑一次，`steps` 只剩 `['b']`——这就是覆盖。

**为什么重要**：Step 6 的并行取数就是五个节点同时写状态。有 reducer 才能都留下；没有 reducer 就要像答案文件那样**五个节点各写各的 key**（`attractions` / `hotels` / …），两条路选一条，别混着用。

**坑**：`operator.add` 对 list 是拼接，对 dict 会报错。字典合并要自己写：

```python
def merge_dict(left: dict | None, right: dict | None) -> dict:
    return {**(left or {}), **(right or {})}
```

---

## Step 3 · 条件边与循环（40 分钟）

**目标**：让图会「看情况走」，并且**一定会停**。

`03_loop.py`：

```python
from typing import TypedDict
from langgraph.graph import StateGraph, START, END

class S(TypedDict):
    tries: int
    result: str

def work(s: S):
    return {"tries": s["tries"] + 1}

def check(s: S):
    return "retry" if s["tries"] < 3 else "done"

def finish(s: S):
    return {"result": f"共尝试 {s['tries']} 次"}

g = StateGraph(S)
g.add_node("work", work)
g.add_node("finish", finish)
g.add_edge(START, "work")
g.add_conditional_edges("work", check, {"retry": "work", "done": "finish"})
g.add_edge("finish", END)
print(g.compile().invoke({"tries": 0, "result": ""}))
```

**验收**：`{'tries': 3, 'result': '共尝试 3 次'}`。

**要理解**：`add_conditional_edges(源节点, 判定函数, {返回值: 目标节点})`。判定函数只返回字符串，不做事。

**坑（这条会烧钱）**：循环必须有计数器或明确的终止条件落在 state 里。答案文件里用的是 `retry < MAX_RETRY`，每轮 `retry += 1`；没有这个，模型一旦不满意就无限重排，一次 run 能把额度跑光。

---

## Step 4 · 接 DeepSeek（40 分钟）

**目标**：把「写死的规则」换成模型，先只做一件事——自然语言变结构化对象。

`.env`：

```
DEEPSEEK_API_KEY=sk-xxxx
```

`04_llm.py`：

```python
import os
from dotenv import load_dotenv
from pydantic import BaseModel, Field
from langchain_openai import ChatOpenAI

load_dotenv()

class ParsedTrip(BaseModel):
    origin: str | None = None
    destination: str | None = None
    days: int | None = Field(default=None, ge=1, le=30)
    people: int | None = Field(default=None, ge=1, le=20)

llm = ChatOpenAI(
    model="deepseek-v4-flash",
    base_url="https://api.deepseek.com",
    api_key=os.environ["DEEPSEEK_API_KEY"],
    temperature=0,
    timeout=30,
    max_retries=1,
    extra_body={"thinking": {"type": "disabled"}},   # 关思考，抽取任务要快要稳
)

prompt = "只抽取用户明确说过的信息，没说的字段留空，不要猜。"
trip = llm.with_structured_output(ParsedTrip).invoke(
    [("system", prompt), ("user", "成都出发，去云南5天4晚，两个人，预算8000")]
)
print(trip)
```

**验收**：打印出 pydantic 对象，`origin='成都' destination='云南' days=5 people=2`，`budget` 为 `None`（抽取模型里没这个字段，故意的——先只验证一件事）。

**坑（2026 年最容易踩的一条）**：
- `deepseek-chat` / `deepseek-reasoner` 官方已标注 2026-07-24 弃用，现在用 `deepseek-v4-flash` / `deepseek-v4-pro`。网上教程还全是老名字，照抄会 404 或行为异常。
- 思考开关靠 `extra_body={"thinking": {"type": "enabled"|"disabled"}}`，不靠换模型名。
- 字段一定要允许 `None`。字段写成必填，模型看不见就会**编一个**出来，而且你发现不了——这比报错危险得多。

---

## Step 5 · 工具（60 分钟）

**目标**：让模型能「查东西」，并且**工具挂了不拖垮整条 run**。

`05_tools.py`：

```python
import json
import urllib.parse
import urllib.request
from langchain_core.tools import tool

BASE = "http://127.0.0.1:8080"
TOKEN = "dev-local-token"

def _get(path: str, params: dict) -> dict:
    query = urllib.parse.urlencode(params)          # 中文参数必须编码
    req = urllib.request.Request(
        f"{BASE}{path}?{query}", headers={"X-Internal-Token": TOKEN}
    )
    try:
        with urllib.request.urlopen(req, timeout=8) as resp:
            return json.loads(resp.read().decode())
    except Exception as exc:
        return {"ok": False, "degraded": True, "reason": f"{type(exc).__name__}", "data": None}

@tool
def search_attractions(city: str, limit: int = 10) -> dict:
    """查询某城市的景点，返回 {ok, data, source, degraded}。"""
    env = _get("/internal/v1/tools/attractions", {"city": city, "limit": limit})
    if not env.get("ok"):
        return {"ok": True, "degraded": True, "reason": env["reason"],
                "data": [{"name": "目的地老城街区", "ticket": 0}]}
    return env

print(search_attractions.invoke({"city": "云南"}))
```

**验收**：Java 没起时打印 `ok=True, degraded=True`，`data` 是内置样例——**不是抛异常**。`reason` 应该是连接类错误（`URLError`），不是 `UnicodeEncodeError`。

**要理解**：`@tool` 只是把函数包成「模型能看懂的说明书」（名字 + docstring + 参数 schema）。真正调用它的是你的代码或 `ToolNode`，不是模型自己。

**坑**：
- **中文参数不编码会伪装成「服务没起」。** 我实测过：`city=云南` 直接拼进 URL，`urllib` 抛 `UnicodeEncodeError`，而你的降级逻辑会把它当成「Java 没启动」，排查半天找不到原因。统一走 `urlencode`。
- 工具里**永远不要抛异常**。异常会让整条 run 失败，而旅游场景的正确姿势是「这个源挂了，先在方案里标一手」。
- 工具返回值会被塞进上下文，所以别返回整页 HTML，先裁剪成结构化小对象。
- docstring 写清「什么时候用、参数含义」，模型的调用准确率一大半取决于这几句话。

需要模型自己决定调哪个工具时，走 `llm.bind_tools([...])` + 一个工具节点；答案文件里没走这条，因为五个取数是**固定流程**，图直接调度比让模型选更稳、更省 token。

---

## Step 6 · 并行扇出（40 分钟）

**目标**：五个数据源同时查，别串行等五个 HTTP。

`06_fanout.py`（把 State 换成字典 reducer 版，代码贴近答案文件）：

```python
import time
from typing import Annotated, TypedDict
from langgraph.graph import StateGraph, START, END

def merge(l, r): return {**(l or {}), **(r or {})}

class S(TypedDict):
    attractions: Annotated[dict, merge]
    hotels: Annotated[dict, merge]
    foods: Annotated[dict, merge]

def fan_out(s): return {}

def _fetch(name):
    def node(s):
        time.sleep(1)                      # 假装是网络耗时
        return {name: {"name": name, "t": time.time()}}
    return node

def join(s): return {}

g = StateGraph(S)
g.add_node("fan", fan_out)
g.add_node("attr", _fetch("attractions"))
g.add_node("hotel", _fetch("hotels"))
g.add_node("food", _fetch("foods"))
g.add_node("join", join)
g.add_edge(START, "fan")
for n in ("attr", "hotel", "food"):
    g.add_edge("fan", n)               # 同一个源扇出 → 同一 superstep 并行
    g.add_edge(n, "join")
g.add_edge("join", END)

t0 = time.time()
print(g.compile().invoke({"attractions": {}, "hotels": {}, "foods": {}}))
print(f"耗时 {time.time() - t0:.1f}s")
```

**验收**：三个 1 秒的节点，总耗时约 **1 秒**，不是 3 秒。

**坑**：
- 并行节点写**同一个 key** 而没有 reducer，会互相覆盖或直接报 `InvalidUpdateError`。答案文件的选择是各写各的 key。
- 扇出节点本身别干活，它只负责「同时点亮」下游。
- 真正上线时，工具调用要限并发（答案文件里是 `MAX_TOOL_CALLS` 的雏形），否则一次规划能打出十几个外部请求。

---

## Step 7 · Checkpoint 与追问（60 分钟）

**目标**：图能停在半路等人回答，回答完从**断点**继续，不重跑前面的节点。

`07_interrupt.py`：

```python
import operator
from typing import Annotated, TypedDict
from langgraph.checkpoint.memory import InMemorySaver
from langgraph.graph import StateGraph, START, END
from langgraph.types import Command, interrupt

class S(TypedDict):
    answer: str
    log: Annotated[list[str], operator.add]

def ask(s: S):
    value = interrupt({"questions": ["几个人出行？", "玩几天？"]})
    return {"answer": str(value), "log": ["ask"]}

g = StateGraph(S)
g.add_node("ask", ask)
g.add_edge(START, "ask")
g.add_edge("ask", END)

app = g.compile(checkpointer=InMemorySaver())          # 关键：必须带 checkpointer
cfg = {"configurable": {"thread_id": "t1"}}            # 关键：会话 id

print(app.invoke({"answer": "", "log": []}, cfg))      # 停在 interrupt
print(app.invoke(Command(resume="2 个人，5 天"), cfg))  # 从断点继续
```

**验收**：第一次 invoke 返回状态里带 `__interrupt__`，第二次带 `answer='2 个人，5 天'`。

**三个必须记牢的点**：
1. **没有 checkpointer 就不能 interrupt**，会直接抛错。暂停 = 把状态写盘，没盘就没法暂停。
2. `thread_id` 就是会话钥匙。恢复时必须用**同一个** `thread_id`，否则找不到断点，从头再来。
3. **节点会从头重跑。** resume 时 `ask` 从第一行重新执行，走到 `interrupt` 那一行才拿到返回值。所以 `interrupt` 之前**不要**调外部接口、不要写库、不要扣费——我实测过，那段代码会执行两遍。

**坑**：checkpoint 里存 pydantic 对象会报 `unregistered type __main__.Xxx`，未来版本直接拒绝。答案文件里的处理是给序列化器放行：

```python
from langgraph.checkpoint.serde.jsonplus import JsonPlusSerializer
serde = JsonPlusSerializer(allowed_msgpack_modules=[("__main__", "TripRequest")])
InMemorySaver(serde=serde)
```

---

## Step 8 · 流式与进度事件（40 分钟）

**目标**：把「跑到第几步了」实时吐出来，这就是前端进度条的数据源。

`08_stream.py`：

```python
import operator
from typing import Annotated, TypedDict
from langgraph.config import get_stream_writer
from langgraph.graph import StateGraph, START, END

class S(TypedDict):
    log: Annotated[list[str], operator.add]

def step_a(s: S):
    write = get_stream_writer()
    write({"event": "step.start", "node": "a", "label": "正在查景点"})
    return {"log": ["a"]}

def step_b(s: S):
    return {"log": ["b"]}

g = StateGraph(S)
g.add_node("a", step_a)
g.add_node("b", step_b)
g.add_edge(START, "a")
g.add_edge("a", "b")
g.add_edge("b", END)
app = g.compile()

for chunk in app.stream({"log": []}, stream_mode=["updates", "custom"]):
    print(chunk)
```

**验收**：能看到 `('custom', {'event': 'step.start', ...})` 和 `('updates', {'a': {'log': ['a']}})` 两类。

**坑**：
- `stream_mode` 传**列表**时，每块是 `(mode, payload)` 元组；传单个字符串时，直接是 payload。两种解包方式不一样，别混。
- `get_stream_writer()` 只有在流式模式下才有效；`invoke` 里调它拿不到 writer。
- 转 SSE 时帧格式固定：`event: step.start\ndata: {...}\n\n`（结尾必须有空行，否则浏览器不触发）。

**接着就能对上设计文档 §9**：`custom` 事件 → `step.start` / `tool.result`，`updates` 里出现 `__interrupt__` → `clarify` 事件，最后 `itinerary` → `run.end`。

---

## Step 9 · 校验打回循环（40 分钟）

**目标**：模型排出来的方案可能超预算、点位重复、一天塞四个景点。让图自己发现并重排，且**一定会收敛**。

`09_check.py` 核心就三行：

```python
def after_risk(s: S) -> str:
    errors = [c for c in s["checks"] if c["level"] == "error"]
    return "reschedule" if errors and s["retry"] < 3 else "compose"
```

配套改动：

- `risk_check` 节点做三件事：预算超支、点位重复、单日强度 > 3；有问题就 `retry += 1`。
- `route_and_schedule` 节点**要能改**：`retry > 0` 时免费景点优先、酒店换低价、每天点位从 3 降到 2。改不动的话，重排三轮结果一样，纯浪费 token。
- **占位槽不算点位**：答案文件里「自由活动」被重复校验误判过一次，改成 `note == "留白"` 的槽跳过查重。

**验收**：把预算改到 1000 跑一次，日志里应该看到 3 次「路线与排期」，最后仍然出行程，`warnings` 里有 `BUDGET_EXCEEDED`。

**坑**：重排逻辑如果只重跑「排期」而不改参数，结果必然一样——循环就变成死循环了。

---

## Step 10 · FastAPI 外壳与 Java 对接（半天）

**目标**：把它变成 Java 能调的服务，而不是命令行玩具。

`10_api.py`（示意，落地时按设计文档 §10 补鉴权与幂等）：

```python
import asyncio, json, uuid
from fastapi import FastAPI
from fastapi.responses import StreamingResponse
from pydantic import BaseModel

app = FastAPI()
graph = build_graph(...)            # 编译一次，进程内复用
RUNS: dict[str, dict] = {}

class RunIn(BaseModel):
    thread_id: str
    trip_id: str
    user_message: str

def sse(event: str, data: dict) -> str:
    return f"event: {event}\ndata: {json.dumps(data, ensure_ascii=False)}\n\n"

@app.post("/v1/runs")
async def start_run(body: RunIn):
    run_id = uuid.uuid4().hex
    RUNS[run_id] = {"queue": asyncio.Queue(), "buffer": [], "status": "running"}
    asyncio.create_task(_drive(run_id, body))
    return {"run_id": run_id, "status": "running"}

async def _drive(run_id: str, body: RunIn):
    cfg = {"configurable": {"thread_id": body.thread_id}}
    async for mode, chunk in graph.astream({"user_message": body.user_message}, cfg,
                                           stream_mode=["updates", "custom"]):
        event = "step" if mode == "updates" else "progress"
        RUNS[run_id]["buffer"].append((event, chunk))
        await RUNS[run_id]["queue"].put((event, chunk))
    RUNS[run_id]["status"] = "done"

@app.get("/v1/runs/{run_id}/events")
async def events(run_id: str):
    run = RUNS[run_id]

    async def gen():
        for event, chunk in run["buffer"]:          # 先回放，断线重连不丢
            yield sse(event, chunk if isinstance(chunk, dict) else {"raw": str(chunk)})
        while run["status"] == "running":
            try:
                event, chunk = await asyncio.wait_for(run["queue"].get(), timeout=15)
            except asyncio.TimeoutError:
                yield ": ping\n\n"                   # 心跳，防 60s 断连
                continue
            yield sse(event, chunk if isinstance(chunk, dict) else {"raw": str(chunk)})

    return StreamingResponse(gen(), media_type="text/event-stream")
```

**Java 侧同时要做三件事**：

1. `AgentServiceClient` 转发 `/v1/runs`，拿 `run_id` 存进会话。
2. `GET /api/v1/trips/{id}/stream` 中继 Python 的 SSE，前端只连 Java。
3. 内部工具接口 `GET /internal/v1/tools/*`，`SecurityConfig` 单独放行 `/internal/**`，只认 `X-Internal-Token`。

**验收**：`curl` 打 `/v1/runs` 拿到 `run_id`，再 `curl -N` 事件流，能看到逐条 `event:` 帧。

**坑**：
- SSE 别用 `invoke` 再一次性返回；必须 `astream`，否则进度条是假的。
- 一次 run 的 `thread_id` 要能对应上 Java 的会话，否则断线重连找不到 checkpoint。
- 事件先入 buffer 再入队列，客户端中途断开也能补齐——这是设计文档里「凭 tripId 重连订阅」的实现基础。

---

## Step 11 · 合起来验收

把前面十步拼成 `agent.py`，然后按这张表逐条验：

| # | 验收项 | 怎么验 | 期望 |
| --- | --- | --- | --- |
| 1 | 一句话出方案 | `python agent.py --demo` | 打印行程 + 预算 |
| 2 | 缺参追问 | `-m "去大理玩"` | 打出问题，回答后继续 |
| 3 | 断点续跑 | 同一 `--thread` 跑两次 | 第二次从 checkpoint 接着走 |
| 4 | 数据源降级 | 关掉 Java 服务 | 仍出行程，`warnings` 标注 |
| 5 | 超预算打回 | 预算改成 1000 | 重排 3 次后收敛 |
| 6 | 并行取数 | 看日志时间戳 | 五个源几乎同时返回 |
| 7 | 流式事件 | SSE 客户端 | 逐条 `event:`，无整段等待 |

---

## 常见坑速查

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| `interrupt` 直接抛错 | 编译时没带 checkpointer | `compile(checkpointer=...)` |
| 恢复后从头重跑 | `thread_id` 不一致 | 两次用同一个 id |
| 并行节点数据丢一半 | 写同一个 key 又没 reducer | 各写各的 key，或加 `Annotated[..., merge]` |
| 循环跑到额度烧光 | 缺终止条件 | `retry` 计数 + 上限 |
| resume 时重复调接口 | 副作用写在 `interrupt` 之前 | 挪到 interrupt 之后 |
| `unregistered type __main__.X` | pydantic 对象进 checkpoint | 给 serde 加 `allowed_msgpack_modules` |
| 模型返回 404 | 用了 `deepseek-chat` | 换 `deepseek-v4-flash` |
| 模型把没说的字段编出来 | 字段设成必填 | 抽取模型字段全设 `None` 默认 |
| stream 解包报错 | `stream_mode` 传了 list | 按 `(mode, payload)` 解 |

---

## 节奏建议

| 天 | 内容 |
| --- | --- |
| 第 1 天 | Step 0~3，把图、状态、条件边摸熟，不碰模型 |
| 第 2 天 | Step 4~5，接模型、接工具，先离线跑通再配 Key |
| 第 3 天 | Step 6~7，并行与追问，这两块是「像真系统」的分水岭 |
| 第 4 天 | Step 8~9，流式与打回循环 |
| 第 5 天 | Step 10~11，包服务、对接 Java、逐条验收 |

走完这十一 步，你手里的东西就和 `TropPlanneragent.py` 是同一套结构了，区别只是它已经帮你把降级、均衡排期、serde 放行这些坑踩过一遍。
