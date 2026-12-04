"""返程日收着排：白天逛点超过 3 小时就不排，别和赶车冲突。"""

from __future__ import annotations

from app.agents import planner_agent as planner


def test_drops_sight_that_blows_the_budget():
    acts = [
        {"title": "苍山", "time": "09:30-13:30", "kind": "sight"},  # 4 小时
        {"title": "南门楼", "time": "14:00-14:30", "kind": "sight"},
    ]
    kept, dropped = planner._trim_return_day(acts)
    assert dropped == ["苍山"]
    assert [a["title"] for a in kept] == ["南门楼"]


def test_keeps_meals_untouched():
    acts = [
        {"title": "古城", "time": "09:00-11:00", "kind": "sight"},
        {"title": "午餐", "time": "12:00-12:45", "kind": "meal"},
        {"title": "三塔", "time": "13:00-16:00", "kind": "sight"},  # 累计 120+180>180
    ]
    kept, dropped = planner._trim_return_day(acts)
    assert dropped == ["三塔"]
    assert "午餐" in [a["title"] for a in kept]


def test_light_days_pass_through():
    acts = [
        {"title": "洱海公园", "time": "09:00-10:00", "kind": "sight"},
        {"title": "南门楼", "time": "10:30-11:00", "kind": "sight"},
    ]
    kept, dropped = planner._trim_return_day(acts)
    assert not dropped
    assert len(kept) == 2
