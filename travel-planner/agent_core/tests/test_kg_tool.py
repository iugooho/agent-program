"""知识库查询：Python 侧只是"描述要查什么"，真正查询在 Java 的 kg-query。

这里锁住三件事：
1. 参数清洗——空串/None 不往上游传，避免拼出一堆 `= ''` 的过滤条件；
2. 弱依赖——未启用或上游不可用时返回 None，调用方降级而不是抛；
3. research 接入——命中写进 city_bundle 和 trace，失败只记一行、不带崩节点。
"""

from __future__ import annotations

import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from app.agents import research_agent  # noqa: E402
from app.tools import kg  # noqa: E402


@pytest.fixture()
def captured(monkeypatch: pytest.MonkeyPatch) -> dict:
    box: dict = {}

    def fake_call(name, args, timeout=20.0):
        box["name"] = name
        box["args"] = args
        return {"action": args.get("action"), "items": [], "total": 0}

    monkeypatch.setattr(kg.java_bridge, "call_tool", fake_call)
    return box


def test_search_drops_empty_filters(captured):
    kg.search("洱海", city="大理", type=None, province="")
    assert captured["name"] == "kg-query"
    assert captured["args"] == {"action": "search", "q": "洱海", "city": "大理", "limit": 8}


def test_neighbors_passes_keys(captured):
    kg.neighbors(["poi:B0L2CSGNDX"], limit=5)
    assert captured["args"] == {"action": "neighbors", "keys": ["poi:B0L2CSGNDX"], "limit": 5}


def test_stats_has_no_extra_args(captured):
    kg.stats()
    assert captured["args"] == {"action": "stats"}


def test_unavailable_bridge_returns_none(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.delenv("APP_AGENT_INTERNAL_TOKEN", raising=False)
    assert kg.available() is False
    assert kg.search("洱海") is None


def test_digest_joins_unique_names():
    payload = {"items": [{"name": "洱海"}, {"name": "苍山"}, {"name": "洱海"}]}
    assert kg.digest(payload) == "洱海、苍山"
    assert kg.digest(None) == ""


def test_research_writes_knowledge_into_city(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setattr(kg, "available", lambda: True)
    monkeypatch.setattr(
        kg,
        "search",
        lambda *a, **kw: {
            "total": 3,
            "items": [
                {"nodeKey": "sight:云南:崇圣寺三塔", "name": "崇圣寺三塔", "type": "景点", "description": "x" * 400},
                {"nodeKey": "poi:1", "name": "洱海", "type": "景点", "description": ""},
            ],
        },
    )
    monkeypatch.setattr(research_agent, "_plan_keywords", lambda _req: ({}, [], ""))
    monkeypatch.setattr(
        research_agent,
        "collect_research",
        lambda _req, _kw: {"cities": [{"name": "大理", "attractions": [], "hotels": [], "foods": []}], "errors": [], "tool_calls": []},
    )
    monkeypatch.setattr(research_agent, "_enrich", lambda city, _r: ([], ""))

    out = research_agent.run({})
    city = out["research"]["cities"][0]
    assert [item["name"] for item in city["knowledge"]] == ["崇圣寺三塔", "洱海"]
    # 进 checkpoint 前裁短，避免一条长描述把状态撑大
    assert len(city["knowledge"][0]["description"]) == 160
    assert any("知识库命中" in line for line in out["trace"])
    assert any("知识库覆盖 1/1 城" in line for line in out["trace"])


def test_research_survives_knowledge_failure(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setattr(kg, "available", lambda: True)

    def boom(*_a, **_kw):
        raise RuntimeError("kg down")

    monkeypatch.setattr(kg, "search", boom)
    monkeypatch.setattr(research_agent, "_plan_keywords", lambda _req: ({}, [], ""))
    monkeypatch.setattr(
        research_agent,
        "collect_research",
        lambda _req, _kw: {"cities": [{"name": "大理", "attractions": [], "hotels": [], "foods": []}], "errors": [], "tool_calls": []},
    )
    monkeypatch.setattr(research_agent, "_enrich", lambda city, _r: ([], ""))

    out = research_agent.run({})
    assert out["research"]["cities"][0]["knowledge"] == []
    assert any("知识库查询异常" in line for line in out["trace"])
    # 知识库只是增强，不该让整条 research 判为降级
    assert out["degraded"] is False
