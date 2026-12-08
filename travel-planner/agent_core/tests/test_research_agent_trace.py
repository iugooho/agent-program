"""research 节点的工具轨迹与降级汇总。

契约演进：采集层 gather.collect_research 已把各子工具（geocode_place /
search_attractions / search_hotels / get_city_weather …）的调用明细汇总进返回值
的 tool_calls；research_agent.run 不再合成顶层 research.collect 调用，只负责原样
透传 tool_calls、追加知识库伪调用，并按 errors 与各阶段原因汇总节点级
degraded / degraded_reason。下面用例按当前契约校验。
"""

from app.agents import research_agent


def _collect_result(tool_calls, errors=None):
    return {
        "cities": [{"name": "西安", "attractions": [{"id": "1"}]}],
        "errors": errors or [],
        "tool_calls": tool_calls,
    }


def _stub_collaborators(monkeypatch, collect_result):
    # _plan_keywords 现在返回 (关键词, 规划轨迹, 降级原因) 三元组
    monkeypatch.setattr(research_agent, "_plan_keywords", lambda requirements: ({}, [], ""))
    # _enrich 现在返回 (校核轨迹, 降级原因) 二元组
    monkeypatch.setattr(research_agent, "_enrich", lambda city, requirements: ([], ""))
    # 知识库本地图谱查询/回填与"采集轨迹透传"无关，固定为空，避免依赖数据文件
    monkeypatch.setattr(research_agent, "_query_knowledge", lambda city_name: ([], []))
    monkeypatch.setattr(research_agent, "_fill_from_knowledge", lambda city: "")
    monkeypatch.setattr(
        research_agent,
        "collect_research",
        lambda requirements, keywords: collect_result,
    )


def test_research_agent_emits_collect_tool_trace(monkeypatch):
    collect_call = {
        "name": "search_attractions",
        "round": 1,
        "status": "ok",
        "ms": 12,
        "reason": "",
        "output": "西安 景点 1 个",
    }
    _stub_collaborators(monkeypatch, _collect_result([collect_call]))

    result = research_agent.run({"requirements": {"destinations": ["西安"]}})

    # 采集层汇总的工具调用被原样透传给 engine 补发 tool.result
    assert result["tool_calls"] == [collect_call]
    assert result["degraded"] is False
    assert result["degraded_reason"] == ""
    assert result["research"]["cities"][0]["name"] == "西安"


def test_research_agent_marks_collect_degraded_on_errors(monkeypatch):
    degraded_call = {
        "name": "search_attractions",
        "round": 1,
        "status": "degraded",
        "ms": 300,
        "reason": "高德超时",
    }
    _stub_collaborators(
        monkeypatch,
        _collect_result([degraded_call], errors=["西安: 高德超时"]),
    )

    result = research_agent.run({"requirements": {"destinations": ["西安"]}})

    # 采集层的降级调用原样透传，原因不丢
    tool = result["tool_calls"][0]
    assert tool["status"] == "degraded"
    assert "高德超时" in tool["reason"]
    # 节点级降级标记与原因汇总（errors 非空即降级）
    assert result["degraded"] is True
    assert "数据源不完整" in result["degraded_reason"]
