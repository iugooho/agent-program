"""知识库查询：按名称/城市查知识图谱，或展开某个地点的邻居。

真实查询在 Java 的 `kg-query` 工具里（`/internal/v1/tools/kg-query`）：
图谱库连接、SQL 与字段口径只维护一份，Python 侧不需要 PG 连接串。

弱依赖：没配内部令牌（本地单跑 Python）或 Java 不可达时，这里全部返回 None，
调用方按"知识库不可用"降级，不影响出稿——和 `java_bridge` 的约定一致。
"""

from __future__ import annotations

from typing import Any

from app.tools import java_bridge

_DEFAULT_LIMIT = 8


def _clean(args: dict[str, Any]) -> dict[str, Any]:
    """去掉空值：Java 侧按"参数为空即不过滤"处理，传空串和传 None 结果一样。"""
    return {key: value for key, value in args.items() if value not in (None, "", [], {})}


def search(
    q: str = "",
    *,
    type: str | None = None,
    province: str | None = None,
    city: str | None = None,
    limit: int = _DEFAULT_LIMIT,
) -> dict[str, Any] | None:
    """按关键词查节点，可再按类型/省/市收窄。

    Args:
        q: 名称或节点键片段，空串表示不限名称。
        type: 节点类型，如 ``景点`` / ``餐饮`` / ``住宿``。
        province: 省级行政区简称，如 ``云南``。
        city: 城市或州，如 ``大理州`` / ``黄山市``。
        limit: 返回条数上限。

    Returns:
        ``{"action": "search", "items": [...], "total": n}``；知识库不可用时返回 None。
    """
    return java_bridge.call_tool(
        "kg-query",
        _clean({"action": "search", "q": q, "type": type, "province": province, "city": city, "limit": limit}),
    )


def neighbors(
    keys: list[str] | None = None,
    *,
    q: str = "",
    limit: int = 20,
) -> dict[str, Any] | None:
    """取某地点的一跳邻居与内部连边。

    Args:
        keys: 节点键列表（``poi:xxx`` / ``ent:xxx`` / ``sight:省:名称``）。
        q: 不知道键时的名称，服务端会先按名称解析成键。
        limit: 总节点上限。

    Returns:
        ``{"action": "neighbors", "seed": [...], "nodes": [...], "edges": [...]}``；不可用时 None。
    """
    return java_bridge.call_tool(
        "kg-query",
        _clean({"action": "neighbors", "keys": keys or [], "q": q, "limit": limit}),
    )


def stats() -> dict[str, Any] | None:
    """库规模与类型/省份/来源分布。

    Returns:
        ``{"action": "stats", "nodes": n, "edges": m, "types": {...}, ...}``；不可用时 None。
    """
    return java_bridge.call_tool("kg-query", {"action": "stats"})


def available() -> bool:
    """知识库查询当前是否可用（取决于 Java 桥是否启用）。"""
    return java_bridge.enabled()


def digest(payload: dict[str, Any] | None, limit: int = 8) -> str:
    """把查询结果压成一行给 trace / prompt 用的摘要。"""
    if not payload:
        return ""
    items = payload.get("items") or payload.get("nodes") or []
    if not items:
        return ""
    names = []
    for item in items[:limit]:
        name = item.get("name")
        if name and name not in names:
            names.append(str(name))
    return "、".join(names)
