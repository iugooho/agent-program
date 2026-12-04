"""工具执行代理：参数校验、预算限流、结果截断与审计计数。

这四件事以前散在各工具里：模型传错参数就是一段乱栈，工具抛异常节点跟着挂，
一次问答能打出十几个外部调用，一份全量 POI 结果还能把上下文顶爆。
现在统一在 `execute_tool` 收口，这里把四条边界钉住。
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

import pytest
from langchain_core.tools import tool

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from app.tools import registry  # noqa: E402


@tool
def echo_tool(text: str, limit: int = 3) -> str:
    """回声：返回按 limit 截断后的文本。"""
    return json.dumps({"text": text[:limit]}, ensure_ascii=False)


@tool
def big_tool(size: int) -> str:
    """返回超长结果，用于验证截断。"""
    return json.dumps({"data": "x" * size})


@tool
def error_tool(size: int) -> str:
    """返回一个很大的错误载荷：错误不能被当成普通长文本截掉。"""
    return json.dumps({"error": "上游 502", "detail": "x" * size}, ensure_ascii=False)


@tool
def broken_tool(city: str) -> str:
    """总是抛异常，用于验证异常归一。"""
    raise RuntimeError("上游 502")


@pytest.fixture(autouse=True)
def _register(monkeypatch: pytest.MonkeyPatch):
    registry.reset_stats()
    monkeypatch.setitem(registry.TOOL_MAP, "echo_tool", echo_tool)
    monkeypatch.setitem(registry.TOOL_MAP, "big_tool", big_tool)
    monkeypatch.setitem(registry.TOOL_MAP, "error_tool", error_tool)
    monkeypatch.setitem(registry.TOOL_MAP, "broken_tool", broken_tool)
    monkeypatch.setitem(registry.POLICIES, "echo_tool", registry.ToolPolicy())
    monkeypatch.setitem(registry.POLICIES, "big_tool", registry.ToolPolicy(max_chars=120))
    monkeypatch.setitem(registry.POLICIES, "error_tool", registry.ToolPolicy(max_chars=120))
    monkeypatch.setitem(registry.POLICIES, "broken_tool", registry.ToolPolicy())


def test_unknown_tool_returns_structured_error():
    data = json.loads(registry.execute_tool("no_such_tool", {}))

    assert data["code"] == "unknown_tool"
    assert "no_such_tool" in data["error"]
    # 报错要给出可选工具，模型才能改口去调对的那个
    assert "echo_tool" in data["available"]


def test_invalid_args_are_rejected_before_execution():
    data = json.loads(registry.execute_tool("echo_tool", {"limit": 2}))

    assert data["code"] == "invalid_args"
    # 校验没过就不该真的执行，也不该计入调用量
    assert registry.stats()["calls"] == 0


def test_explicit_none_falls_back_to_default():
    data = json.loads(registry.execute_tool("echo_tool", {"text": "abcd", "limit": None}))

    assert data["text"] == "abc"


def test_tool_exception_is_normalized():
    data = json.loads(registry.execute_tool("broken_tool", {"city": "成都"}))

    assert data["code"] == "tool_exception"
    assert "502" in data["error"]
    assert registry.stats()["errors"] == 1


def test_big_result_is_clipped():
    text = registry.execute_tool("big_tool", {"size": 4000})

    assert "输出已截断" in text
    assert len(text) < 400


def test_error_payload_is_never_clipped():
    text = registry.execute_tool("error_tool", {"size": 4000})

    # 错误载荷一旦被截成非法 json，上游会按"成功"处理，比不截更糟
    assert json.loads(text)["error"] == "上游 502"
    assert "输出已截断" not in text


def test_budget_stops_runaway_calls():
    budget = registry.ToolBudget(limit=1)

    first = json.loads(registry.execute_tool("echo_tool", {"text": "a"}, budget=budget))
    second = json.loads(registry.execute_tool("echo_tool", {"text": "b"}, budget=budget))

    assert first["text"] == "a"
    assert second["code"] == "tool_budget_exhausted"
    assert budget.used == 1 and budget.blocked == 1


def test_stats_count_by_tool():
    registry.execute_tool("echo_tool", {"text": "a"})
    registry.execute_tool("broken_tool", {"city": "成都"})

    stats = registry.stats()
    assert stats["calls"] == 2
    assert stats["errors"] == 1
    assert stats["by_tool"]["echo_tool"]["calls"] == 1
    assert stats["by_tool"]["broken_tool"]["errors"] == 1
