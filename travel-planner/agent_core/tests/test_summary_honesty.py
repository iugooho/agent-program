"""summary 不能撒谎：文案说"避开"的地方，行程里不能排上。"""

from __future__ import annotations

from app.agents import planner_agent as planner


def _days(titles: list[str]) -> list[dict]:
    return [{"activities": [{"title": t, "kind": "sight"} for t in titles]}]


def test_drops_the_whole_avoid_clause_when_all_points_are_actually_visited():
    days = _days(["双廊古镇", "理想邦", "大理古城"])
    out = planner._sanitize_summary("以古城为住宿基地，全程避开双廊、理想邦等网红打卡点；节奏轻松。", days)
    assert "避开双廊" not in out
    assert "节奏轻松" in out


def test_keeps_points_that_really_were_skipped():
    days = _days(["喜洲古镇", "挖色镇"])
    out = planner._sanitize_summary("尽量避开双廊、理想邦，改走村落与湖岸。", days)
    assert "双廊" in out
    assert "喜洲" not in out


def test_partial_conflict_keeps_the_other_names():
    days = _days(["双廊古镇"])
    out = planner._sanitize_summary("避开双廊、小普陀。", days)
    assert "双廊" not in out
    assert "小普陀" in out


def test_untouched_when_no_avoid_claim():
    days = _days(["大理古城"])
    text = "全程以古城为基地，节奏轻松。"
    assert planner._sanitize_summary(text, days) == text


def test_drops_stay_change_claim_when_hotel_never_changed():
    """文案写"第三晚起换宿双廊海东"，四晚却都住古城解花隅——这种矛盾最难被发现。"""
    days = [
        {"activities": [{"title": "大理古城", "kind": "sight"}], "hotel": {"name": "大理古城解花隅精品客栈", "address": "人民路下段397号", "city": "大理"}},
        {"activities": [{"title": "喜洲古镇", "kind": "sight"}], "hotel": {"name": "大理古城解花隅精品客栈", "address": "人民路下段397号", "city": "大理"}},
    ]
    out = planner._sanitize_summary("前两天住古城，第三晚起换宿双廊海东，节奏轻松。", days)
    assert "换宿" not in out
    assert "节奏轻松" in out


def test_keeps_stay_change_claim_when_hotel_matches():
    days = [
        {"activities": [{"title": "双廊古镇", "kind": "sight"}], "hotel": {"name": "大理双廊海景客栈", "address": "双廊镇", "city": "大理"}},
    ]
    out = planner._sanitize_summary("住双廊海景客栈，清早看湖。", days)
    assert "双廊海景客栈" in out
