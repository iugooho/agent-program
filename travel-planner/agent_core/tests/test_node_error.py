"""失败可见：节点抛异常必须写进 state.error，并让 server 回 failed。

背景：graph._node 以前只往 trace 里塞一行，supervisor 看不到失败继续往下走，
最后产出一份"每天都空着"的行程，外部看到的是 empty_result——排查时根本不知道
是 intake 还是 planner 挂了。这组用例把"必须写回 error"钉死。
"""

from __future__ import annotations

import pytest

from app.agents.supervisor import supervisor_node
from app.graph import _node
from server import Run, _finish


# ------------------------------------------------------------ graph._node
def _boom(_state):
    raise RuntimeError("高德配额用尽")


def test_node_writes_error_and_agent():
    wrapped = _node(_boom)
    update = wrapped({"query": "成都 3 天"})

    assert update["error"] == "test_node_error 执行失败：高德配额用尽"
    assert update["error_agent"] == "test_node_error"
    assert any("[error]" in line for line in update["trace"])


def test_node_keeps_normal_output():
    def ok(_state):
        return {"trace": ["正常"]}

    wrapped = _node(ok)
    assert wrapped({}) == {"trace": ["正常"]}
    assert "error" not in wrapped({})


# ------------------------------------------------------------ supervisor
def test_supervisor_stops_on_error():
    state = {"intent": "plan", "error": "planner 执行失败：boom", "error_agent": "planner"}
    result = supervisor_node(state)

    assert result["next_agent"] == "__end__"
    assert "planner" in result["trace"][0]


def test_supervisor_ignores_empty_error():
    state = {"intent": "plan", "error": "", "requirements": None}
    assert supervisor_node(state)["next_agent"] == "intake"


# ------------------------------------------------------------ server._finish
@pytest.fixture
def run():
    item = Run("run-test", "thread-test", "plan", "成都 3 天")
    yield item
    from events import drop_sink

    drop_sink(item.run_id)


def test_finish_reports_node_error(run):
    _finish(run, {"intent": "plan", "error": "planner 执行失败：boom", "error_agent": "planner"})

    assert run.status == "failed"
    assert run.error_code == "node_error"
    assert "planner" in run.error

    events = run.sink.since(0)
    error_event = [e for e in events if e["type"] == "error"][0]
    assert error_event["agent"] == "planner"
    assert error_event["code"] == "node_error"
    assert events[-1]["type"] == "run.end"
    assert events[-1]["status"] == "failed"


def test_finish_prefers_draft_over_error(run):
    """有稿子就先交付：finalize 这类收尾节点的失败不该把整份行程判死。"""
    _finish(run, {"intent": "plan", "error": "finalize 执行失败：字体缺失", "draft": {"title": "成都 3 日"}})

    assert run.status == "completed"
    assert run.itinerary
