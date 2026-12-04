"""知识库问答：问"某地有什么景点"要直接查图谱作答，而不是进规划追问天数。

两条断言线：
1. 路由——纯地名清单问句进 ask，带天数/预算/酒店的仍走规划；
2. 作答——QA 把图谱条目写进 prompt，且省/市这类"归属中心"节点不会混进景点清单。
"""

from __future__ import annotations

import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from app.agents import qa_agent  # noqa: E402
from app.engine import looks_like_place_lookup  # noqa: E402
from app.tools import kg  # noqa: E402


@pytest.mark.parametrize(
    "text",
    [
        "北京有什么景点",
        "云南有哪些地方值得去",
        "大理有什么好玩的地方",
        "西安必去的地方",
    ],
)
def test_place_lookup_goes_to_qa(text):
    assert looks_like_place_lookup(text) is True


@pytest.mark.parametrize(
    "text",
    [
        "北京3天有什么景点",          # 带天数 → 规划
        "帮我规划北京行程",
        "北京有什么酒店推荐",          # 带住宿 → 规划
        "预算5000去北京有什么景点",
        "北京有什么景点，2个人",
        "你好",
        "随便聊聊",
    ],
)
def test_planning_phrases_stay_in_planning(text):
    assert looks_like_place_lookup(text) is False


def test_knowledge_prefetch_fills_prompt(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setattr(kg, "available", lambda: True)
    monkeypatch.setattr(
        kg,
        "search",
        lambda *a, **kw: {
            "total": 3,
            "items": [
                {"nodeKey": "prov:北京", "name": "北京市", "type": "地点", "province": "北京", "degree": 60},
                {"nodeKey": "sight:北京:故宫", "name": "故宫博物院", "type": "景点", "province": "北京", "city": "北京"},
                {"nodeKey": "sight:北京:八达岭", "name": "八达岭—慕田峪长城旅游区", "type": "景点", "province": "北京", "city": "北京"},
            ],
        },
    )

    captured: dict = {}

    def fake_chat(system, prompt, **kw):
        captured["prompt"] = prompt
        return "北京有故宫、长城等。"

    monkeypatch.setattr(qa_agent, "chat_text", fake_chat)

    out = qa_agent.run({"query": "北京有什么景点"})

    assert "知识库条目" in captured["prompt"]
    assert "故宫博物院" in captured["prompt"]
    assert "北京市" not in captured["prompt"]  # 省/市归属节点被过滤
    assert any("知识库命中 2 条" in line for line in out["trace"])
    assert out["answer"]


def test_knowledge_failure_falls_back(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setattr(kg, "available", lambda: True)

    def boom(*_a, **_kw):
        raise RuntimeError("kg down")

    monkeypatch.setattr(kg, "search", boom)
    monkeypatch.setattr(qa_agent, "chat_text", lambda system, prompt, **kw: "通用回答")

    out = qa_agent.run({"query": "北京有什么景点"})

    assert out["answer"] == "通用回答"
    assert any("知识库查询异常" in line for line in out["trace"])


def test_knowledge_disabled_keeps_answering(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setattr(kg, "available", lambda: False)
    monkeypatch.setattr(qa_agent, "chat_text", lambda system, prompt, **kw: "通用回答")

    out = qa_agent.run({"query": "北京有什么景点"})
    assert out["answer"] == "通用回答"
    assert not any("知识库" in line for line in out["trace"])
