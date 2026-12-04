"""澄清：答案归一化、interrupt 挂起与原地恢复。"""

from __future__ import annotations

from types import SimpleNamespace

from langgraph.checkpoint.memory import InMemorySaver
from langgraph.graph import END, START, StateGraph
from langgraph.types import Command

from app.agents import clarify_agent
from app.engine import TripPlannerEngine
from app.state import TripState


def _mini_graph():
    graph = StateGraph(TripState)
    graph.add_node("clarify", clarify_agent.run)
    graph.add_edge(START, "clarify")
    graph.add_edge("clarify", END)
    return graph.compile(checkpointer=InMemorySaver())


def test_with_unit_adds_missing_units():
    assert clarify_agent._with_unit("people", "2") == "2 人"
    assert clarify_agent._with_unit("people", "2 人") == "2 人"
    assert clarify_agent._with_unit("days", "3") == "3 天"
    assert clarify_agent._with_unit("origin", "成都") == "从成都 出发"
    assert clarify_agent._with_unit("origin", "从成都出发") == "从成都出发"
    assert clarify_agent._with_unit("budget", "8000") == "预算 8000"
    assert clarify_agent._with_unit("unknown", "原样") == "原样"


def test_normalize_answers_maps_fields():
    fields, text = clarify_agent.normalize_answers(
        [{"field": "people", "value": "2"}, {"field": "days", "answer": "3"}], []
    )
    assert fields == {"people": "2", "days": "3"}
    assert text == "2 人；3 天"


def test_normalize_answers_fills_optional_defaults():
    questions = [
        {"field": "origin", "optional": True},
        {"field": "budget", "optional": True},
        {"field": "people", "optional": False},
    ]
    fields, text = clarify_agent.normalize_answers([{"field": "people", "value": "3"}], questions)
    assert fields["budget"] == "不限"
    assert "预算不限" in text
    assert "出发" in text  # origin 默认按当前城市补上


def test_interrupt_suspends_then_resumes_in_place():
    graph = _mini_graph()
    config = {"configurable": {"thread_id": "clarify-t1"}}

    first = graph.invoke({"query": "想去云南", "missing_info": ["人数", "天数"]}, config)
    interrupts = first.get("__interrupt__")
    assert interrupts, "缺信息时图必须挂起，而不是直接结束"
    assert interrupts[0].value["missing"] == ["人数", "天数"]

    second = graph.invoke(Command(resume={"fields": {"people": "2"}, "text": "2 人；3 天"}), config)
    assert second["query"] == "想去云南；2 人；3 天"
    assert second["missing_info"] == []
    # 清掉 requirements 让 supervisor 重新走 intake（这次带着补充信息）
    assert second["requirements"] is None
    assert second["clarify_round"] == 1


def test_second_round_increments():
    graph = _mini_graph()
    config = {"configurable": {"thread_id": "clarify-t2"}}
    graph.invoke({"query": "去云南", "missing_info": ["预算"]}, config)
    out = graph.invoke(Command(resume={"text": "预算 8000"}), config)
    assert out["clarify_round"] == 1


class _FakeGraph:
    """只回一个 interrupt chunk，用来验证 engine 能把挂起翻译成 state。"""

    def __init__(self, payload: dict) -> None:
        self.payload = payload

    def stream(self, payload, config, stream_mode):
        yield {"__interrupt__": (SimpleNamespace(value=self.payload),)}

    def get_state(self, config):
        return SimpleNamespace(values={"intent": "plan", "query": "去云南"})


def test_engine_marks_interrupted_state():
    engine = TripPlannerEngine.__new__(TripPlannerEngine)  # 跳过 __init__ 的建图
    engine.graph = _FakeGraph({"missing": ["人数"], "round": 1})
    engine.thread_id = "t"
    engine.echo = False
    engine.on_event = None
    engine.console = SimpleNamespace(print=lambda *a, **k: None)

    state = engine._run({"query": "去云南", "intent": "plan"})
    assert state["interrupted"] is True
    assert state["pending"][0]["missing"] == ["人数"]
