"""LangGraph 会话存档：统一使用进程内 InMemorySaver。

业务记录（行程、咨询、线路、run 台账、用户记忆）全部持久化到 MySQL；
图执行中的多轮会话状态不跨进程保存，服务重启后从新会话开始。
"""

from __future__ import annotations

from typing import Any

from langgraph.checkpoint.memory import InMemorySaver

_SAVER: Any | None = None


def describe() -> str:
    """给日志与 /healthz 的存储说明。"""
    return "memory"


def get_checkpointer() -> Any:
    """取进程级唯一的内存存档器。"""
    global _SAVER
    if _SAVER is None:
        _SAVER = InMemorySaver()
    return _SAVER


def close_checkpointer() -> None:
    """释放存档器；下一次调用会创建新的空存档。"""
    global _SAVER
    _SAVER = None
