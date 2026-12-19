"""v2 agent 的 HTTP 外壳：对外暴露与旧服务完全一致的 /internal/* 契约。

为什么要有这一层：v2 原本是终端程序（同步 graph.stream + rich 打印），
而 Java 后端与前端要的是"异步起 run + 轮询 + SSE + 追问挂起"。
契约保持不变，替换只发生在服务内部，前端与 Java 一行都不用改。
"""

from __future__ import annotations

import asyncio
import hmac
import json
import logging
import re
import threading
import time
import uuid
from concurrent.futures import ThreadPoolExecutor
from typing import Any

from fastapi import Depends, FastAPI, Header, HTTPException, Query
from pydantic import BaseModel, Field
from sse_starlette.sse import EventSourceResponse

from adapter import to_itinerary
from app import agent_logs, java_callback, kg_report, memory, run_store, scope_guard
from app.agents import clarify_agent
from app.checkpoint import close_checkpointer, describe, get_checkpointer
from app.config import settings as core_settings
from app.engine import TripPlannerEngine
from app.render import render_markdown
from app.storage.db import db as trip_db
from app.tools import registry as tool_registry
from app.utils.location import current_city
from events import EventSink, drop_sink, get_sink, register_sink
from rework import apply_edit

INTERNAL_TOKEN = core_settings.agent_internal_token
DEFAULT_INTERNAL_TOKEN = "dev-internal-token"
if INTERNAL_TOKEN == DEFAULT_INTERNAL_TOKEN:
    # 只在缺省值时提醒一次：生产部署必须用 APP_AGENT_INTERNAL_TOKEN 覆盖，
    # 否则任何拿到代码的人都能直接调内部接口。
    logging.getLogger("agent_core").warning(
        "内部令牌仍是默认值 dev-internal-token，仅限本地开发使用；"
        "部署时请设置 APP_AGENT_INTERNAL_TOKEN（与后端同名配置保持一致）"
    )
# awaiting 也算终态：图停了在等用户补参，SSE 回放完就该收流，不能挂着等
TERMINAL = {"completed", "failed", "cancelled", "answered", "awaiting"}

# 同一个 thread 复用一个 engine：LangGraph 的 checkpointer 挂在 engine 上，
# 换实例就等于丢掉"上一版行程"，多轮调整会从零开始。
_ENGINES: dict[str, TripPlannerEngine] = {}
_LOCKS: dict[str, threading.Lock] = {}
_REGISTRY_LOCK = threading.Lock()

_POOL = ThreadPoolExecutor(max_workers=4, thread_name_prefix="agent")


class StartRunBody(BaseModel):
    trip_id: str = ""
    thread_id: str = ""
    query: str = ""
    user_id: str = ""
    client_ip: str = ""
    intent: str = "auto"
    history: list[dict] = Field(default_factory=list)
    base_itinerary: dict = Field(default_factory=dict)


class ResumeBody(BaseModel):
    answers: list[str | dict] = Field(default_factory=list)


class ReworkBody(BaseModel):
    days: list[dict] = Field(default_factory=list)
    # 前端没换酒店时传 null，不能当成必填 dict
    hotel: dict | None = None


class Run:
    """一次运行的全部可观测状态。"""

    def __init__(
        self, run_id: str, thread_id: str, intent: str, query: str, with_sink: bool = True
    ) -> None:
        self.run_id = run_id
        self.thread_id = thread_id
        self.intent = intent
        self.query = query
        # trip_id / user_id 都来自 Java 侧：前者让状态接口能原样回给前端，
        # 后者决定"续跑时要不要带上这个人的长期记忆"
        self.trip_id = ""
        self.user_id = ""
        self.status = "running"
        self.answer = ""
        self.error = ""
        self.error_code = ""
        self.itinerary: dict[str, Any] = {}
        self.questions: list[dict[str, str]] = []
        self.state: dict[str, Any] = {}
        self.cancelled = False
        # 执行轨迹日志用：run.end 里的 durationMs 从这里算；从台账重建的旧 run 拿到的是近似值
        self.started_at = time.perf_counter()
        # 本次运行的度量：几步、几降级、几失败、工具调了几次、修订了几轮。
        # 只放在内存与 run.end 里，不进台账——它是观测数据，重登后拿不到也不影响业务。
        self.metrics: dict[str, Any] = {
            "steps": 0,
            "ok": 0,
            "degraded": 0,
            "error": 0,
            "agent_ms": 0,
            "tool_calls": 0,
            "tool_errors": 0,
            "revisions": 0,
            "stages": [],
        }
        # 事件缓冲只在"本次进程还持有这条 run"时有意义；从库里重建的旧 run 不占缓冲
        self.sink = register_sink(EventSink(run_id, 400)) if with_sink else None

    def observe(self, kind: str, agent: str, extra: dict[str, Any]) -> None:
        """按事件累计度量。口径只认事件本身，不去猜节点内部发生了什么。"""
        m = self.metrics
        if kind == "agent.result":
            m["steps"] += 1
            status = str(extra.get("status") or "ok")
            if status in ("ok", "degraded", "error"):
                m[status] += 1
            try:
                m["agent_ms"] += int(extra.get("ms") or 0)
            except (TypeError, ValueError):
                pass
            if agent and agent not in m["stages"]:
                m["stages"].append(agent)
        elif kind == "tool.result":
            m["tool_calls"] += 1
            if str(extra.get("status") or "") == "error":
                m["tool_errors"] += 1

    def patch(self, **fields: Any) -> None:
        for key, value in fields.items():
            setattr(self, key, value)
        self.save()

    def save(self) -> None:
        """把当前状态写进台账。落库失败不抛，写库模块自己计数。"""
        run_store.upsert(
            {
                "run_id": self.run_id,
                "thread_id": self.thread_id,
                "trip_id": self.trip_id,
                "user_id": self.user_id,
                "intent": self.intent,
                "query": self.query,
                "status": self.status,
                "answer": self.answer,
                "error": self.error,
                "error_code": self.error_code,
                "questions": self.questions,
                "itinerary": self.itinerary,
                "state": self.state,
            }
        )

    def emit(self, kind: str, payload: dict[str, Any]) -> None:
        if self.sink is not None:
            self.sink.emit(kind, payload)


_RUNS: dict[str, Run] = {}


def _end(run: Run, status: str, **extra: Any) -> None:
    """所有 run.end 统一从这里发。

    以前只有 status，前端和 Java 都只能看到"成没成"，看不到"几降级、几失败、
    调了几次工具、修订几轮"。这些数就在事件流里，顺手带出去，不额外打点。
    """
    run.metrics["revisions"] = int((run.state or {}).get("revisions") or 0)
    run.emit("run.end", {"status": status, "metrics": dict(run.metrics), **extra})
    # 执行轨迹：run 维度的收口行，和上面的 SSE 事件同一个来源，不额外埋点
    # 闲聊这类不进图的路径没有节点 update 来冲缓冲，收口时把残留的模型调用归到 chat
    agent_logs.flush_llm("chat")
    agent_logs.run_end(
        run.run_id,
        status,
        run.metrics,
        agent_logs.now_ms(getattr(run, "started_at", time.perf_counter())),
        error=run.error or str(extra.get("reason") or ""),
    )


def _get_run(run_id: str) -> Run | None:
    """先查内存，再查台账；重启后重建出来的 run 仍可查行程、可续跑。

    重建时 thread_id 一并带回：图状态在 checkpointer 里（配了 PG 的话），
    `_engine_for(thread_id)` 就能接着上次的存档继续，不用从零开始。
    """
    run = _RUNS.get(run_id)
    if run is not None:
        return run
    record = run_store.load(run_id)
    if not record:
        return None
    run = Run(
        run_id,
        str(record.get("thread_id") or ""),
        str(record.get("intent") or "auto"),
        str(record.get("query") or ""),
        with_sink=False,
    )
    for field in ("status", "answer", "error", "error_code", "questions", "itinerary", "state",
                  "trip_id", "user_id"):
        value = record.get(field)
        if value is not None:
            setattr(run, field, value)
    _RUNS[run_id] = run
    return run


def _token_ok(given: str | None) -> bool:
    """恒定时间比较，避免按字符逐位试探令牌。"""
    return hmac.compare_digest(given or "", INTERNAL_TOKEN)


def _auth(x_internal_token: str | None = Header(default=None)) -> None:
    if not _token_ok(x_internal_token):
        raise HTTPException(status_code=401, detail={"code": "unauthorized", "message": "内部令牌无效"})


def _engine_for(thread_id: str) -> tuple[TripPlannerEngine, threading.Lock]:
    with _REGISTRY_LOCK:
        engine = _ENGINES.get(thread_id)
        if engine is None:
            engine = TripPlannerEngine(thread_id=thread_id, echo=False)
            _ENGINES[thread_id] = engine
            _LOCKS[thread_id] = threading.Lock()
        return engine, _LOCKS[thread_id]


def _questions(missing: list[str]) -> list[dict[str, Any]]:
    """v2 只给字段名，这里补成人话问句 + 输入示例；带默认值的字段标 optional。"""
    # 出发地的默认值按出口 IP 定位的当前城市，问句里直接写出来，用户才知道留空会发生什么
    origin_hint = f"留空按当前位置（{current_city()}）"
    asked = {
        "destinations": ("destination", "想去哪儿？", "城市或省份，例如 重庆、西安", False),
        "days": ("days", "玩几天？", "例如 3", False),
        "people": ("people", "几个人一起去？", "例如 2", False),
        "origin": ("origin", "从哪儿出发？", origin_hint, True),
        "budget": ("budget", "大概多少预算？", "总数或人均，留空按不限", True),
        # v2 的 intake 直接给中文字段名，两套都要认
        "目的地": ("destination", "想去哪儿？", "城市或省份，例如 重庆、西安", False),
        "天数": ("days", "玩几天？", "例如 3", False),
        "人数": ("people", "几个人一起去？", "例如 2", False),
        "出发地": ("origin", "从哪儿出发？", origin_hint, True),
        "预算": ("budget", "大概多少预算？", "总数或人均，留空按不限", True),
    }
    out: list[dict[str, Any]] = []
    for field in missing:
        key, question, hint, optional = asked.get(
            field, (field, f"还差一个信息：{field}", "", False)
        )
        if any(q["field"] == key for q in out):
            continue
        out.append({"field": key, "question": question, "hint": hint, "optional": optional})
    return out


def _plain(markdown: str) -> str:
    text = re.sub(r"^#{1,6}\s*", "", markdown, flags=re.M)
    text = re.sub(r"\*\*(.+?)\*\*", r"\1", text)
    text = re.sub(r"^\s*[-*•]\s*", "· ", text, flags=re.M)
    text = re.sub(r"\n{3,}", "\n\n", text)
    return text.strip()


def _finish(run: Run, state: dict[str, Any]) -> None:
    """把 engine 的终态翻译成契约里的状态与事件。"""
    if run.cancelled:
        run.patch(status="cancelled")
        _end(run, "cancelled")
        return

    intent = str(state.get("intent") or "")
    # 问答/闲聊的回答优先于底稿：上一轮排完行程，state 里的 draft 一直留着，
    # 先判 draft 会把这一轮"成都有什么好玩的"的答案整段丢掉，转而把上一版的
    # 厦门行程再发一遍——用户看到的就是"问了成都，回来一份厦门"
    if intent in ("ask", "smalltalk") and state.get("answer"):
        reply = str(state["answer"])
        run.patch(status="answered", answer=reply)
        run.emit("answer", {"text": reply, "source": "llm"})
        _end(run, "answered")
        return

    # interrupt 挂起：图停在 clarify 节点等答案。对外仍是 clarify + awaiting，
    # 但这次 resume 走的是"从原地继续"，不用把整条流水线重跑一遍。
    if state.get("interrupted"):
        missing: list[str] = []
        for item in state.get("pending") or []:
            if isinstance(item, dict):
                missing.extend(str(x) for x in (item.get("missing") or []))
        if not missing:
            missing = [str(x) for x in (state.get("missing_info") or [])]
        run.patch(status="awaiting", questions=_questions(missing))
        run.emit("clarify", {"questions": run.questions})
        _end(run, "clarify")
        return

    missing = [str(x) for x in (state.get("missing_info") or [])]
    if missing:
        run.patch(status="awaiting", questions=_questions(missing))
        run.emit("clarify", {"questions": run.questions})
        # 对外沿用旧服务的状态词：前端只认 clarify 是"暂停等补充"，
        # 发 awaiting 会被当成终态，直接关掉事件流，续跑的事件就全丢了
        _end(run, "clarify")
        return

    draft = state.get("draft") or {}

    # 节点抛异常：本轮没有可交付的稿子，就如实报 failed 并带上是哪个节点挂的。
    # 之前这种情况会落到"未能产出行程 / empty_result"，看起来像模型没排好，
    # 实际上是 planner 或 intake 根本没跑完。有 drafts 的（如 finalize 失败）仍按成稿走。
    node_error = str(state.get("error") or "")
    if node_error and not draft and not state.get("answer"):
        agent = str(state.get("error_agent") or "")
        run.patch(status="failed", error=node_error, error_code="node_error")
        run.emit("error", {"message": node_error, "code": "node_error", "agent": agent})
        _end(run, "failed")
        return

    if draft:
        itinerary = to_itinerary(draft, state.get("review"), state.get("requirements"))
        run.patch(status="completed", itinerary=itinerary)
        total = itinerary.get("estimated_total") or itinerary.get("total_cost") or 0
        run.emit("itinerary", {"title": itinerary.get("title", ""),
                                    "days": len(itinerary.get("days") or []),
                                    "estimated_total": total,
                                    "total": total})
        # 成稿即"这次用到了哪些 POI"，回传给知识图谱做节点发光；异步，失败不影响出稿
        kg_report.report_hits(run.run_id, itinerary)
        # 成稿同时推给 Java 落库：事件流断了、Java 重启了，这条通道照样存得下来
        java_callback.notify_completion(run.run_id, run.trip_id, run.status, itinerary, run.error)
        _end(run, "completed")
        return

    if state.get("answer"):
        run.patch(status="answered", answer=str(state["answer"]))
        run.emit("answer", {"text": run.answer, "source": "llm"})
        _end(run, "answered")
        return

    run.patch(status="failed", error="未能产出行程", error_code="empty_result")
    run.emit("error", {"message": run.error, "code": run.error_code})
    _end(run, "failed")


def _work(run: Run, text: str, intent: str) -> None:
    engine, lock = _engine_for(run.thread_id)
    # 用户身份跟着 run 走：长期记忆按 user_id 归档，同一 thread 复用引擎时也要更新
    if run.user_id:
        engine.user_id = run.user_id
    run.emit("run.start", {"thread_id": run.thread_id, "intent": intent, "query": text})
    # 执行轨迹日志的上下文挂在线程上：LangGraph 同步执行不换线程，节点里的模型调用能接上
    agent_logs.bind(run.run_id, run.thread_id, intent)
    agent_logs.run_start(run.run_id, run.thread_id, run.user_id, intent, text)
    try:
        with lock:
            def on_step(kind: str, agent: str, extra: dict[str, Any] | None = None) -> None:
                # agent.result 会带 status/ms/digest/reason/output，前端与 Java 轨迹表都按顶层取
                run.observe(kind, agent, extra or {})
                run.emit(kind, {"agent": agent, **(extra or {}), "user_id": run.user_id})

            engine.on_event = on_step
            state = engine.chat(text, intent=intent)
    except Exception as exc:  # noqa: BLE001
        run.patch(status="failed", error=str(exc), error_code="engine_error")
        run.emit("error", {"message": str(exc), "code": "engine_error"})
        try:
            _end(run, "failed")
        finally:
            agent_logs.unbind()
        return
    run.state = state or {}
    try:
        _finish(run, run.state)
    except Exception as exc:  # noqa: BLE001
        run.patch(status="failed", error=f"成稿映射失败：{exc}", error_code="adapter_error")
        run.emit("error", {"message": run.error, "code": "adapter_error"})
        try:
            _end(run, "failed")
        finally:
            agent_logs.unbind()
        return
    agent_logs.unbind()


def _resume_work(run: Run, answers: dict[str, Any]) -> None:
    """从 interrupt 处继续跑：只补字段，不重排已完成的 intake/research。"""
    engine, lock = _engine_for(run.thread_id)
    if run.user_id:
        engine.user_id = run.user_id
    run.emit("run.start", {"thread_id": run.thread_id, "intent": "resume", "query": str(answers.get("text") or "")})

    # 追问卡里回一句"不知道"就把答案拼进需求再解析，等于白问一遍。
    # 这里直接给一句"该填什么"，而且不消耗 interrupt——图还停在原地，
    # 用户下一句填正经了照样能续上
    text = str(answers.get("text") or "")
    if scope_guard.useless_answer(text):
        reply = scope_guard.clarify_reply()
        run.patch(status="answered", answer=reply)
        run.emit("answer", {"text": reply, "source": "guard"})
        _end(run, "answered")
        return

    agent_logs.bind(run.run_id, run.thread_id, "resume")
    agent_logs.run_start(run.run_id, run.thread_id, run.user_id, "resume", str(answers.get("text") or ""))
    try:
        with lock:
            def on_step(kind: str, agent: str, extra: dict[str, Any] | None = None) -> None:
                run.observe(kind, agent, extra or {})
                run.emit(kind, {"agent": agent, **(extra or {}), "user_id": run.user_id})

            engine.on_event = on_step
            state = engine.resume(answers)
    except Exception as exc:  # noqa: BLE001
        run.patch(status="failed", error=str(exc), error_code="engine_error")
        run.emit("error", {"message": str(exc), "code": "engine_error"})
        try:
            _end(run, "failed")
        finally:
            agent_logs.unbind()
        return
    run.state = state or {}
    try:
        _finish(run, run.state)
    except Exception as exc:  # noqa: BLE001
        run.patch(status="failed", error=f"成稿映射失败：{exc}", error_code="adapter_error")
        run.emit("error", {"message": run.error, "code": "adapter_error"})
        try:
            _end(run, "failed")
        finally:
            agent_logs.unbind()
        return
    agent_logs.unbind()


def create_app() -> FastAPI:
    app = FastAPI(title="agent-service (v2 core)", version="2.0.0")

    @app.get("/healthz")
    def healthz() -> dict[str, Any]:
        return {
            "status": "ok",
            "engine": "agent_core/v2",
            "llm_enabled": bool(core_settings.has_llm),
            "amap_enabled": bool(core_settings.has_amap),
            "train_enabled": bool(core_settings.has_train_api),
            "threads": len(_ENGINES),
            # 多轮会话状态固定进程内；行程/咨询/线路及 run 台账持久化到 MySQL。
            "checkpointer": describe(),
            "database": "mysql",
            "runs": run_store.health(),
            "memory": memory.health(),
        }

    @app.on_event("startup")
    def _startup() -> None:
        # 启动时就把 saver 建好：池子、建表都在这时完成，不在请求路径里做
        get_checkpointer()
        run_store.init()
        memory.init()
        trip_db.init()
        log = logging.getLogger("agent_core")
        log.info("checkpointer=%s runs=%s", describe(), run_store.backend())

    @app.post("/internal/runs", dependencies=[Depends(_auth)])
    def create_run(body: StartRunBody) -> dict[str, Any]:
        if body.intent not in ("plan", "adjust", "ask", "auto"):
            raise HTTPException(status_code=422, detail={"code": "invalid_intent",
                                                        "message": "intent 只能是 plan/adjust/ask/auto"})
        if not body.query.strip():
            raise HTTPException(status_code=422, detail={"code": "empty_query", "message": "query 不能为空"})
        run_id = uuid.uuid4().hex[:12]
        thread_id = body.thread_id or run_id
        run = Run(run_id, thread_id, body.intent, body.query)
        run.trip_id = body.trip_id
        run.user_id = body.user_id
        run.save()
        _RUNS[run_id] = run
        _POOL.submit(_work, run, body.query.strip(), body.intent)
        return {"run_id": run_id, "status": "running", "thread_id": thread_id, "intent": body.intent}

    @app.get("/internal/runs/{run_id}", dependencies=[Depends(_auth)])
    def get_run(run_id: str) -> dict[str, Any]:
        run = _get_run(run_id)
        if run is None:
            raise HTTPException(status_code=404, detail={"code": "run_not_found", "message": "运行不存在"})
        return {
            # 两种命名都给：Java 侧的 DTO 读 snake_case（run_id/trip_id），
            # 早先的前端联调读的是 camelCase，任何一边都不该因为改名而崩
            "run_id": run_id,
            "runId": run_id,
            "trip_id": run.trip_id,
            "status": run.status,
            "intent": run.intent,
            "answer": run.answer,
            "error": run.error,
            "error_code": run.error_code,
            "errorCode": run.error_code,
            "hasItinerary": bool(run.itinerary),
            "questions": run.questions,
            # 度量：几步、几降级、几失败、工具调用与修订轮次。排障先看这里再翻轨迹。
            "metrics": dict(run.metrics),
        }

    @app.post("/internal/runs/{run_id}/resume", dependencies=[Depends(_auth)])
    def resume(run_id: str, body: ResumeBody) -> dict[str, Any]:
        run = _get_run(run_id)
        if run is None:
            raise HTTPException(status_code=404, detail={"code": "run_not_found", "message": "运行不存在"})
        fields, supplement = clarify_agent.normalize_answers(body.answers, run.questions)
        if not supplement:
            raise HTTPException(status_code=422, detail={"code": "empty_answers", "message": "回答不能为空"})

        # 图是 interrupt 挂起的：把答案交回 clarify 节点，从原地继续，
        # intake 之后已取到的数据不再重跑一遍
        if (run.state or {}).get("interrupted"):
            run.state = {**(run.state or {}), "interrupted": False, "pending": []}
            run.patch(status="running", questions=[], error="", error_code="")
            _POOL.submit(_resume_work, run, {"fields": fields, "text": supplement})
            return {"run_id": run_id, "status": "running", "mode": "resume", "trip_id": run.trip_id}

        # 老数据（挂起时还没上 interrupt）：仍然按"原需求 + 补充"重新解析，
        # 这样历史 run 也能被正确续上，不至于升级后全成死路
        merged = f"{run.query}；{supplement}" if run.query else supplement
        run.patch(status="running", questions=[], error="", error_code="")
        run.query = merged
        _POOL.submit(_work, run, merged, "plan")
        return {"run_id": run_id, "status": "running", "mode": "replan", "trip_id": run.trip_id}

    @app.post("/internal/runs/{run_id}/cancel", dependencies=[Depends(_auth)])
    def cancel(run_id: str) -> dict[str, Any]:
        run = _get_run(run_id)
        if run is None:
            raise HTTPException(status_code=404, detail={"code": "run_not_found", "message": "运行不存在"})
        # graph.stream 是同步的，杀不掉当前节点的执行；这里只标记，
        # 等它自然结束时把结果丢弃并报 cancelled，避免"假装已停"
        run.cancelled = True
        if run.status in TERMINAL:
            run.patch(status="cancelled")
        return {"run_id": run_id, "status": "cancelling", "trip_id": run.trip_id}

    @app.get("/internal/runs/{run_id}/itinerary", dependencies=[Depends(_auth)])
    def get_itinerary(run_id: str) -> dict[str, Any]:
        run = _get_run(run_id)
        if run is None:
            raise HTTPException(status_code=404, detail={"code": "run_not_found", "message": "运行不存在"})
        if not run.itinerary:
            raise HTTPException(status_code=404, detail={"code": "no_itinerary", "message": "尚未生成行程"})
        return {
            "run_id": run_id,
            "runId": run_id,
            # status 必须带上：Java 侧拿不到时会填 unknown，前端据此判断"成稿是否可用"
            "status": run.status,
            "itinerary": run.itinerary,
        }

    @app.get("/internal/runs/{run_id}/knowledge", dependencies=[Depends(_auth)])
    def get_knowledge(run_id: str) -> dict[str, Any]:
        """这次 run 用到的知识库节点，供前端右栏回放。

        命中本来就是事件流里的 tool.result 载荷，但事件流只在进程还持有这条 run 时
        有效，重开历史会话就没了。state.tool_calls 是跟着 run 落库的，从这里聚合
        就能原样回放"当时查到了什么"，不用另建一张表。
        """
        run = _get_run(run_id)
        if run is None:
            raise HTTPException(status_code=404, detail={"code": "run_not_found", "message": "运行不存在"})
        hits: list[dict[str, Any]] = []
        seen: set[str] = set()
        calls = 0
        available: bool | None = None
        for call in (run.state or {}).get("tool_calls") or []:
            knowledge = call.get("knowledge") if isinstance(call, dict) else None
            if not isinstance(knowledge, dict):
                continue
            calls += 1
            if knowledge.get("available") is False:
                available = False
                continue
            via = "邻居展开" if call.get("name") == "explore_knowledge" else "节点检索"
            for hit in knowledge.get("hits") or []:
                if not isinstance(hit, dict):
                    continue
                dedupe = f"{hit.get('key') or ''}|{hit.get('name') or ''}"
                if not dedupe.strip("|") or dedupe in seen:
                    continue
                seen.add(dedupe)
                hits.append({**hit, "via": via})
        return {
            "runId": run_id,
            # 前端面板的"调了 N 次"直接用它，别让前端自己数
            "calls": calls,
            "available": available,
            "hits": hits,
        }

    @app.get("/internal/runs/{run_id}/markdown", dependencies=[Depends(_auth)])
    def get_markdown(run_id: str, fmt: str = Query(default="md")) -> dict[str, Any]:
        run = _get_run(run_id)
        if run is None:
            raise HTTPException(status_code=404, detail={"code": "run_not_found", "message": "运行不存在"})
        markdown = str((run.state or {}).get("final_markdown") or "")
        if not markdown and not run.itinerary:
            raise HTTPException(status_code=404, detail={"code": "no_itinerary", "message": "尚未生成行程"})
        content = _plain(markdown) if fmt == "txt" else markdown
        return {"runId": run_id, "format": fmt, "content": content}

    @app.put("/internal/runs/{run_id}/itinerary", dependencies=[Depends(_auth)])
    def rework(run_id: str, body: ReworkBody) -> dict[str, Any]:
        run = _get_run(run_id)
        if run is None:
            raise HTTPException(status_code=404, detail={"code": "run_not_found", "message": "运行不存在"})
        if not run.itinerary:
            raise HTTPException(status_code=404, detail={"code": "no_itinerary", "message": "尚未生成行程"})
        if not body.days:
            raise HTTPException(status_code=422, detail={"code": "empty_days", "message": "改稿至少要留一天安排"})
        # 编辑面板提交的是"改完之后的完整列表"。不交给模型重生成——adjust 会把它当参考
        # 另排一版，顺序和取舍不保证遵守；这里按清单确定性重建，再重算时间/通行/费用。
        draft = (run.state or {}).get("draft") or {}
        if not draft:
            raise HTTPException(status_code=409, detail={"code": "no_draft", "message": "这版没有可编辑的底稿，重新生成一次"})
        run.emit("run.start", {"thread_id": run.thread_id, "intent": "adjust", "query": "手动改稿重排"})
        run.emit("step.start", {"agent": "adjust"})
        try:
            new_draft = apply_edit(draft, body.days, body.hotel)
            itinerary = to_itinerary(new_draft, (run.state or {}).get("review"),
                                     (run.state or {}).get("requirements"))
        except Exception as exc:  # noqa: BLE001
            run.emit("error", {"message": str(exc), "code": "rework_error"})
            _end(run, "failed")
            raise HTTPException(status_code=422, detail={"code": "rework_error",
                                                        "message": f"改稿没排成：{exc}"}) from exc
        run.emit("step.end", {"agent": "adjust"})
        run.state["draft"] = new_draft
        try:
            run.state["final_markdown"] = render_markdown(new_draft, (run.state or {}).get("review"))
        except Exception:  # noqa: BLE001
            pass
        run.patch(status="completed", itinerary=itinerary)
        total = itinerary.get("estimated_total") or itinerary.get("total_cost") or 0
        run.emit("itinerary", {"title": itinerary.get("title", ""),
                                    "days": len(itinerary.get("days") or []),
                                    "estimated_total": total,
                                    "total": total})
        # 成稿即"这次用到了哪些 POI"，回传给知识图谱做节点发光；异步，失败不影响出稿
        kg_report.report_hits(run.run_id, itinerary)
        _end(run, "completed")
        return {
            "run_id": run_id,
            "runId": run_id,
            "status": run.status,
            "itinerary": run.itinerary,
        }

    @app.get("/internal/stats", dependencies=[Depends(_auth)])
    def stats() -> dict[str, Any]:
        by_status: dict[str, int] = {}
        for run in _RUNS.values():
            by_status[run.status] = by_status.get(run.status, 0) + 1
        # 内存里只有本进程接过的 run；台账才是全量口径
        recent = run_store.list_recent(limit=200)
        persisted: dict[str, int] = {}
        for row in recent:
            status = str(row.get("status") or "")
            persisted[status] = persisted.get(status, 0) + 1
        # 进程内度量汇总：降级率 = 降级节点数 / 总节点执行数，比"成功率"更能反映真实质量
        steps = sum(r.metrics.get("steps", 0) for r in _RUNS.values())
        degraded = sum(r.metrics.get("degraded", 0) for r in _RUNS.values())
        errors = sum(r.metrics.get("error", 0) for r in _RUNS.values())
        return {
            "total": len(_RUNS),
            "by_status": by_status,
            "threads": len(_ENGINES),
            "persisted_recent": len(recent),
            "persisted_by_status": persisted,
            "run_metrics": {
                "steps": steps,
                "degraded": degraded,
                "errors": errors,
                "degraded_rate": round(degraded / steps * 100, 1) if steps else 0.0,
                "agent_ms": sum(r.metrics.get("agent_ms", 0) for r in _RUNS.values()),
                "tool_calls": sum(r.metrics.get("tool_calls", 0) for r in _RUNS.values()),
                "tool_errors": sum(r.metrics.get("tool_errors", 0) for r in _RUNS.values()),
            },
            # 工具侧审计：按工具名看调用量、失败数与耗时，定位"慢在哪家外部服务"
            "tools": tool_registry.stats(),
        }

    @app.get("/internal/memory/{user_id}", dependencies=[Depends(_auth)])
    def get_memory(user_id: str) -> dict[str, Any]:
        items = memory.load(user_id)
        return {"userId": user_id, "items": items, "summary": memory.render(items)}

    @app.delete("/internal/memory/{user_id}", dependencies=[Depends(_auth)])
    def delete_memory(user_id: str, kind: str = Query(default=""),
                      value: str = Query(default="")) -> dict[str, Any]:
        removed = memory.forget(user_id, kind or None, value or None)
        return {"userId": user_id, "removed": removed, "items": memory.load(user_id)}

    @app.get("/internal/runs/{run_id}/events")
    async def events(run_id: str, last_seq: int = Query(default=0),
                     token: str | None = Query(default=None),
                     x_internal_token: str | None = Header(default=None)) -> EventSourceResponse:
        given = token or x_internal_token or ""
        if not _token_ok(given):
            raise HTTPException(status_code=401, detail={"code": "unauthorized", "message": "内部令牌无效"})
        run = _get_run(run_id)
        sink: EventSink | None = get_sink(run_id)
        if run is None or sink is None:
            raise HTTPException(
                status_code=404,
                detail={"code": "run_not_found",
                        "message": "运行不存在，或事件流已随服务重启而失效（可用 GET /internal/runs/{run_id} 取结果）"},
            )

        async def stream():
            cursor: int = max(0, last_seq)
            queue: asyncio.Queue = asyncio.Queue()
            loop = asyncio.get_running_loop()
            idle = 0
            # 最近一帧 run.end 的状态：终态判断必须以"终态帧真的发出去了"为准。
            # 只看 run.status 会撞上竞态——工作线程先 patch(completed) 再 emit(run.end)，
            # 中间这个空档里收流，run.end 会永久丢掉，Java 侧就永远等不到落库信号。
            end_status = ""

            def listener(event: dict) -> None:
                loop.call_soon_threadsafe(queue.put_nowait, event)

            # 先订阅、再回放，且每轮都以缓冲为准：原来"回放完 → 注册监听"中间有空档，
            # 那半秒里 emit 的 run.end 会永久丢掉，重连后的前端就一直停在"生成中"。
            sink.subscribe(listener)
            try:
                while True:
                    drained = False
                    for event in sink.since(cursor):
                        cursor = event["seq"]
                        drained = True
                        idle = 0
                        if event["type"] == "run.end":
                            end_status = str(event.get("status") or "")
                        yield {"event": event["type"], "id": str(event["seq"]),
                               "data": json.dumps(event, ensure_ascii=False)}
                    # 收流看 run 的状态，不看缓冲里有没有 run.end：重连是从 0 回放的，
                    # 历史里带着上一轮"等你补充"的 run.end，照着它收流会把续跑的事件全丢掉
                    if run.status in TERMINAL and run.status != "awaiting":
                        # 终态帧已经发出去（状态对得上）才收流；对不上再多等几轮，
                        # 等不到（异常路径帧确实丢了）最多再挂 45 秒，不把连接挂死
                        if end_status == run.status or idle >= 3:
                            return
                    if run.status == "awaiting" and idle >= 40:
                        # 追问挂着没人答，最多撑 10 分钟，避免连接和缓冲无限堆积
                        return
                    try:
                        # 只当唤醒信号用，真正的数据从缓冲里取，避免漏帧和重复帧
                        await asyncio.wait_for(queue.get(), timeout=15)
                    except asyncio.TimeoutError:
                        if not drained:
                            idle += 1
                        yield {"event": "heartbeat", "data": "{}"}
            finally:
                sink.unsubscribe(listener)

        return EventSourceResponse(stream())

    @app.on_event("shutdown")
    def _shutdown() -> None:
        for run_id in list(_RUNS):
            drop_sink(run_id)
        _POOL.shutdown(wait=False)
        close_checkpointer()

    return app


app = create_app()
