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
import uuid
from concurrent.futures import ThreadPoolExecutor
from typing import Any

from fastapi import Depends, FastAPI, Header, HTTPException, Query
from pydantic import BaseModel, Field
from sse_starlette.sse import EventSourceResponse

from adapter import to_itinerary
from app.config import settings as core_settings
from app.engine import TripPlannerEngine
from app.render import render_markdown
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

    def __init__(self, run_id: str, thread_id: str, intent: str, query: str) -> None:
        self.run_id = run_id
        self.thread_id = thread_id
        self.intent = intent
        self.query = query
        self.status = "running"
        self.answer = ""
        self.error = ""
        self.error_code = ""
        self.itinerary: dict[str, Any] = {}
        self.questions: list[dict[str, str]] = []
        self.state: dict[str, Any] = {}
        self.cancelled = False
        self.sink = register_sink(EventSink(run_id, 400))

    def patch(self, **fields: Any) -> None:
        for key, value in fields.items():
            setattr(self, key, value)


_RUNS: dict[str, Run] = {}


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
        run.sink.emit("run.end", {"status": "cancelled"})
        return

    intent = str(state.get("intent") or "")
    if intent == "smalltalk" and state.get("answer"):
        run.patch(status="answered", answer=str(state["answer"]))
        run.sink.emit("answer", {"text": run.answer, "source": "llm"})
        run.sink.emit("run.end", {"status": "answered"})
        return

    missing = [str(x) for x in (state.get("missing_info") or [])]
    if missing:
        run.patch(status="awaiting", questions=_questions(missing))
        run.sink.emit("clarify", {"questions": run.questions})
        # 对外沿用旧服务的状态词：前端只认 clarify 是"暂停等补充"，
        # 发 awaiting 会被当成终态，直接关掉事件流，续跑的事件就全丢了
        run.sink.emit("run.end", {"status": "clarify"})
        return

    draft = state.get("draft") or {}
    if draft:
        itinerary = to_itinerary(draft, state.get("review"), state.get("requirements"))
        run.patch(status="completed", itinerary=itinerary)
        total = itinerary.get("estimated_total") or itinerary.get("total_cost") or 0
        destinations = itinerary.get("destination_names") or (
            itinerary.get("requirements") or {}
        ).get("destinations") or []
        destination = str(destinations[0]) if destinations else ""
        run.sink.emit("itinerary", {"title": itinerary.get("title", ""),
                                    "days": len(itinerary.get("days") or []),
                                    "estimated_total": total,
                                    "total": total,
                                    "destination": destination})
        run.sink.emit("run.end", {"status": "completed"})
        return

    if state.get("answer"):
        run.patch(status="answered", answer=str(state["answer"]))
        run.sink.emit("answer", {"text": run.answer, "source": "llm"})
        run.sink.emit("run.end", {"status": "answered"})
        return

    run.patch(status="failed", error="未能产出行程", error_code="empty_result")
    run.sink.emit("error", {"message": run.error, "code": run.error_code})
    run.sink.emit("run.end", {"status": "failed"})


def _work(run: Run, text: str, intent: str) -> None:
    engine, lock = _engine_for(run.thread_id)
    run.sink.emit("run.start", {"thread_id": run.thread_id, "intent": intent, "query": text})
    try:
        with lock:
            def on_step(kind: str, agent: str, extra: dict[str, Any] | None = None) -> None:
                # agent.result 会带 status/ms/digest/reason/output，前端与 Java 轨迹表都按顶层取
                run.sink.emit(kind, {"agent": agent, **(extra or {})})

            engine.on_event = on_step
            state = engine.chat(text, intent=intent)
    except Exception as exc:  # noqa: BLE001
        run.patch(status="failed", error=str(exc), error_code="engine_error")
        run.sink.emit("error", {"message": str(exc), "code": "engine_error"})
        run.sink.emit("run.end", {"status": "failed"})
        return
    run.state = state or {}
    try:
        _finish(run, run.state)
    except Exception as exc:  # noqa: BLE001
        run.patch(status="failed", error=f"成稿映射失败：{exc}", error_code="adapter_error")
        run.sink.emit("error", {"message": run.error, "code": "adapter_error"})
        run.sink.emit("run.end", {"status": "failed"})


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
        }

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
        _RUNS[run_id] = run
        _POOL.submit(_work, run, body.query.strip(), body.intent)
        return {"run_id": run_id, "status": "running", "thread_id": thread_id, "intent": body.intent}

    @app.get("/internal/runs/{run_id}", dependencies=[Depends(_auth)])
    def get_run(run_id: str) -> dict[str, Any]:
        run = _RUNS.get(run_id)
        if run is None:
            raise HTTPException(status_code=404, detail={"code": "run_not_found", "message": "运行不存在"})
        return {
            "runId": run_id,
            "status": run.status,
            "intent": run.intent,
            "answer": run.answer,
            "error": run.error,
            "errorCode": run.error_code,
            "hasItinerary": bool(run.itinerary),
            "questions": run.questions,
        }

    @app.post("/internal/runs/{run_id}/resume", dependencies=[Depends(_auth)])
    def resume(run_id: str, body: ResumeBody) -> dict[str, Any]:
        run = _RUNS.get(run_id)
        if run is None:
            raise HTTPException(status_code=404, detail={"code": "run_not_found", "message": "运行不存在"})
        parts: list[str] = []
        answered: set[str] = set()
        for item in body.answers:
            if isinstance(item, dict):
                value = item.get("value") or item.get("answer")
                if not value:
                    continue
                text = str(value).strip()
                # 追问卡回的是"2"，拼回原句时必须带上单位，
                # 否则 intake 认不出这是人数，会一直追问下去
                field = str(item.get("field") or "")
                answered.add(field)
                if field in ("people", "travelers", "人数") and not re.search(r"[人位]", text):
                    text = f"{text} 人"
                elif field in ("days", "天数") and not re.search(r"天", text):
                    text = f"{text} 天"
                elif field in ("origin", "出发地") and not re.search(r"出发", text):
                    text = f"从{text} 出发"
                elif field in ("budget", "预算") and not re.search(r"预算", text):
                    text = f"预算 {text}"
                parts.append(text)
            elif item:
                parts.append(str(item))
        # 追问卡里空着的字段：填了默认值的（出发地/预算）按默认走，不再二次追问
        for question in run.questions:
            field = question.get("field", "")
            if field in answered or not question.get("optional"):
                continue
            if field == "origin":
                parts.append(f"从{current_city()} 出发")
            elif field == "budget":
                parts.append("预算不限")
        supplement = "；".join(parts).strip()
        if not supplement:
            raise HTTPException(status_code=422, detail={"code": "empty_answers", "message": "回答不能为空"})
        # v2 没有 interrupt 挂起，补参后按"原需求 + 补充"重新解析一遍；
        # 高德结果有磁盘缓存，重复取数只多几次模型调用
        merged = f"{run.query}；{supplement}" if run.query else supplement
        run.patch(status="running", questions=[], error="", error_code="")
        run.query = merged
        _POOL.submit(_work, run, merged, "plan")
        return {"run_id": run_id, "status": "running"}

    @app.post("/internal/runs/{run_id}/cancel", dependencies=[Depends(_auth)])
    def cancel(run_id: str) -> dict[str, Any]:
        run = _RUNS.get(run_id)
        if run is None:
            raise HTTPException(status_code=404, detail={"code": "run_not_found", "message": "运行不存在"})
        # graph.stream 是同步的，杀不掉当前节点的执行；这里只标记，
        # 等它自然结束时把结果丢弃并报 cancelled，避免"假装已停"
        run.cancelled = True
        if run.status in TERMINAL:
            run.patch(status="cancelled")
        return {"run_id": run_id, "status": "cancelling"}

    @app.get("/internal/runs/{run_id}/itinerary", dependencies=[Depends(_auth)])
    def get_itinerary(run_id: str) -> dict[str, Any]:
        run = _RUNS.get(run_id)
        if run is None:
            raise HTTPException(status_code=404, detail={"code": "run_not_found", "message": "运行不存在"})
        if not run.itinerary:
            raise HTTPException(status_code=404, detail={"code": "no_itinerary", "message": "尚未生成行程"})
        return {"runId": run_id, "itinerary": run.itinerary}

    @app.get("/internal/runs/{run_id}/markdown", dependencies=[Depends(_auth)])
    def get_markdown(run_id: str, fmt: str = Query(default="md")) -> dict[str, Any]:
        run = _RUNS.get(run_id)
        if run is None:
            raise HTTPException(status_code=404, detail={"code": "run_not_found", "message": "运行不存在"})
        markdown = str((run.state or {}).get("final_markdown") or "")
        if not markdown and not run.itinerary:
            raise HTTPException(status_code=404, detail={"code": "no_itinerary", "message": "尚未生成行程"})
        content = _plain(markdown) if fmt == "txt" else markdown
        return {"runId": run_id, "format": fmt, "content": content}

    @app.put("/internal/runs/{run_id}/itinerary", dependencies=[Depends(_auth)])
    def rework(run_id: str, body: ReworkBody) -> dict[str, Any]:
        run = _RUNS.get(run_id)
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
        run.sink.emit("run.start", {"thread_id": run.thread_id, "intent": "adjust", "query": "手动改稿重排"})
        run.sink.emit("step.start", {"agent": "adjust"})
        try:
            new_draft = apply_edit(draft, body.days, body.hotel)
            itinerary = to_itinerary(new_draft, (run.state or {}).get("review"),
                                     (run.state or {}).get("requirements"))
        except Exception as exc:  # noqa: BLE001
            run.sink.emit("error", {"message": str(exc), "code": "rework_error"})
            run.sink.emit("run.end", {"status": "failed"})
            raise HTTPException(status_code=422, detail={"code": "rework_error",
                                                        "message": f"改稿没排成：{exc}"}) from exc
        run.sink.emit("step.end", {"agent": "adjust"})
        run.state["draft"] = new_draft
        try:
            run.state["final_markdown"] = render_markdown(new_draft, (run.state or {}).get("review"))
        except Exception:  # noqa: BLE001
            pass
        run.patch(status="completed", itinerary=itinerary)
        total = itinerary.get("estimated_total") or itinerary.get("total_cost") or 0
        run.sink.emit("itinerary", {"title": itinerary.get("title", ""),
                                    "days": len(itinerary.get("days") or []),
                                    "estimated_total": total,
                                    "total": total})
        run.sink.emit("run.end", {"status": "completed"})
        return {"runId": run_id, "itinerary": run.itinerary}

    @app.get("/internal/stats", dependencies=[Depends(_auth)])
    def stats() -> dict[str, Any]:
        by_status: dict[str, int] = {}
        for run in _RUNS.values():
            by_status[run.status] = by_status.get(run.status, 0) + 1
        return {"total": len(_RUNS), "by_status": by_status, "threads": len(_ENGINES)}

    @app.get("/internal/runs/{run_id}/events")
    async def events(run_id: str, last_seq: int = Query(default=0),
                     token: str | None = Query(default=None),
                     x_internal_token: str | None = Header(default=None)) -> EventSourceResponse:
        given = token or x_internal_token or ""
        if not _token_ok(given):
            raise HTTPException(status_code=401, detail={"code": "unauthorized", "message": "内部令牌无效"})
        run = _RUNS.get(run_id)
        sink: EventSink | None = get_sink(run_id)
        if run is None or sink is None:
            raise HTTPException(status_code=404, detail={"code": "run_not_found", "message": "运行不存在或已过期"})

        async def stream():
            cursor: int = max(0, last_seq)
            queue: asyncio.Queue = asyncio.Queue()
            loop = asyncio.get_running_loop()
            idle = 0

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
                        yield {"event": event["type"], "id": str(event["seq"]),
                               "data": json.dumps(event, ensure_ascii=False)}
                    # 收流看 run 的状态，不看缓冲里有没有 run.end：重连是从 0 回放的，
                    # 历史里带着上一轮"等你补充"的 run.end，照着它收流会把续跑的事件全丢掉
                    if run.status in TERMINAL and run.status != "awaiting":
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

    return app


app = create_app()
