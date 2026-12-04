"""工具级轨迹：谁调了什么工具、花了多久、拿到什么。

背景：以前只有 agent 级轨迹，"这一步慢"看不出是模型慢还是高德慢，
"查了哪些数据"也无从追溯。工具调用跑在 LangGraph 的执行上下文里，节点自己发事件会丢，
所以路径是"工具循环把载荷带进节点返回值 → engine 统一发 tool.result"。
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

import pytest
from langchain_core.messages import AIMessage

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

import app.agents.tool_loop as tool_loop_module  # noqa: E402
from app import engine as engine_module  # noqa: E402
from app import trace_channel  # noqa: E402
from app.engine import TripPlannerEngine  # noqa: E402


class _FakeLLM:
    def __init__(self, responses):
        self._responses = list(responses)

    def bind_tools(self, tools):  # noqa: ARG002
        return self

    def invoke(self, messages):  # noqa: ARG002
        return self._responses.pop(0)


def _call(name: str, args: dict) -> AIMessage:
    return AIMessage(content="", tool_calls=[{"name": name, "args": args, "id": f"id-{name}"}])


def test_payload_has_full_fields():
    payload = trace_channel.tool_payload(
        "get_city_weather", {"city": "成都"}, json.dumps({"temp": 18}), 1, 0.037
    )

    assert payload["name"] == "get_city_weather"
    assert payload["round"] == 1
    assert payload["status"] == "ok"
    assert payload["ms"] == 37
    assert len(payload["digest"]) == 16
    assert "成都" in payload["args"]
    assert "18" in payload["output"]


def test_error_and_degraded_are_classified():
    status, reason = trace_channel.status_of(json.dumps({"error": "未配置 AMAP_API_KEY"}))
    assert status == "error" and "AMAP_API_KEY" in reason

    status, reason = trace_channel.status_of(json.dumps({"degraded": True, "reason": "高德超时"}))
    assert status == "degraded" and "超时" in reason

    assert trace_channel.status_of("纯文本结果") == ("ok", "")


def test_output_is_truncated():
    payload = trace_channel.tool_payload("search_hotels", {"city": "成都"}, "x" * 5000, 1, 0.02)
    assert len(payload["output"]) <= 481


def test_tool_loop_returns_call_payloads(monkeypatch):
    weather = _call("get_city_weather", {"city": "成都"})
    route = _call("plan_walking_route", {"origin_lnglat": "1,2"})
    monkeypatch.setattr(
        tool_loop_module, "get_llm", lambda **_: _FakeLLM([weather, route, weather, AIMessage(content="好了")])
    )
    monkeypatch.setattr(tool_loop_module, "execute_tool", lambda name, args, budget=None: "{}")

    answer, trace, calls = tool_loop_module.run_tool_loop("sys", "问两遍天气再走路", max_rounds=4)

    assert answer == "好了"
    assert any(line.startswith("[tool] get_city_weather") for line in trace)
    assert [(item["name"], item["round"]) for item in calls] == [
        ("get_city_weather", 1),
        ("plan_walking_route", 1),
        ("get_city_weather", 2),
    ]


class _FakeGraph:
    def __init__(self, chunks):
        self._chunks = chunks

    def stream(self, payload, config, stream_mode=None):  # noqa: ARG002
        for chunk in self._chunks:
            yield chunk


class _FakeEngine(TripPlannerEngine):
    def __init__(self, chunks, snapshot=None):
        self.echo = False
        self.on_event = None
        self.graph = _FakeGraph(chunks)
        self.thread_id = "thread-test"
        self.base_thread = "thread-test"
        self._trip_seq = 1
        self._snapshot = snapshot or {"answer": "ok"}

    def snapshot(self):
        return dict(self._snapshot)


@pytest.fixture(autouse=True)
def _no_db(monkeypatch):
    monkeypatch.setattr(engine_module.db, "log_inquiry", lambda *a, **k: None)


def test_engine_emits_tool_result_for_node_tool_calls():
    events: list[tuple[str, str, dict]] = []
    engine = _FakeEngine(
        [
            {
                "qa": {
                    "answer": "打车更快",
                    "trace": ["[qa] 已结合高德路径工具作答"],
                    "tool_calls": [
                        {
                            "name": "plan_transit_route",
                            "round": 1,
                            "status": "ok",
                            "ms": 420,
                            "digest": "abcd1234abcd1234",
                            "args": "{\"city\":\"成都\"}",
                            "output": "{\"duration_min\":28}",
                            "reason": "",
                        }
                    ],
                }
            }
        ]
    )
    engine.on_event = lambda kind, node, extra=None: events.append((kind, node, extra or {}))

    engine._run({"query": "怎么从宽窄巷子去春熙路"})

    tools = [item for item in events if item[0] == "tool.result"]
    assert len(tools) == 1
    kind, name, payload = tools[0]
    assert name == "plan_transit_route"
    assert payload["ms"] == 420
    assert "duration_min" in payload["output"]
    # name 只出现在事件名里，不再混进载荷
    assert "name" not in payload


def test_engine_ignores_nodes_without_tool_calls():
    events: list[tuple[str, str, dict]] = []
    engine = _FakeEngine([{"planner": {"trace": ["编排行程"]}}])
    engine.on_event = lambda kind, node, extra=None: events.append((kind, node, extra or {}))

    engine._run({"query": "成都3天"})

    assert [item[0] for item in events if item[0] == "tool.result"] == []
