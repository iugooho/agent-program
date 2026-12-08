"""Java 工具层桥：智能体取数先走 Java 的 /internal/v1/tools，拿不到再回退本地直连。

为什么要这一层：高德 Key 原来在 Python 与 Java 各落一份，限流、缓存、调用溯源也是两套。
收口之后 Java 是唯一的出网点，Python 只描述"要打哪个接口"。

设计上刻意做成"弱依赖"：
- 未配置内部令牌（本地单跑 Python）时 enabled() 为假，直接走本地直连，不需要 Java 在跑；
- Java 不可达、超时、返回非 0 业务码、结果结构不对，一律返回 None，由调用方降级；
- 关闭开关 {@code APP_AGENT_TOOL_BRIDGE=off} 可强制回到直连，方便对比排查。
"""

from __future__ import annotations

import json
import logging
import os
import urllib.error
import urllib.request
from typing import Any

_DEFAULT_BASE = "http://127.0.0.1:8080"
_TIMEOUT = 20.0

log = logging.getLogger(__name__)
# 桥不可达时每次请求都会失败，一分钟几十条 warning 谁都不看；
# 同一个工具同一种失败只喊一次，足够让人发现"端口配错了"
_WARNED: set[tuple[str, str]] = set()


def _warn_once(key: tuple[str, str], msg: str, *args: Any) -> None:
    if key in _WARNED:
        return
    _WARNED.add(key)
    log.warning(msg, *args)


def base_url() -> str:
    """Java 后端地址。默认与本地开发一致（backed 8080）。"""
    return os.getenv("APP_AGENT_JAVA_BASE_URL", _DEFAULT_BASE).rstrip("/")


def _token() -> str:
    """内部令牌，与后端 APP_AGENT_INTERNAL_TOKEN 必须一致。"""
    return os.getenv("APP_AGENT_INTERNAL_TOKEN", "").strip()


def enabled() -> bool:
    """是否启用桥接：有令牌且没被显式关掉。"""
    if not _token():
        return False
    return os.getenv("APP_AGENT_TOOL_BRIDGE", "on").strip().lower() not in {"off", "0", "false", "no"}


def call_tool(name: str, args: dict[str, Any], timeout: float = _TIMEOUT) -> dict[str, Any] | None:
    """调一次 Java 内部工具。

    Args:
        name: 工具名，例如 ``amap-proxy``。
        args: 工具参数，结构由工具自己约定。
        timeout: 超时秒数。

    Returns:
        ``data`` 里的字典；未启用、不可达、业务码非 0、结构不对时返回 None（调用方降级）。
    """
    if not enabled():
        return None
    body = json.dumps(
        {"run_id": os.getenv("APP_AGENT_RUN_ID", ""), "trip_id": "", "args": args},
        ensure_ascii=False,
    ).encode("utf-8")
    request = urllib.request.Request(
        f"{base_url()}/internal/v1/tools/{name}",
        data=body,
        method="POST",
        headers={
            "Content-Type": "application/json",
            "X-Internal-Token": _token(),
        },
    )
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            payload = json.loads(response.read().decode("utf-8"))
    except (urllib.error.URLError, TimeoutError, ValueError, OSError) as exc:
        # 桥挂了不等于活干不了：交给本地直连。但必须喊一声——
        # 端口配错时所有知识库调用都会静默变空，日志里只剩"无相关条目"
        _warn_once(
            (name, "unreachable"),
            "工具桥不可达：%s -> %s（%s）；后续同类失败不再提示，请检查 APP_AGENT_JAVA_BASE_URL",
            name,
            base_url(),
            exc,
        )
        return None
    if not isinstance(payload, dict) or payload.get("code") != 0:
        _warn_once(
            (name, "code"),
            "工具桥返回非 0：%s code=%s message=%s",
            name,
            (payload or {}).get("code") if isinstance(payload, dict) else "?",
            (payload or {}).get("message") if isinstance(payload, dict) else payload,
        )
        return None
    data = payload.get("data")
    return data if isinstance(data, dict) else None


def amap_proxy(path: str, params: dict[str, Any]) -> dict[str, Any] | None:
    """经 Java 代理打一次高德接口，返回高德原始 JSON。

    Args:
        path: 高德接口路径，例如 ``/v3/place/text``。
        params: 查询参数（不需要带 key，由 Java 注入）。

    Returns:
        高德响应体；失败返回 None。
    """
    return call_tool("amap-proxy", {"path": path, "params": params})
