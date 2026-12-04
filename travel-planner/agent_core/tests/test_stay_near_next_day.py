"""住宿要贴着"次日先玩的地方"，但同一片区连住，不天天搬行李。

原来的 `_resolve_hotel` 按城市只选一次（`cache[city_name]`），四晚全钉在古城。
用户的原话是"住宿最好与第二天游玩地较近"，所以改成按夜晚决策：
次日锚点在 8 km 内就接着住，超过就换到次日附近那家。
"""

from __future__ import annotations

from app.agents.planner_agent import STAY_SAME_KM, _next_play_anchor, _pick_stay

DALI_CENTER = (100.1637, 25.6930)  # 古城
XIZHOU = (100.1350, 25.8560)  # 喜洲，距古城约 18 km
SHUANG = (100.1890, 25.9080)  # 双廊
SANTA = (100.1550, 25.7150)  # 三塔，距古城约 3 km


def _hotel(name: str, point: tuple[float, float], rating: float = 4.6, price: float = 400) -> dict:
    return {
        "id": name,
        "name": name,
        "location": point,
        "address": f"{name}地址",
        "rating": rating,
        "nightly_price": price,
        "city": "大理",
    }


CITY = {
    "name": "大理",
    "hotels": [
        _hotel("古城解花隅客栈", DALI_CENTER, 4.8, 420),
        _hotel("喜洲田园客栈", XIZHOU, 4.5, 360),
        _hotel("双廊海景客栈", SHUANG, 4.6, 480),
    ],
}

REQ = {"travel_type": "自由行", "people": 2}


def _prev(name: str, point: tuple[float, float]) -> dict:
    return {"name": name, "location": point, "price": 420, "poi_id": name}


def test_switch_to_next_day_area_when_it_is_far() -> None:
    """次日去喜洲（18 km），今晚就该挪到喜洲，别第二天早上从古城穿一趟。"""
    stay = _pick_stay(
        REQ, CITY, {}, {}, {}, {},
        prev_stay=_prev("古城解花隅客栈", DALI_CENTER),
        anchor={"point": XIZHOU, "name": "喜洲古镇"},
        night_key="大理|2",
    )
    assert stay["name"] == "喜洲田园客栈"


def test_keep_the_same_hotel_when_next_day_is_nearby() -> None:
    """次日就在三塔（3 km），为三公里搬一次行李不值得。"""
    stay = _pick_stay(
        REQ, CITY, {}, {}, {}, {},
        prev_stay=_prev("古城解花隅客栈", DALI_CENTER),
        anchor={"point": SANTA, "name": "崇圣寺三塔"},
        night_key="大理|1",
    )
    assert stay["name"] == "古城解花隅客栈"


def test_same_area_threshold_is_eight_km() -> None:
    assert STAY_SAME_KM == 8.0


def test_first_night_uses_next_day_anchor_too() -> None:
    """第一晚没有"上一晚"，也要按次日锚点选，而不是默认老城。"""
    stay = _pick_stay(
        REQ, CITY, {}, {}, {}, {},
        prev_stay=None,
        anchor={"point": SHUANG, "name": "双廊古镇"},
        night_key="大理|1",
    )
    assert stay["name"] == "双廊海景客栈"


def test_cross_city_next_day_is_not_used_as_anchor() -> None:
    """次日已经换城市：当晚还在这座城玩完，不能按下一座城的点搬家。"""
    day_plan = [
        {"day": 1, "city": "大理", "date": "2026-12-04"},
        {"day": 2, "city": "丽江", "date": "2026-12-05"},
    ]
    assert _next_play_anchor(day_plan, [], {}, 0, "大理") is None


def test_next_anchor_reads_next_day_morning_first() -> None:
    day_plan = [
        {"day": 1, "city": "大理", "date": "2026-12-04"},
        {"day": 2, "city": "大理", "date": "2026-12-05"},
    ]
    assignment = [{"day": 2, "city": "大理", "morning": ["xizhou"], "afternoon": ["erhai"]}]
    attrs = {
        "xizhou": {"id": "xizhou", "name": "喜洲古镇", "location": XIZHOU},
        "erhai": {"id": "erhai", "name": "洱海生态廊道", "location": SANTA},
    }
    anchor = _next_play_anchor(day_plan, assignment, attrs, 0, "大理")
    assert anchor and anchor["name"] == "喜洲古镇"


# ---------------------------------------------------------------- 摘要与质检对账
def _days_with(hotels: list[str]) -> list[dict]:
    return [
        {"day": i + 1, "hotel": {"name": name, "address": "", "city": "大理"} if name else None}
        for i, name in enumerate(hotels)
    ]


def test_summary_drops_unified_stay_claim_when_switching() -> None:
    """真换过宿，"三晚统一住古城、避免搬行李"就是假话，必须删。"""
    from app.agents.planner_agent import _sanitize_summary

    days = _days_with(["古城解花隅客栈", "古城解花隅客栈", "喜洲田园客栈"])
    text = _sanitize_summary("三晚统一住古城解花隅，避免搬行李，节奏轻松。", days)
    assert "统一住" not in text
    assert "节奏轻松" in text


def test_summary_keeps_unified_claim_when_really_one_hotel() -> None:
    from app.agents.planner_agent import _sanitize_summary

    days = _days_with(["古城解花隅客栈", "古城解花隅客栈", "古城解花隅客栈"])
    text = _sanitize_summary("三晚统一住古城解花隅，避免搬行李。", days)
    assert "统一住" in text


def test_return_day_single_meal_is_not_a_p0() -> None:
    """返程日只留一条按班次解决的简餐，不该被判"餐饮安排不足"。"""
    from app.agents.critic_agent import rule_issues

    draft = {
        "requirements": {"pace": "轻松"},
        "days": [
            {
                "day": 1,
                "activities": [{"period": "上午", "time": "09:00-11:00", "title": "古城"}],
                "meals": [{"slot": "午餐"}, {"slot": "晚餐"}],
                "hotel": {"name": "某客栈"},
            },
            {
                "day": 2,
                "activities": [],
                "meals": [{"slot": "午餐", "name": "机场简餐（按班次）"}],
                "hotel": None,
            },
        ],
    }
    issues = rule_issues(draft)
    assert not [i for i in issues if i["field"] == "meal"]
