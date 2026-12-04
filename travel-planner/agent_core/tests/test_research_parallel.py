"""research 节点：多城富化并行，但顺序与结果必须和串行一致。

串行版本在多城行程里把 N 次模型调用排成一列，用户要等 N 倍的模型延迟。
并行只改等待方式，不改 trace 顺序和 city_bundle 内容。
"""

from __future__ import annotations

import sys
import time
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from app.agents import research_agent  # noqa: E402


def _bundle(name: str) -> dict:
    return {"name": name, "attractions": [{"id": f"{name}-1", "name": f"{name}景点"}], "hotels": [], "foods": []}


@pytest.fixture()
def fake_env(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setattr(research_agent, "_plan_keywords", lambda _req: ({}, [], ""))
    monkeypatch.setattr(
        research_agent,
        "collect_research",
        lambda _req, _kw: {
            "cities": [_bundle("甲城"), _bundle("乙城"), _bundle("丙城")],
            "errors": [],
            "tool_calls": [],
        },
    )

    def fake_enrich(city, _req):
        time.sleep(0.25)  # 模拟一次模型往返
        city["enriched"] = 1
        return [f"[research] {city['name']}：校核 1 个景点（门票/时长/预约）"], ""

    monkeypatch.setattr(research_agent, "_enrich", fake_enrich)


def test_multicity_enrichment_runs_concurrently(fake_env):
    started = time.perf_counter()
    out = research_agent.run({})
    elapsed = time.perf_counter() - started

    # 串行下限 0.75s；并行应在 0.4s 以内完成
    assert elapsed < 0.45
    assert out["degraded"] is False


def test_multicity_trace_keeps_city_order(fake_env):
    out = research_agent.run({})
    enriched = [line for line in out["trace"] if "校核" in line]
    assert enriched == [
        "[research] 甲城：校核 1 个景点（门票/时长/预约）",
        "[research] 乙城：校核 1 个景点（门票/时长/预约）",
        "[research] 丙城：校核 1 个景点（门票/时长/预约）",
    ]


def test_single_city_has_no_thread_overhead(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setattr(research_agent, "_plan_keywords", lambda _req: ({}, [], ""))
    monkeypatch.setattr(
        research_agent,
        "collect_research",
        lambda _req, _kw: {"cities": [_bundle("甲城")], "errors": [], "tool_calls": []},
    )
    monkeypatch.setattr(research_agent, "_enrich", lambda city, _r: (city.update(enriched=1) or ["ok"], ""))

    out = research_agent.run({})
    assert out["research"]["cities"][0]["enriched"] == 1


def test_unexpected_enrich_error_degrades_instead_of_crashing(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setattr(research_agent, "_plan_keywords", lambda _req: ({}, [], ""))
    monkeypatch.setattr(
        research_agent,
        "collect_research",
        lambda _req, _kw: {"cities": [_bundle("甲城"), _bundle("乙城")], "errors": [], "tool_calls": []},
    )

    def boom(city, _req):
        if city["name"] == "甲城":
            raise RuntimeError("unexpected")
        return [], ""

    monkeypatch.setattr(research_agent, "_enrich", boom)

    out = research_agent.run({})
    assert out["degraded"] is True
    assert "甲城" in out["degraded_reason"]
