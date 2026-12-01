"""工具级轨迹的载荷构造。

为什么不在这里直接发事件：图节点由 LangGraph 在自己的执行上下文里跑，
节点内的"当前事件通道"不可靠（ContextVar 不保证跨执行器传播，实测会静默丢失）。
所以工具循环只把每次调用的载荷塞进节点返回值，由 engine 在拿到节点 update 后
统一走已有的事件通道发出——那条通道已经被 agent.result 验证是通的。
"""

from __future__ import annotations

import hashlib
import json
from typing import Any


def _text(value: Any, limit: int) -> str:
    text = value if isinstance(value, str) else json.dumps(value, ensure_ascii=False, default=str)
    text = " ".join(str(text).split())
    return text if len(text) <= limit else text[:limit] + "…"


def status_of(result: Any) -> tuple[str, str]:
    """工具结果自带 error/degraded 时按失败归类，其余算成功。"""
    data = result
    if isinstance(result, str):
        try:
            data = json.loads(result)
        except (TypeError, ValueError):
            return "ok", ""
    if isinstance(data, dict):
        if data.get("error"):
            return "error", str(data.get("error"))
        if data.get("degraded"):
            return "degraded", str(data.get("reason") or data.get("degraded_reason") or "")
    return "ok", ""


def tool_payload(
    name: str,
    args: Any,
    result: Any,
    round_no: int,
    seconds: float,
    status: str | None = None,
    reason: str = "",
) -> dict[str, Any]:
    """把一个工具调用压成轨迹字段：轮次、状态、耗时、指纹、入参与结果摘要。"""
    if status is None:
        status, reason = status_of(result)
    preview = _text(result, 480)
    return {
        "name": name,
        "round": max(1, round_no),
        "status": status,
        "reason": reason[:512],
        "ms": max(0, int(seconds * 1000)),
        "digest": hashlib.sha256(preview.encode("utf-8")).hexdigest()[:16],
        "output": preview,
        # 入参单独给：调试时要看清"它拿什么参数去查的"，结果对不对得先看问得对不对
        "args": _text(args, 200),
    }
