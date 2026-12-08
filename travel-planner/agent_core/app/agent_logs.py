"""Agent 执行轨迹日志。

分工表里的「Agent 执行轨迹」一行：每一步的 Prompt、耗时、状态、错误摘要、模型降级。
日志底座（格式、脱敏、留存、采集）由 A 负责，这里只负责**事件内容**：
每个事件一行、`event=` 开头，后接空格分隔的 `key=value`，事件名与字段保持稳定，
等 A 的统一采集落地后把这个 logger 接过去即可。

两个刻意的取舍：

1. **不记录 Prompt 正文**。默认只留 `promptChars` 与 `promptDigest`——排查"问得对不对"
   不需要原文，而原文里有用户行程、预算、同行人，属于要脱敏的东西。
   本地要看全文时设 `APP_AGENT_LOG_PROMPT=1`，才多打前 200 字。
2. **模型调用的节点归属靠缓冲区回填**。节点在 LangGraph 的执行上下文里跑，
   自己拿不到"当前事件通道"（ContextVar 跨执行器会静默丢失，实测过），
   所以 `llm_call()` 先落进本线程的缓冲，等 engine 收到下一个节点 update 时
   由 `flush_llm(node)` 补上节点名再打——和工具轨迹（trace_channel）同一套办法。

线程安全：状态放在 `threading.local()`。agent 服务跑在线程池里，
LangGraph 的同步执行不会换线程，所以"哪个线程在跑哪条 run"是准的；
换成异步执行器要重新审这里。
"""

from __future__ import annotations

import hashlib
import json
import logging
import os
import re
import threading
import time
from logging.handlers import RotatingFileHandler
from pathlib import Path
from typing import Any

LOGGER_NAME = "agent_core.agent.events"

# 日志级别：底座统一配置后可覆盖；默认 INFO，把 5xx/降级也都留下
_LEVEL = getattr(logging, os.getenv("APP_AGENT_LOG_LEVEL", "INFO").upper(), logging.INFO)
# Prompt 正文开关：默认关，只落指纹与长度
_LOG_PROMPT = os.getenv("APP_AGENT_LOG_PROMPT", "").strip() in {"1", "true", "yes", "on"}
_PROMPT_HEAD = 200
_REASON_LIMIT = 240
_LOG_DIR = Path(os.getenv("APP_AGENT_LOG_DIR", str(Path(__file__).resolve().parent.parent / "logs")))
_LOG_MAX_BYTES = max(1024 * 1024, int(os.getenv("APP_AGENT_LOG_MAX_BYTES", str(100 * 1024 * 1024))))
_LOG_BACKUP_COUNT = max(1, int(os.getenv("APP_AGENT_LOG_BACKUP_COUNT", "30")))

log = logging.getLogger(LOGGER_NAME)

_state = threading.local()
_READY = False
_INIT_LOCK = threading.Lock()


def _instance() -> logging.Logger:
    """给这个 logger 挂一个自己的 handler：uvicorn 只配了 uvicorn.* 的日志，
    root 默认 WARNING 且没有 handler，INFO 会直接掉进 lastResort 被吞掉。"""
    global _READY
    if _READY:
        return log
    with _INIT_LOCK:
        if not _READY:
            formatter = logging.Formatter("%(asctime)s %(levelname)s " + LOGGER_NAME + " %(message)s")
            stream_handler = logging.StreamHandler()
            stream_handler.setFormatter(formatter)
            handlers: list[logging.Handler] = [stream_handler]
            try:
                _LOG_DIR.mkdir(parents=True, exist_ok=True)
                file_handler = RotatingFileHandler(
                    _LOG_DIR / "agent-core.log",
                    maxBytes=_LOG_MAX_BYTES,
                    backupCount=_LOG_BACKUP_COUNT,
                    encoding="utf-8",
                )
                file_handler.setFormatter(formatter)
                handlers.append(file_handler)
            except OSError as exc:
                stream_handler.handle(
                    logging.LogRecord(
                        LOGGER_NAME,
                        logging.WARNING,
                        __file__,
                        0,
                        "agent trace file logging unavailable: %s",
                        (exc,),
                        None,
                    )
                )
            log.handlers = handlers
            log.setLevel(_LEVEL)
            log.propagate = False
            _READY = True
    return log


def _clip(text: Any, limit: int) -> str:
    value = " ".join(str(text if text is not None else "").split())
    return value if len(value) <= limit else value[:limit] + "…"


def _digest(text: Any) -> str:
    raw = text if isinstance(text, str) else json.dumps(text, ensure_ascii=False, default=str)
    return hashlib.sha256(raw.encode("utf-8", "replace")).hexdigest()[:16]


_NEEDS_QUOTE = re.compile(r"\s")


def _kv(key: str, value: Any) -> str:
    """拼一个 key=value：带空格或中文标点的值加引号，保证一眼能从头读到尾。"""
    if value is None or value == "":
        return f"{key}=-"
    text = _clip(value, 300)
    if _NEEDS_QUOTE.search(text):
        return f'{key}="{text.replace(chr(34), chr(39))}"'
    return f"{key}={text}"


def _line(event: str, fields: list[tuple[str, Any]]) -> str:
    parts = [f"event={event}"]
    parts.extend(_kv(k, v) for k, v in fields if v is not None)
    return " ".join(parts)


def event(name_of_event: str, level: int = logging.INFO, run_id: str = "", **fields: Any) -> None:
    """打一条轨迹事件。没绑定 run 的场合（CLI、评估脚本）直接跳过，别污染终端。"""
    if not run_id:
        run_id = bound_run()
    if not run_id:
        return
    pairs: list[tuple[str, Any]] = [("runId", run_id)]
    pairs.extend(fields.items())
    _instance().log(level, _line(name_of_event, pairs))


# ---------------------------------------------------------------- 运行上下文
def bind(run_id: str, thread_id: str = "", intent: str = "") -> None:
    _state.run_id = run_id
    _state.thread_id = thread_id
    _state.intent = intent
    _state.pending = []
    _instance()


def unbind() -> None:
    for key in ("run_id", "thread_id", "intent", "pending"):
        setattr(_state, key, None)


def bound_run() -> str:
    return str(getattr(_state, "run_id", "") or "")


def bound_thread() -> str:
    return str(getattr(_state, "thread_id", "") or "")


# ---------------------------------------------------------------- 生命周期
def run_start(run_id: str, thread_id: str, user_id: str, intent: str, query: str) -> None:
    """只记长度，不记用户原话——一句话里就可能有"我妈 70 岁""预算 3000"。"""
    event(
        "agent.run.start",
        run_id=run_id,
        threadId=thread_id,
        userRef=user_id or "-",
        intent=intent,
        queryChars=len(query or ""),
        queryDigest=_digest(query or ""),
    )


def run_end(run_id: str, status: str, metrics: dict[str, Any], duration_ms: int, error: str = "") -> None:
    m = metrics or {}
    level = logging.INFO
    if status in ("failed",):
        level = logging.ERROR
    elif status in ("cancelled", "awaiting"):
        level = logging.WARN
    event(
        "agent.run.end",
        level=level,
        run_id=run_id,
        status=status,
        steps=m.get("steps", 0),
        ok=m.get("ok", 0),
        degraded=m.get("degraded", 0),
        errors=m.get("error", 0),
        agentMs=m.get("agent_ms", 0),
        toolCalls=m.get("tool_calls", 0),
        toolErrors=m.get("tool_errors", 0),
        revisions=m.get("revisions", 0),
        durationMs=max(0, int(duration_ms)),
        stages=",".join(str(x) for x in (m.get("stages") or [])) or "-",
        reason=error or None,
    )


# ---------------------------------------------------------------- 节点与工具
def step(
    node: str,
    round_no: int,
    status: str,
    ms: int,
    digest: str,
    reason: str = "",
    output_chars: int = 0,
    tools: int = 0,
) -> None:
    """一个节点跑完：耗时、状态、产物指纹、错误摘要。"""
    level = logging.INFO
    if status == "error":
        level = logging.ERROR
    elif status == "degraded":
        level = logging.WARN
    event(
        "agent.step",
        level=level,
        node=node,
        round=max(1, int(round_no or 1)),
        status=status or "ok",
        ms=max(0, int(ms)),
        digest=digest or "-",
        outputChars=int(output_chars),
        tools=int(tools),
        reason=_clip(reason, _REASON_LIMIT) if reason else None,
    )


def tool_call(node: str, name: str, payload: dict[str, Any]) -> None:
    """一次工具调用的摘要：入参与结果各留指纹与长度，正文不落。"""
    if not bound_run():
        return
    status = str(payload.get("status") or "ok")
    level = logging.WARN if status != "ok" else logging.INFO
    event(
        "agent.tool.call",
        level=level,
        node=node or "-",
        tool=name or "-",
        round=payload.get("round", 1),
        status=status,
        ms=payload.get("ms", 0),
        argsChars=len(str(payload.get("args") or "")),
        argsDigest=_digest(str(payload.get("args") or "")),
        digest=payload.get("digest") or "-",
        reason=_clip(payload.get("reason") or "", _REASON_LIMIT) if payload.get("reason") else None,
    )


# ---------------------------------------------------------------- 模型调用
def llm_call(
    model: str,
    temperature: float,
    max_tokens: int,
    system: str,
    prompt: str,
    attempt: int,
    status: str,
    ms: int,
    reason: str = "",
) -> None:
    """一次模型请求。节点归属先留空，等 flush_llm(node) 回填。"""
    if not bound_run():
        return
    if _state.pending is None:
        _state.pending = []
    _state.pending.append(
        {
            "node": "",
            "model": model,
            "temperature": temperature,
            "maxTokens": max_tokens,
            "attempt": attempt,
            "status": status,
            "ms": ms,
            "reason": reason,
            "systemDigest": _digest(system or ""),
            "promptChars": len(prompt or ""),
            "promptDigest": _digest(prompt or ""),
            "promptHead": (prompt or "")[:_PROMPT_HEAD] if _LOG_PROMPT else "",
        }
    )


def flush_llm(node: str) -> None:
    """把一个节点期间攒下的模型调用打出去。engine 每收到一个节点 update 调一次。"""
    pending = getattr(_state, "pending", None) or []
    if not pending:
        return
    _state.pending = []
    for item in pending:
        status = str(item.get("status") or "ok")
        level = logging.INFO
        if status in ("empty", "no_retry", "fail"):
            level = logging.WARN
        fields: list[tuple[str, Any]] = [
            ("node", node or item.get("node") or "-"),
            ("attempt", item.get("attempt")),
            ("model", item.get("model")),
            ("temperature", item.get("temperature")),
            ("maxTokens", item.get("maxTokens")),
            ("ms", item.get("ms")),
            ("status", status),
            ("promptChars", item.get("promptChars")),
            ("promptDigest", item.get("promptDigest")),
            ("systemDigest", item.get("systemDigest")),
        ]
        if item.get("promptHead"):
            fields.append(("promptHead", item.get("promptHead")))
        if item.get("reason"):
            fields.append(("reason", _clip(item.get("reason"), _REASON_LIMIT)))
        event("agent.llm.call", level=level, **dict(fields))


def llm_failed(node: str, attempts: int, reason: str, retryable: bool = True) -> None:
    """彻底放弃：调用方随后会走"规则兜底"，在轨迹里表现为该节点 status=degraded。"""
    event(
        "agent.llm.failed",
        level=logging.ERROR,
        node=node or "-",
        attempts=attempts,
        retryable=str(bool(retryable)).lower(),
        reason=_clip(reason, _REASON_LIMIT),
    )


def now_ms(start: float) -> int:
    return max(0, int((time.perf_counter() - start) * 1000))
