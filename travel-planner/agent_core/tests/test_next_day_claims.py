"""提示里的"明天去 X"要和后面几天实际排的对得上。

模型写 tips 按计划写，成排时那个点被片区/开放时间剔掉了；
摘要和提示里还留着"明天去双廊"，质检就会判"说了没做"。
"""

from __future__ import annotations

from app.agents.planner_agent import _drop_false_next_claims


def _day(no: int, notes: str, titles: list[str]) -> dict:
    return {
        "day": no,
        "notes": notes,
        "activities": [{"kind": "attraction", "title": t} for t in titles],
    }


def test_drops_claim_when_next_days_have_nothing() -> None:
    days = [
        _day(3, "今晚住喜洲镇，因为明天从这一片出发去双廊更顺。湖边风大，记得带外套。", ["喜洲古镇"]),
        _day(4, "返程日，留足去机场的时间。", []),
    ]
    _drop_false_next_claims(days)
    assert "双廊" not in days[0]["notes"]
    assert "带外套" in days[0]["notes"]


def test_keeps_claim_when_next_day_really_goes_there() -> None:
    days = [
        _day(3, "明天去双廊古镇，早点出发。", ["喜洲古镇"]),
        _day(4, "双廊环湖。", ["双廊古镇"]),
    ]
    _drop_false_next_claims(days)
    assert "双廊" in days[0]["notes"]


def test_keeps_unrelated_sentence_without_next_day_words() -> None:
    days = [_day(1, "古城慢走，傍晚登楼看落日。", ["大理古城"]), _day(2, "", [])]
    _drop_false_next_claims(days)
    assert days[0]["notes"] == "古城慢走，傍晚登楼看落日。"
