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

from langchain_core.messages import AIMessage, HumanMessage
from rich.console import Console
from rich.text import Text

from app import agent_logs, memory, scope_guard
from app.agents.common import history_text
from app.checkpoint import get_checkpointer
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
QUESTION_HINTS = (
    "吗", "?", "？", "怎么", "如何", "多少", "几点", "能不能", "可以", "有没有", "推荐", "值得",
    "需要", "要不要", "在哪", "什么时候", "什么季节", "几月", "哪个月", "为什么", "哪里", "哪家",
    "哪些", "咋",
)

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

# 接话用的时间/人数表达："12月去""下个月""周末""两个人"
_FOLLOWUP_TIME_RE = re.compile(
    r"\d{1,2}\s*月|[上下这那]\s*个?\s*月|周末|假期|寒假|暑假|国庆|春节|五一|十一|"
    r"春天|夏天|秋天|冬天|明[年春夏秋冬]|"
    r"\d+\s*个?\s*人|[一二两三四五六七八九十]\s*(?:个)?\s*人"
)

_GREETING_REPLY = (
    "在的，我是小风，智旅的行程助手。\n"
    "想聊哪儿、什么时候去、想省心还是想玩透，随便说；等你要真排一版行程了，再给我出发地、天数和预算就行。"
)
_THANKS_REPLY = "不客气，随时喊我。行程想改就直接说，比如「加一天丽江」或「换一家近景区的酒店」。"
_BYE_REPLY = "路上注意安全。行程单可以随时 /export 导出，要重新规划就 /new 开一段新的。"
_FALLBACK_REPLY = (
    "我在，智旅的行程助手小风。可以问我某个城市值不值得去、什么时候去合适、大概几天够用；\n"
    "想直接要一版行程，就把出发地、目的地、天数、人数和预算告诉我。"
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


# 纯知识问句：问某地"有什么景点/值不值得去"，不带行程参数（天数、预算、出发地），
# 这类问题直接查知识库作答，不该进规划去追问"玩几天"。
_PLACE_LOOKUP_WORDS = (
    "有什么景点", "有哪些景点", "什么景点", "哪些景点", "有什么好玩", "有哪些好玩",
    "好玩的地方", "有什么地方", "哪些地方", "值得去", "必去", "著名景点", "标志性景点",
    "景点推荐", "5a", "五a",
)
# 带这些词就是规划/改稿需求，哪怕句子里夹着"有什么景点"也按规划走
_PLAN_SIGNALS = (
    "行程", "攻略", "规划", "安排", "帮我排", "预算", "出发", "机票", "高铁", "动车",
    "酒店", "民宿", "住宿", "住", "人均", "多少钱", "几天",
)
# 说了人数就是在排行程（"北京有什么景点，2个人"），不是单纯问清单
_PEOPLE_SPAN = re.compile(r"\d+\s*个?\s*人|[一二两三四五六七八九十]\s*(?:个)?\s*人")


def looks_like_place_lookup(text: str) -> bool:
    """识别"北京有什么景点"这类纯知识问句（没有天数/预算等行程参数）。"""
    t = (text or "").strip()
    if not t or len(t) > 40:
        return False
    low = t.lower()
    if not any(word in low for word in _PLACE_LOOKUP_WORDS):
        return False
    if _DAY_SPAN.search(t) or _PEOPLE_SPAN.search(t) or any(word in t for word in _PLAN_SIGNALS):
        return False
    return any(name in t for name in _place_names())


def has_travel_signal(text: str) -> bool:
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
    # "我想吃辣"这种四字偏好：不带地名、也不带疑问，按长度兜底会被当闲聊，
    # 于是回一句"想去哪儿"；其实这是在改饮食，交给 adjust
    if scope_guard.taste_preference(t):
        return False
    if _SMALLTALK_RE.search(t):
        return True
    # 极短句才算闲聊，而且得"不带问题"：否则"成都天气怎么样"这种短问题
    # 会被当成闲聊，回一句"报天数人数"就答非所问了
    if len(t) <= 8:
        if any(word in t for word in QUESTION_HINTS):
            return False
        if any(name in t for name in _place_names()):
            return False
        return True
    return False


def looks_like_consult(text: str) -> bool:
    """
    咨询类问句：有疑问词，但没给"天数/人数/预算"这些硬参数。

    典型：「成都天气怎么样」「故宫门票多少钱」「西安值得去吗」。
    这类应该直接答，不该进规划去追问"玩几天"。
    """
    t = (text or "").strip()
    if not t or len(t) > 60:
        return False
    if not any(word in t for word in QUESTION_HINTS):
        return False
    if _DAY_SPAN.search(t) or _PEOPLE_SPAN.search(t):
        return False
    if "预算" in t or "人均" in t:
        return False
    return True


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
    def __init__(
        self,
        thread_id: str | None = None,
        echo: bool = True,
        checkpointer: Any | None = None,
        user_id: str = "",
    ) -> None:
        # 默认取进程级单例（PG 或内存），保证同一 thread 换引擎也读到同一份存档；
        # 测试/终端模式下可以直接注入一个 InMemorySaver
        self.checkpointer = checkpointer if checkpointer is not None else get_checkpointer()
        self.graph = build_graph(self.checkpointer)
        stamp = datetime.now().strftime("%Y%m%d-%H%M%S")
        self.base_thread = thread_id or f"trip-{stamp}"
        self.thread_id = self.base_thread
        self.echo = echo
        self.user_id = user_id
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
    def _run(self, payload: Any) -> dict[str, Any]:
        nodes: list[str] = []
        rounds: dict[str, int] = {}
        interrupted: Any = None
        # stream_mode="updates" 每吐一个 chunk 就代表一个节点跑完了，
        # 所以"这个节点的耗时"= 本 chunk 到达 - 上一个 chunk 到达（首个节点从上一次开始算）
        last_arrived = time.perf_counter()
        try:
            for chunk in self.graph.stream(payload, self._config(), stream_mode="updates"):
                arrived = time.perf_counter()
                for node, update in chunk.items():
                    # interrupt() 不是节点产出，而是一个特殊 chunk：
                    # 图停在这里等 Command(resume=...)，不能当成"节点跑完了"去发事件
                    if node == "__interrupt__":
                        interrupted = update
                        continue
                    nodes.append(node)
                    rounds[node] = rounds.get(node, 0) + 1
                    # 这个节点跑的过程中发起的模型调用先补上节点名再落日志：
                    # 节点在 LangGraph 的上下文里，自己拿不到 run 维度的事件通道
                    agent_logs.flush_llm(node)
                    if self.on_event:
                        self.on_event("step.start", node)
                    if isinstance(update, dict):
                        for line in update.get("trace") or []:
                            if self.echo:
                                self.console.print(Text(str(line), style="dim"))
                    result = self._result_of(update, rounds[node], arrived - last_arrived)
                    raw_calls = update.get("tool_calls") if isinstance(update, dict) else None
                    calls = [call for call in (raw_calls or []) if isinstance(call, dict)]
                    # 执行轨迹日志：一行一个节点，带耗时/状态/指纹/错误摘要
                    agent_logs.step(
                        node,
                        rounds[node],
                        str(result.get("status") or "ok"),
                        int(result.get("ms") or 0),
                        str(result.get("digest") or ""),
                        str(result.get("reason") or ""),
                        len(str(result.get("output") or "")),
                        len(calls),
                    )
                    # 节点自己跑过工具循环时，把每次调用的载荷补发成 tool.result：
                    # 工具跑在 LangGraph 的执行上下文里，自己发事件会丢，统一在这里发
                    for call in calls:
                        extra = {k: v for k, v in call.items() if k != "name"}
                        agent_logs.tool_call(node, str(call.get("name") or "tool"), extra)
                        if self.on_event:
                            self.on_event("tool.result", str(call.get("name") or "tool"), extra)
                    if self.on_event:
                        self.on_event("step.end", node)
                        # 轨迹表认的是 agent.result：它带 status/ms/digest/reason，
                        # step.end 只有节点名，落不了库
                        self.on_event("agent.result", node, result)
                last_arrived = arrived
        except Exception as exc:  # noqa: BLE001
            if self.echo:
                self.console.print(Text(f"[engine] 执行出错：{exc}", style="bold red"))
            # 图在这里中断，节点没产出 update：攒着的模型调用不能丢，标成"未归属"
            agent_logs.flush_llm("?")
            raise

        state = self.snapshot()
        if interrupted:
            # 挂起信息回给外壳：server 据此报 awaiting，前端弹追问卡；
            # 答案回来后走 resume()，图从 interrupt 那一行继续，不用重跑 intake 之前的东西
            pending = [
                getattr(item, "value", None) if not isinstance(item, dict) else item
                for item in (interrupted if isinstance(interrupted, (list, tuple)) else [interrupted])
            ]
            state = dict(state)
            state["interrupted"] = True
            state["pending"] = [p for p in pending if p]
        elif "finalize" in nodes:
            state = self._persist(state)
        query = payload.get("query") if isinstance(payload, dict) else ""
        intent = payload.get("intent") if isinstance(payload, dict) else "resume"
        try:
            db.log_inquiry(self.thread_id, str(intent or ""), str(query or ""))
        except Exception:
            pass
        return state

    def resume(self, answers: Any) -> dict[str, Any]:
        """从 interrupt 处继续：答案直接交回 clarify 节点，不重跑整条流水线。"""
        from langgraph.types import Command

        return self._run(Command(resume=answers))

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
            learned = memory.learn(
                self.user_id, self.thread_id, state.get("requirements") or {}
            )
        except Exception:  # noqa: BLE001 - 记忆学习失败不影响交付
            learned = []
        if learned and self.echo:
            self.console.print(Text(f"[memory] 记住：{'、'.join(learned)}", style="dim"))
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

        state = self.snapshot()

        # 范围守卫：先判"这句话跟旅行有没有关系""是不是换了话题"。
        # 放在闲聊判断之前——"去厕所"这种三字句会被 looks_like_smalltalk 的短句兜底
        # 当成闲聊交给模型，模型很容易顺着玩笑往下接；这里用固定话术把它挡回旅行范围。
        verdict = scope_guard.inspect(
            text,
            topic=self._current_topic(state),
            has_context=bool(state.get("draft") or state.get("requirements")),
            delegating=bool(_SMALLTALK_RE.search(text)),
        )
        if verdict["kind"] == "off_topic":
            # 显式 intent（前端写死 plan/adjust/ask）也照样拦：
            # 否则"去厕所"配上一个 intent=plan 就能一路排下去
            # "今天好累啊"这种：判出来确实没旅行信息，但它是情绪话，
            # 交给小风接一句比甩固定话术自然
            if intent == "auto" and scope_guard.emotional(text):
                return self._smalltalk(text)
            return self._guard_reply(text, verdict)

        # 话题切换：这一轮说的地方和上一轮完全不搭（前面聊台湾，这句问国外）。
        # 不能沿用上文，否则答案对象就错了；要排新行程也不能在旧底稿上改。
        topic_payload: dict[str, Any] = {}
        if intent == "auto" and verdict["kind"] == "shift":
            if (self._looks_like_adjust(text) or verdict.get("add_on")) and not verdict["answer_only"]:
                # "改成日本"是改这一版行程；"顺便去趟成都吧"是往现有行程里加一站。
                # 两种都交给 adjust，否则会走成"换话题重排"，把原行程整段丢掉
                intent = "adjust"
            else:
                intent = "plan" if self._wants_plan(text) and not verdict["answer_only"] else "ask"
                topic_payload = {
                    "topic_shift": True,
                    "topic_places": list(verdict["places"]),
                    "topic_from": list(verdict["topic"]),
                    "topic_note": (
                        f"用户把话题从「{'、'.join(verdict['topic'])}」转到了"
                        f"「{'、'.join(verdict['places'])}」，上一轮的地点与行程不再沿用。"
                    ),
                }
        elif intent == "auto" and verdict["scope_only"]:
            # "国外有什么好玩的"：只给了范围没给国家，按问答直接答，
            # 进规划只会被追问"去哪个国家/几天/几人"
            intent = "ask"
            if verdict["places"]:
                topic_payload = {"topic_places": list(verdict["places"])}
        elif (
            intent == "auto"
            and verdict["kind"] == "ok"
            # 守卫已经判出这是"问一句"（"有什么好玩的"），别被闲聊的短句兜底抢走：
            # 那句话交给小风只会换来一句"想去哪儿"，用户问的东西一个字都没答
            and not verdict["answer_only"]
            and looks_like_smalltalk(text)
            and not self._is_elliptical_followup(text)
        ):
            # 闲聊/身份提问：直接回复，不进图、不写状态，避免污染行程
            # 例外是"接话"（"12月去"这种）：闲聊分支看不到上文，会把刚聊过的目的地弄丢，
            # 这类要进问答，让它带着历史去答，而不是反问"想去哪儿"
            return self._smalltalk(text)

        if intent == "auto":
            if self._is_elliptical_followup(text):
                intent = "ask"
            elif looks_like_place_lookup(text):
                # "北京有什么景点"：查知识库直接答，进规划只会被追问天数/人数
                intent = "ask"
            elif not state.get("draft"):
                # 还没有底稿也不能一律当规划：一句"成都天气怎么样"会被逼着报天数人数，
                # 所以先看是不是一个"只要答案"的问题
                intent = "ask" if (looks_like_consult(text) or verdict["answer_only"]) else "plan"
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
            # 每轮开始清掉上一轮的失败标记：否则 supervisor 一进图就看到旧 error，
            # 会把用户这次的正常指令也当成"上次挂了"直接终止
            "error": "",
            "error_agent": "",
            # 话题标记只对当轮有效：不清掉的话，上一轮切过话题，这一轮的
            # 问答还会按"话题已切换"去屏蔽历史，答着答着就断了上文
            "topic_shift": False,
            "topic_places": [],
            "topic_from": [],
            "topic_note": "",
            # 上一轮的"与旅行无关"标记不能留到这一轮：否则 supervisor 一进图就收尾
            "off_topic": False,
            **topic_payload,
        }

        if intent == "plan":
            # 首轮规划才读长期记忆：调整类指令是在改底稿，套历史偏好会把用户的改动盖掉
            try:
                memories = memory.load(self.user_id) if self.user_id else []
            except Exception:  # noqa: BLE001 - 记忆读不到就当没有，不影响出稿
                memories = []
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
                    "memory_items": memories,
                }
            )
        elif intent == "ask":
            payload.update({"answer": "", "intent": "ask"})
        elif intent == "adjust":
            payload.update({"adjust_done": False, "review": None, "intent": "adjust"})

        return self._run_and_remember(payload, text)

    def plan(self, text: str) -> dict[str, Any]:
        return self.chat(text, intent="plan")

    def _run_and_remember(self, payload: dict[str, Any], text: str) -> dict[str, Any]:
        """跑一轮，并把"问答"的答案写回消息历史。

        以前只有闲聊会把 AI 回复存回去，问答答案一直是"说完就丢"。结果就是
        用户先问"济南有什么好玩的"，再说"根据这个帮我排行程"——第二句话本身零信息，
        而 intake 拿不到上一轮那份答案，只能从零问一遍天数人数，用户会觉得自己白说了。
        行程类结果不存：底稿已经在 draft 里，再往消息里塞一份长 Markdown 只会挤掉历史。
        """
        state = self._run(payload)
        if isinstance(state, dict) and str(state.get("intent") or payload.get("intent")) == "ask":
            answer = str(state.get("answer") or "").strip()
            if answer:
                try:
                    self.graph.update_state(
                        self._config(), {"messages": [AIMessage(content=answer[:2000])]}
                    )
                except Exception:  # noqa: BLE001 - 记不住不影响这次回答
                    pass
        return state

    def _recent_messages(self, limit: int = 6) -> list[Any]:
        """图状态里的最近几轮消息；闲聊分支不走图，靠它接上文。"""
        try:
            return list((self.snapshot().get("messages") or [])[-limit:])
        except Exception:  # noqa: BLE001 - 读不到存档就当没有历史
            return []

    def _brief_context(self) -> str:
        """给闲聊回复一点上下文，让"小风"知道现在排到哪一步了、刚在聊什么。"""
        state = self.snapshot()
        req = state.get("requirements") or {}
        draft = state.get("draft") or {}
        if draft:
            dests = "、".join(str(x) for x in (req.get("destinations") or [])) or "行程"
            brief = (
                f"已有一份 {dests} {req.get('days') or ''}天{req.get('nights') or ''}晚 的行程，"
                f"预计 ¥{float(draft.get('total_cost') or 0):.0f}，已经质检过，可以直接改。"
            )
        elif req:
            brief = (
                f"需求已解析到一半：{req.get('origin') or ''} → "
                f"{'、'.join(str(x) for x in (req.get('destinations') or []))}，但还没排出行程。"
            )
        else:
            brief = "还没有生成行程"
        history = history_text(state.get("messages") or [], limit=6)
        if history:
            brief += f"\n最近几轮对话：\n{history}"
        return brief

    def _remember_exchange(self, question: str, answer: str) -> None:
        """闲聊不进图，但这一问一答要写回图状态，否则下一轮完全看不到刚才聊过什么。"""
        try:
            self.graph.update_state(
                self._config(),
                {"messages": [HumanMessage(content=question), AIMessage(content=answer)]},
            )
        except Exception:  # noqa: BLE001 - 记不住不影响这次回复
            pass

    def _is_elliptical_followup(self, text: str) -> bool:
        """短句接话：没有地名，但明显在接着上一轮说（"12月去""两个人""那春天吧"）。

        这类句子本身信息不完整，绝不能当闲聊——闲聊分支没有上下文，
        只能反问"想去哪儿"，等于把用户刚说过的目的地丢了。
        """
        t = (text or "").strip()
        if not t or len(t) > 12:
            return False
        if any(name in t for name in _place_names()):
            return False
        if not _FOLLOWUP_TIME_RE.search(t):
            return False
        return bool(self._recent_messages(4))

    def _smalltalk(self, text: str) -> dict[str, Any]:
        # 感谢、告别这种一句话就能回的，用预置话术，省一次调用也不容易跑偏
        if _THANKS_RE.search(text) or _BYE_RE.search(text):
            reply = _static_reply(text)
            # 预置话术也要进状态：否则下一轮问"那你还记得我刚说去哪吗"就露馅了
            self._remember_exchange(text, reply)
            return {"intent": "smalltalk", "answer": reply, "trace": ["[小风] 闲聊（预置话术）"]}
        # 问候交给模型：固定成"报天数人数"的开场白太像表单说明
        try:
            reply = chat_text(
                SMALLTALK_SYSTEM,
                smalltalk_prompt(text, self._brief_context()),
                temperature=0.5,
                max_tokens=400,
            )
            self._remember_exchange(text, reply)
            return {"intent": "smalltalk", "answer": reply, "trace": ["[小风] 闲聊回复"]}
        except Exception as exc:  # noqa: BLE001
            static = _static_reply(text) or _FALLBACK_REPLY
            return {
                "intent": "smalltalk",
                "answer": static,
                "trace": [f"[小风] 大模型不可用，用预置话术：{exc}"],
            }

    def _current_topic(self, state: dict[str, Any]) -> list[str]:
        """这一轮之前，对话的落脚点在哪。

        有需求看目的地；只有问答记录时从最近几轮用户的话里捞地名——
        "前面说台湾，后面问国外"要能判出这是换了话题，光看 requirements 是空的。
        """
        req = state.get("requirements") or {}
        topic = [str(x) for x in (req.get("destinations") or []) if str(x).strip()]
        if topic:
            return topic
        return scope_guard.last_place(state.get("messages") or [])

    @staticmethod
    def _wants_plan(text: str) -> bool:
        """换了话题之后，这句是想"排一版"还是只想"问一句"。"""
        t = text or ""
        if re.search(r"[一二两三四五六七八九十\d]+\s*(?:个)?\s*(?:天|日|晚)", t):
            return True
        if re.search(r"\d+\s*个?\s*人|[一二两三四五六七八九十]\s*(?:个)?\s*人", t):
            return True
        if "预算" in t or "人均" in t:
            return True
        return bool(re.search(r"行程|攻略|规划|安排|帮我排|计划", t))

    def _guard_reply(self, text: str, verdict: dict[str, Any]) -> dict[str, Any]:
        """与旅行无关/读不出意图的输入：固定话术，不进图，也不动已有行程。"""
        reply = scope_guard.off_topic_reply(has_trip=bool(self.snapshot().get("draft")))
        self._remember_exchange(text, reply)
        return {
            # 外壳按 smalltalk 处理成 answered：这类回复同样是一句话答完、没有行程产出
            "intent": "smalltalk",
            "answer": reply,
            "trace": [f"[guard] 与旅行无关或无法识别，按话术引导（{verdict.get('reason') or '—'}）"],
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
