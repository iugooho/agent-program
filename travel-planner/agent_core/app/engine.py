"""会话引擎：驱动 LangGraph、导出文件、写库，并维护多轮对话状态。"""

from __future__ import annotations

import hashlib
import json
import re
import time
from datetime import datetime
from functools import lru_cache
from pathlib import Path
from typing import Any

from langchain_core.messages import HumanMessage
from langgraph.checkpoint.memory import InMemorySaver
from rich.console import Console
from rich.text import Text

from app.config import settings
from app.graph import build_graph
from app.llm import chat_text
from app.prompts import SMALLTALK_SYSTEM, smalltalk_prompt
from app.storage.db import db
from app.tools.export import export_all, safe_filename


ADJUST_HINTS = (
    "改", "换", "加", "减", "删", "去掉", "不要", "别", "调整", "重新", "安排", "优化",
    "预算", "住", "吃", "多住", "少", "便宜", "贵", "省", "轻松", "慢", "紧凑", "一天", "两天",
)
QUESTION_HINTS = ("吗", "?", "？", "怎么", "如何", "多少", "几点", "能不能", "可以", "有没有", "推荐", "值得", "需要", "要不要", "在哪")

# ---------------------------------------------------------------- 闲聊识别
# 天数/晚数（含中文数字，覆盖"加一天丽江"这类调整指令）
_DAY_SPAN = re.compile(r"[一二两三四五六七八九十\d]+\s*(?:个)?\s*(?:天|日|晚)")
# 强旅行信号：出现这些就是需求，绝不当闲聊
_TRAVEL_STRONG = re.compile(
    r"\d+\s*个?人|预算|人均|往返|单程|机票|航班|高铁|动车|火车|自驾|租车|包车|导游|"
    r"行程|攻略|景点|景区|门票|酒店|民宿|住宿|美食|餐厅|开放时间|"
    r"当地特色|特色菜|吃什么|吃点|口味|清真|素食|不吃辣|不辣|住"
)
# 身份/问候/感谢类短语
_SMALLTALK_RE = re.compile(
    r"你是谁|你叫什么|你叫啥|你是什么|介绍[一下]*[你]?自己|自我介绍|"
    r"你是\s*(?:ai|AI|人工智能|机器人|程序|助手)|你(?:能|会)(?:做|干)(?:什么|嘛)|"
    r"有什么功能|怎么用|如何使用|"
    r"你好|您好|哈喽|嗨|在吗|在么|在不在|谢谢|感谢|多谢|辛苦了|再见|拜拜|"
    r"\bhi\b|\bhello\b|\bhey\b|\bbye\b",
    re.I,
)
# 旅行动作词：与地名同时出现即可判定为旅行需求
_TRAVEL_VERBS = (
    "去", "玩", "游", "逛", "加", "减", "删", "换", "改", "住", "吃",
    "排", "安排", "规划", "路线", "推荐", "预订", "订", "天气", "气温", "几点",
)
_GREETING_RE = re.compile(r"你好|您好|哈喽|嗨|在吗|在么|在不在|\bhi\b|\bhello\b|\bhey\b", re.I)
_THANKS_RE = re.compile(r"谢谢|感谢|多谢|辛苦了")
_BYE_RE = re.compile(r"再见|拜拜|\bbye\b", re.I)

_GREETING_REPLY = (
    "你好，我是小风，这个终端里的旅行规划助手。\n"
    "想去哪、几天、几个人、预算多少，一句话告诉我，我就把行程排出来。"
)
_THANKS_REPLY = "不客气，随时喊我。行程想改就直接说，比如「加一天丽江」或「换一家近景区的酒店」。"
_BYE_REPLY = "路上注意安全。行程单可以随时 /export 导出，要重新规划就 /new 开一段新的。"
_FALLBACK_REPLY = (
    "我是小风，你的旅行规划助手，负责把「去哪、几天、几人、预算」变成可以直接出发的行程。\n"
    "把出发地和目的地告诉我，配上天数、人数、预算，我就能开始排。"
)


@lru_cache(maxsize=1)
def _place_names() -> tuple[str, ...]:
    """从 provinces.json 读出省名与城市名，作为地名白名单。"""
    path = Path(__file__).resolve().parents[1] / "data" / "provinces.json"
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except Exception:  # noqa: BLE001
        return ()
    names: list[str] = []
    for province, info in data.items():
        names.append(province)
        cities = (info or {}).get("cities") or []
        names.extend(str(c) for c in cities)
    return tuple(n for n in names if n)


def has_travel_signal(text: str) -> bool:
    """判断这句话是否在讲旅行需求（而不是闲聊）。"""
    t = (text or "").strip()
    if not t:
        return False
    if _DAY_SPAN.search(t) or _TRAVEL_STRONG.search(t):
        return True
    # 只提地名还不够（"你好，我在成都"只是打招呼），要配一个旅行动作词
    if any(name in t for name in _place_names()) and any(w in t for w in _TRAVEL_VERBS):
        return True
    return False


def looks_like_smalltalk(text: str) -> bool:
    """识别闲聊/身份类提问；宁可漏判也不误判旅行需求。"""
    t = (text or "").strip()
    if not t or len(t) > 30:
        return False
    if has_travel_signal(t):
        return False
    if _SMALLTALK_RE.search(t):
        return True
    return len(t) <= 8


def _static_reply(text: str) -> str:
    """问候/感谢/告别用预置话术，省一次模型调用。"""
    if _BYE_RE.search(text):
        return _BYE_REPLY
    if _THANKS_RE.search(text):
        return _THANKS_REPLY
    if _GREETING_RE.search(text):
        return _GREETING_REPLY
    return ""


class TripPlannerEngine:
    def __init__(self, thread_id: str | None = None, echo: bool = True) -> None:
        self.checkpointer = InMemorySaver()
        self.graph = build_graph(self.checkpointer)
        stamp = datetime.now().strftime("%Y%m%d-%H%M%S")
        self.base_thread = thread_id or f"trip-{stamp}"
        self.thread_id = self.base_thread
        self.echo = echo
        self.console = Console()
        self._trip_seq = 1
        # 给 HTTP 外壳挂事件回调：每进出一个节点就吐一条；终端模式下留空
        self.on_event = None

    # ------------------------------------------------------------------ 状态
    def _config(self) -> dict[str, Any]:
        return {"configurable": {"thread_id": self.thread_id}}

    def snapshot(self) -> dict[str, Any]:
        snapshot = self.graph.get_state(self._config())
        return dict(snapshot.values or {})

    def reset(self) -> str:
        """开启一段新行程（新 thread，旧行程仍可在 DB 里查到）。"""
        self._trip_seq += 1
        self.thread_id = f"{self.base_thread}-{self._trip_seq}"
        return self.thread_id

    # ------------------------------------------------------------------ 执行
    def _run(self, payload: dict[str, Any]) -> dict[str, Any]:
        nodes: list[str] = []
        rounds: dict[str, int] = {}
        # stream_mode="updates" 每吐一个 chunk 就代表一个节点跑完了，
        # 所以"这个节点的耗时"= 本 chunk 到达 - 上一个 chunk 到达（首个节点从上一次开始算）
        last_arrived = time.perf_counter()
        try:
            for chunk in self.graph.stream(payload, self._config(), stream_mode="updates"):
                arrived = time.perf_counter()
                for node, update in chunk.items():
                    nodes.append(node)
                    rounds[node] = rounds.get(node, 0) + 1
                    if self.on_event:
                        self.on_event("step.start", node)
                    if isinstance(update, dict):
                        for line in update.get("trace") or []:
                            if self.echo:
                                self.console.print(Text(str(line), style="dim"))
                    if self.on_event:
                        self.on_event("step.end", node)
                        # 轨迹表认的是 agent.result：它带 status/ms/digest/reason，
                        # step.end 只有节点名，落不了库
                        self.on_event(
                            "agent.result",
                            node,
                            self._result_of(update, rounds[node], arrived - last_arrived),
                        )
                        # 节点自己跑过工具循环时，把每次调用的载荷补发成 tool.result：
                        # 工具跑在 LangGraph 的执行上下文里，自己发事件会丢，统一在这里发
                        if isinstance(update, dict):
                            for call in update.get("tool_calls") or []:
                                if not isinstance(call, dict):
                                    continue
                                extra = {k: v for k, v in call.items() if k != "name"}
                                self.on_event("tool.result", str(call.get("name") or "tool"), extra)
                last_arrived = arrived
        except Exception as exc:  # noqa: BLE001
            if self.echo:
                self.console.print(Text(f"[engine] 执行出错：{exc}", style="bold red"))
            raise

        state = self.snapshot()
        if "finalize" in nodes:
            state = self._persist(state)
        try:
            db.log_inquiry(self.thread_id, str(payload.get("intent") or ""), str(payload.get("query") or ""))
        except Exception:
            pass
        return state

    def _result_of(self, update: Any, round_no: int, seconds: float) -> dict[str, Any]:
        """把一个节点的产出压成轨迹字段：状态、耗时、输出指纹和可读摘要。"""
        data = update if isinstance(update, dict) else {}
        status = "ok"
        reason = ""
        if data.get("error"):
            status, reason = "error", str(data.get("error"))
        elif data.get("degraded"):
            status, reason = "degraded", str(data.get("degraded_reason") or data.get("reason") or "")
        try:
            raw = json.dumps(data, ensure_ascii=False, sort_keys=True, default=str)
        except (TypeError, ValueError):
            raw = str(data)
        return {
            "round": round_no,
            "status": status,
            "reason": reason[:512],
            "ms": max(0, int(seconds * 1000)),
            "digest": hashlib.sha256(raw.encode("utf-8")).hexdigest()[:16],
            "output": raw[:480],
        }

    def _persist(self, state: dict[str, Any]) -> dict[str, Any]:
        markdown = state.get("final_markdown") or ""
        if not markdown:
            return state
        title = (state.get("draft") or {}).get("title") or "旅行行程单"
        stamp = datetime.now().strftime("%Y%m%d_%H%M")
        base = f"行程单_{safe_filename(title)}_{stamp}"
        try:
            exports = export_all(markdown, title, ["md", "txt"], base_name=base)
        except Exception as exc:  # noqa: BLE001
            exports = {"md_error": str(exc)}
            if self.echo:
                self.console.print(Text(f"[export] 导出失败：{exc}", style="yellow"))
        saved_path = exports.get("md", "")
        try:
            db.save_itinerary(
                state.get("draft") or {},
                state.get("requirements") or {},
                str(state.get("query") or ""),
                self.thread_id,
                saved_path,
            )
        except Exception:
            pass
        try:
            self.graph.update_state(self._config(), {"saved_path": saved_path, "exports": list(exports.values())})
        except Exception:
            pass
        state = dict(state)
        state["saved_path"] = saved_path
        state["exports"] = list(exports.values())
        return state

    # ------------------------------------------------------------------ 对话
    def chat(self, text: str, intent: str = "auto") -> dict[str, Any]:
        text = (text or "").strip()
        if not text:
            return self.snapshot()

        # 闲聊/身份提问：直接回复，不进图、不写状态，避免污染行程
        if intent == "auto" and looks_like_smalltalk(text):
            return self._smalltalk(text)

        state = self.snapshot()

        if intent == "auto":
            if not state.get("draft"):
                intent = "plan"
            elif self._looks_like_adjust(text):
                intent = "adjust"
            elif self._looks_like_question(text):
                intent = "ask"
            else:
                intent = "adjust" if len(text) <= 30 else "ask"

        payload: dict[str, Any] = {
            "query": text,
            "messages": [HumanMessage(content=text)],
            "intent": intent,
            "trace": [],
        }

        if intent == "plan":
            payload.update(
                {
                    "requirements": None,
                    "missing_info": [],
                    "research": None,
                    "draft": None,
                    "review": None,
                    "revisions": 0,
                    "final_markdown": "",
                    "answer": "",
                    "saved_path": "",
                    "exports": [],
                    "adjust_done": False,
                }
            )
        elif intent == "ask":
            payload.update({"answer": "", "intent": "ask"})
        elif intent == "adjust":
            payload.update({"adjust_done": False, "review": None, "intent": "adjust"})

        return self._run(payload)

    def plan(self, text: str) -> dict[str, Any]:
        return self.chat(text, intent="plan")

    def _brief_context(self) -> str:
        """给闲聊回复一点上下文，让"小风"知道现在排到哪一步了。"""
        state = self.snapshot()
        req = state.get("requirements") or {}
        draft = state.get("draft") or {}
        if draft:
            dests = "、".join(str(x) for x in (req.get("destinations") or [])) or "行程"
            return (
                f"已有一份 {dests} {req.get('days') or ''}天{req.get('nights') or ''}晚 的行程，"
                f"预计 ¥{float(draft.get('total_cost') or 0):.0f}，已经质检过，可以直接改。"
            )
        if req:
            return (
                f"需求已解析到一半：{req.get('origin') or ''} → "
                f"{'、'.join(str(x) for x in (req.get('destinations') or []))}，但还没排出行程。"
            )
        return "还没有生成行程"

    def _smalltalk(self, text: str) -> dict[str, Any]:
        static = _static_reply(text)
        if static:
            return {"intent": "smalltalk", "answer": static, "trace": ["[小风] 闲聊（预置话术）"]}
        try:
            reply = chat_text(
                SMALLTALK_SYSTEM,
                smalltalk_prompt(text, self._brief_context()),
                temperature=0.5,
                max_tokens=400,
            )
            return {"intent": "smalltalk", "answer": reply, "trace": ["[小风] 闲聊回复"]}
        except Exception as exc:  # noqa: BLE001
            return {
                "intent": "smalltalk",
                "answer": _FALLBACK_REPLY,
                "trace": [f"[小风] 大模型不可用，用预置话术：{exc}"],
            }

    def ask(self, question: str) -> dict[str, Any]:
        return self.chat(question, intent="ask")

    def adjust(self, instruction: str) -> dict[str, Any]:
        return self.chat(instruction, intent="adjust")

    # ------------------------------------------------------------------ 导出
    def export(self, formats: list[str] | None = None) -> dict[str, str]:
        state = self.snapshot()
        markdown = state.get("final_markdown")
        if not markdown:
            raise RuntimeError("当前还没有生成行程，先规划一次再导出")
        title = (state.get("draft") or {}).get("title") or "旅行行程单"
        base_name = Path(state["saved_path"]).stem if state.get("saved_path") else None
        results = export_all(markdown, title, formats or ["pdf", "png", "txt", "md"], base_name=base_name)
        try:
            self.graph.update_state(self._config(), {"exports": list(results.values())})
        except Exception:
            pass
        return results

    # ------------------------------------------------------------------ 工具
    @staticmethod
    def _looks_like_adjust(text: str) -> bool:
        strong = ("改", "换", "删", "去掉", "不要", "加一天", "多住", "调整", "重新排", "优化")
        if any(word in text for word in strong):
            return True
        return any(word in text for word in ADJUST_HINTS) and not text.strip().endswith(("？", "?"))

    @staticmethod
    def _looks_like_question(text: str) -> bool:
        return any(word in text for word in QUESTION_HINTS)

    def current_markdown(self) -> str:
        state = self.snapshot()
        if state.get("answer"):
            return str(state["answer"])
        if state.get("final_markdown"):
            return str(state["final_markdown"])
        draft = state.get("draft")
        if draft:
            from app.render import render_markdown

            return render_markdown(draft, state.get("review"))
        return "还没有行程，先说一句需求吧，例如：去云南 5 天 4 晚，两个人，预算 8000，休闲不累。"


def create_engine(thread_id: str | None = None, echo: bool = True) -> TripPlannerEngine:
    if not settings.has_llm:
        raise RuntimeError("未检测到 DEEPSEEK_API_KEY，请在 .env 中配置后再运行")
    return TripPlannerEngine(thread_id=thread_id, echo=echo)
