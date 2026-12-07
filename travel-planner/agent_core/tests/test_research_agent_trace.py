from app.agents import research_agent


def test_research_agent_emits_collect_tool_trace(monkeypatch):
    monkeypatch.setattr(research_agent, "_plan_keywords", lambda requirements: ({}, []))
    monkeypatch.setattr(research_agent, "_enrich", lambda city, requirements: [])
    monkeypatch.setattr(
        research_agent,
        "collect_research",
        lambda requirements, keywords: {
            "cities": [{"name": "西安", "attractions": [{"id": "1"}]}],
            "errors": [],
        },
    )

    result = research_agent.run({"requirements": {"destinations": ["西安"]}})

    assert len(result["tool_calls"]) == 1
    tool = result["tool_calls"][0]
    assert tool["name"] == "research.collect"
    assert tool["status"] == "ok"
    assert tool["ms"] >= 0
    assert "西安" in tool["output"]


def test_research_agent_marks_collect_degraded_on_errors(monkeypatch):
    monkeypatch.setattr(research_agent, "_plan_keywords", lambda requirements: ({}, []))
    monkeypatch.setattr(research_agent, "_enrich", lambda city, requirements: [])
    monkeypatch.setattr(
        research_agent,
        "collect_research",
        lambda requirements, keywords: {"cities": [], "errors": ["高德超时"]},
    )

    result = research_agent.run({"requirements": {"destinations": ["西安"]}})

    tool = result["tool_calls"][0]
    assert tool["status"] == "degraded"
    assert "高德超时" in tool["reason"]
