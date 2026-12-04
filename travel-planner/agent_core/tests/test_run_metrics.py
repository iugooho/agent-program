"""run 级度量：几步、几降级、几失败、调了几次工具、修订几轮。

以前 run.end 只有 status，前端和 Java 只能看到"成没成"。降级率、平均步数、
工具失败数这些数其实都从事件流里过了一遍，只是没人累计——白扔掉了。
这里钉住累计口径，避免以后有人改了事件字段名而度量静默归零。
"""

from __future__ import annotations

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from events import drop_sink, get_sink  # noqa: E402
from server import Run, _end  # noqa: E402


def test_run_metrics_accumulate_and_ride_run_end():
    run = Run("run-metrics", "thread-metrics", "plan", "成都 3 天")
    try:
        run.observe("agent.result", "intake", {"status": "ok", "ms": 120})
        run.observe("agent.result", "research", {"status": "degraded", "ms": 800, "reason": "高德超时"})
        run.observe("tool.result", "search_hotels", {"status": "error", "ms": 30})
        run.state = {"revisions": 1}

        _end(run, "completed")

        events = get_sink("run-metrics").since(0)
    finally:
        drop_sink("run-metrics")

    end = [event for event in events if event["type"] == "run.end"][-1]
    metrics = end["metrics"]

    assert end["status"] == "completed"
    assert (metrics["steps"], metrics["ok"], metrics["degraded"], metrics["error"]) == (2, 1, 1, 0)
    assert metrics["agent_ms"] == 920
    assert (metrics["tool_calls"], metrics["tool_errors"]) == (1, 1)
    assert metrics["stages"] == ["intake", "research"]
    assert metrics["revisions"] == 1


def test_observe_ignores_unknown_event_types():
    run = Run("run-metrics-2", "thread-metrics-2", "plan", "成都 3 天")
    try:
        run.observe("step.start", "planner", {})
        assert run.metrics["steps"] == 0
        assert run.metrics["stages"] == []
    finally:
        drop_sink("run-metrics-2")
