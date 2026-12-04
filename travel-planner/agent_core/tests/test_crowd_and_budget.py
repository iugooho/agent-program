"""两块口径问题：谁在算「热门」，钱是不是全队合计。

1. 用户说「避开人多的网红点」，候选里却照样把最高分的热门大景区排在第一位——
   质检一看就说「崇圣寺三塔与你避开网红点的诉求自相矛盾」。
2. 质检说「简餐按 120 元/人计，偏高」——其实 120 是 2 人的小计，人均 60。
   口径没写清，模型只能瞎猜。
"""

from __future__ import annotations

from app.agents.common import digest
from app.agents.planner_agent import _avoid_crowd, _is_crowded, build_candidates


def _poi(pid: str, name: str, score: float, rating: float) -> dict:
    return {
        "id": pid,
        "name": name,
        "score": score,
        "rating": rating,
        "type": "风景名胜;旅游景点",
        "location": (100.16, 25.69),
    }


def test_avoid_crowd_detects_user_wording() -> None:
    assert _avoid_crowd({"taboos": ["避开人多的网红点"]})
    assert _avoid_crowd({"notes": "想清静一点，不要排队"})
    assert not _avoid_crowd({"taboos": ["不吃辣"]})


def test_high_rating_counts_as_crowded() -> None:
    assert _is_crowded({"rating": 4.7})
    assert not _is_crowded({"rating": 4.1})
    assert not _is_crowded({})


def _candidates(taboos: list[str]) -> list[dict]:
    research = {
        "cities": [
            {
                "name": "大理",
                "center": (100.16, 25.69),
                "attractions": [
                    _poi("hot", "崇圣寺三塔文化旅游区", 90.0, 4.8),
                    _poi("quiet", "寂照庵", 84.0, 4.2),
                ],
                "hotels": [],
                "foods": [],
            }
        ]
    }
    return build_candidates({"taboos": taboos, "people": 2}, research)["cities"]["大理"]["attractions"]


def test_crowded_spot_is_pushed_down_when_asked_to_avoid() -> None:
    names = [a["name"] for a in _candidates(["避开人多的网红点"])]
    assert names[0] == "寂照庵"


def test_crowded_spot_keeps_first_place_otherwise() -> None:
    names = [a["name"] for a in _candidates(["不吃辣"])]
    assert names[0] == "崇圣寺三塔文化旅游区"


def test_crowded_spot_is_flagged_not_dropped() -> None:
    attrs = _candidates(["避开人多的网红点"])
    hot = next(a for a in attrs if a["name"] == "崇圣寺三塔文化旅游区")
    assert hot["crowd_warning"]
    quiet = next(a for a in attrs if a["name"] == "寂照庵")
    assert not quiet["crowd_warning"]


def test_digest_states_money_basis() -> None:
    draft = {
        "requirements": {"people": 2},
        "days": [
            {
                "day": 1,
                "activities": [{"time": "09:00-11:00", "title": "喜洲古镇", "cost": 60.0}],
                "meals": [
                    {"slot": "午餐", "name": "简餐", "unit_cost": 60.0, "avg_cost": 120.0},
                ],
                "hotel": {"name": "某客栈"},
            }
        ],
    }
    out = digest(draft)
    assert out["party"]["people"] == 2
    assert "全队合计" in out["party"]["note"]
    meal = out["days"][0]["meals"][0]
    assert meal["人均"] == 60.0
    assert meal["小计"] == 120.0


def test_digest_marks_last_day_without_hotel() -> None:
    draft = {
        "requirements": {"people": 2},
        "days": [
            {"day": 1, "activities": [], "meals": [], "hotel": {"name": "某客栈"}},
            {"day": 2, "activities": [], "meals": [], "hotel": None},
        ],
    }
    out = digest(draft)
    assert out["days"][1]["hotel"] == "返程日不住宿"
