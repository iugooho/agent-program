"""长期记忆：合并规则、学习口径、增删查。

这里最要紧的一条业务规则：**这一轮说过的，别拿旧记忆去盖**。
用户上次说"轻松"，这次说"特种兵"，如果记忆反过来覆盖了本轮，行程就排反了。
"""

from __future__ import annotations

import pytest

from app import memory


@pytest.fixture(autouse=True)
def _memory_mode(monkeypatch):
    monkeypatch.setattr(memory, "get_pool", lambda: None)
    monkeypatch.setattr(memory, "execute", lambda sql, params=(): None)
    memory._MEM.clear()
    yield
    memory._MEM.clear()


def _req(**over) -> dict:
    base = {
        "dietary": [],
        "taboos": [],
        "interests": [],
        "pace": "适中",
        "travel_type": "自由行",
        "hotel_preference": "交通便利、性价比",
        "notes": "",
        "budget": None,
        "people": 2,
        "days": 3,
    }
    base.update(over)
    return base


def test_save_load_forget():
    memory.save("u1", "dietary", "不吃辣")
    memory.save("u1", "dietary", "不吃辣")  # 同一条累加权重，不重复
    items = memory.load("u1")
    assert len(items) == 1
    assert items[0]["weight"] == 2

    assert memory.forget("u1", "dietary") == 1
    assert memory.load("u1") == []


def test_unknown_kind_rejected():
    memory.save("u1", "随便", "什么")
    assert memory.load("u1") == []


def test_learn_from_requirements():
    learned = memory.learn(
        "u1",
        "t1",
        _req(dietary=["不吃辣"], taboos=["不购物"], pace="轻松", travel_type="亲子",
             hotel_preference="近景区", interests=["博物馆"], budget=9000, people=3, days=3),
    )
    kinds = {i["kind"] for i in memory.load("u1")}
    assert {"dietary", "taboo", "interest", "pace", "travel_type", "hotel", "budget_habit"} <= kinds
    assert any("不吃辣" in line for line in learned)


def test_learn_skips_default_hotel_and_neutral_pace():
    memory.learn("u1", "t1", _req())
    values = [i["value"] for i in memory.load("u1")]
    assert "交通便利、性价比" not in values
    assert "适中" not in values


def test_merge_fills_only_when_not_stated():
    memories = [
        {"kind": "pace", "value": "轻松"},
        {"kind": "hotel", "value": "近景区"},
    ]
    # 本轮说"特种兵"：节奏听本轮的，住宿仍可沿用
    req, used = memory.merge(_req(), memories, query="这次想特种兵一点，节奏紧凑")
    assert req["pace"] == "适中"  # 本轮已明说，记忆不动它（由 intake 自己解析成紧凑）
    assert req["hotel_preference"] == "近景区"
    assert any("住宿偏好沿用" in u for u in used)


def test_merge_pace_when_user_silent():
    req, used = memory.merge(_req(), [{"kind": "pace", "value": "轻松"}], query="成都去西安 3 天")
    assert req["pace"] == "轻松"
    assert used


def test_merge_dietary_appends_and_dedups():
    req, _ = memory.merge(
        _req(dietary=["不吃辣"]),
        [{"kind": "dietary", "value": "不吃辣"}, {"kind": "dietary", "value": "素食"}],
        query="成都去西安",
    )
    assert req["dietary"] == ["不吃辣", "素食"]


def test_merge_budget_habit_goes_to_notes_only():
    req, used = memory.merge(
        _req(), [{"kind": "budget_habit", "value": "人均每天约 500 元"}], query="去西安"
    )
    assert req["budget"] is None, "历史消费只能当参考，不能替这一趟定预算"
    assert "人均每天约 500 元" in req["notes"]
    assert used


def test_render_groups_by_kind():
    text = memory.render(
        [{"kind": "dietary", "value": "不吃辣"}, {"kind": "pace", "value": "轻松"}]
    )
    assert "忌口：不吃辣" in text and "节奏：轻松" in text


def test_render_empty():
    assert memory.render([]) == ""
