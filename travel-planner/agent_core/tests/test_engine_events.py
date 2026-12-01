"""引擎事件：节点执行后必须吐出 agent.result（轨迹表的唯一数据源）。

背景：轨迹表只认 agent.result，而引擎过去只发 step.start/step.end，
导致 agent_traces 在生产路径上始终为空。这组用例把"必须发"钉死。
"""

from __future__ import annotations

import pytest

from app import engine as engine_module
from app.engine import TripPlannerEngine


class _FakeGraph:
    """按 LangGraph stream_mode="updates" 的形状吐 chunk。"""

    def __init__(self, chunks):
        self._chunks = chunks

    def stream(self, payload, config, stream_mode=None):  # noqa: D401, ARG002
        for chunk in self._chunks:
            yield chunk


class _FakeEngine(TripPlannerEngine):
    """绕过真图与真实快照，只测 _run 的事件输出。"""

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
    """_run 末尾会记一条问询日志，测试里不碰 sqlite。"""
    monkeypatch.setattr(engine_module.db, "log_inquiry", lambda *a, **k: None)


def _collect(chunks):
    events: list[tuple[str, str, dict]] = []
    engine = _FakeEngine(chunks)
    engine.on_event = lambda kind, node, extra=None: events.append((kind, node, extra or {}))
    engine._run({"query": "成都3天"})
    return events


def test_result_carries_trace_fields():
    events = _collect([
        {"intake": {"trace": ["解析需求"], "intent": "plan"}},
        {"planner": {"trace": ["编排行程"], "draft": {"title": "成都3日"}}},
    ])

    results = [item for item in events if item[0] == "agent.result"]
    assert [node for _, node, _ in results] == ["intake", "planner"]

    first = results[0][2]
    assert first["round"] == 1
    assert first["status"] == "ok"
    assert 0 <= first["ms"] < 60_000
    assert len(first["digest"]) == 16
    assert "解析需求" in first["output"]


def test_degraded_node_is_marked():
    events = _collect([{"critic": {"degraded": True, "degraded_reason": "质检超时"}}])

    payload = [item for item in events if item[0] == "agent.result"][0][2]
    assert payload["status"] == "degraded"
    assert payload["reason"] == "质检超时"


def test_error_node_is_marked():
    events = _collect([{"research": {"error": "高德配额用尽"}}])

    payload = [item for item in events if item[0] == "agent.result"][0][2]
    assert payload["status"] == "error"
    assert payload["reason"] == "高德配额用尽"


def test_repeated_node_increases_round():
    events = _collect([{"adjust": {"trace": ["改一次"]}}, {"adjust": {"trace": ["改两次"]}}])

    rounds = [item[2]["round"] for item in events if item[0] == "agent.result"]
    assert rounds == [1, 2]


def test_digest_differs_when_output_differs():
    events = _collect([{"planner": {"draft": {"title": "A"}}}, {"critic": {"draft": {"title": "B"}}}])

    digests = [item[2]["digest"] for item in events if item[0] == "agent.result"]
    assert digests[0] != digests[1]


def test_non_dict_update_still_emits():
    events = _collect([{"finalize": None}])

    payload = [item for item in events if item[0] == "agent.result"][0][2]
    assert payload["status"] == "ok"
    assert payload["digest"]
