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


_KNOWLEDGE_TOOLS = {"query_knowledge", "explore_knowledge"}


def knowledge_hits(name: str, result: Any, limit: int = 12) -> dict[str, Any] | None:
    """知识库类工具的结构化命中，供前端右侧面板原样展示。

    为什么单独抠一份：`output` 只留 480 字，够模型看、不够人看。
    这里按节点整理成 name/type/city/summary，字段短、条数可控，
    前端可以直接列出来，也能按类型上色。
    """
    if name not in _KNOWLEDGE_TOOLS:
        return None
    data = result
    if isinstance(result, str):
        try:
            data = json.loads(result)
        except (TypeError, ValueError):
            return None
    if not isinstance(data, dict):
        return None
    if data.get("available") is False:
        return {"hits": [], "total": 0, "available": False}

    raw_items = data.get("items") or data.get("nodes") or []
    hits: list[dict[str, Any]] = []
    for item in raw_items:
        if not isinstance(item, dict):
            continue
        label = item.get("name")
        if not label:
            continue
        hits.append(
            {
                "key": item.get("key") or item.get("nodeKey") or "",
                "name": str(label),
                "type": str(item.get("type") or ""),
                "city": str(item.get("city") or ""),
                "summary": _text(item.get("summary") or item.get("description") or "", 120),
                # 坐标跟着走：右栏点开命中要能落到地图上
                "lat": item.get("lat"),
                "lng": item.get("lng"),
            }
        )
        if len(hits) >= limit:
            break
    return {
        "hits": hits,
        "total": int(data.get("total") or len(hits)),
        "seed": data.get("seed") or [],
        "edges": len(data.get("edges") or []) if data.get("action") == "neighbors" else 0,
    }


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
    payload = {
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
    # 知识库命中：结构化另存一份，前端右栏据此渲染"这次查到了什么"
    hits = knowledge_hits(name, result)
    if hits is not None:
        payload["knowledge"] = hits
    return payload
