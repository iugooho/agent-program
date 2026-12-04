"""餐饮必须出现在当天的时间轴上。

原先 `meals` 只挂在 `day.meals` 上，`activities` 里没有它。质检读行程看到的是
「10:21 结束，16:22 才开始」，于是判定「空档近 3.5 小时」；用户读到的则是
「中午没饭吃，餐厅也没定」。两件事其实是同一个：饭没有落进时间轴。
"""

from __future__ import annotations

from app.agents.planner_agent import _span, _splice_meals


def _act(period: str, time: str, title: str = "某景点") -> dict:
    return {"period": period, "time": time, "title": title, "date": "2026-12-01", "city": "大理"}


def _meals() -> list[dict]:
    return [
        {"slot": "午餐", "name": "喜洲破酥粑粑", "avg_cost": 120.0, "why": "就近", "poi_id": "f1"},
        {"slot": "晚餐", "name": "古城酸辣鱼", "avg_cost": 200.0, "why": "就近", "poi_id": "f2"},
    ]


def test_span_parses_clock_range() -> None:
    assert _span("09:00-10:20") == (540, 620)
    assert _span("") is None
    assert _span("全天") is None


def test_lunch_fills_the_gap_after_morning() -> None:
    acts = [_act("上午", "09:00-10:21"), _act("下午", "16:22-18:22")]
    out, meals = _splice_meals(acts, _meals())
    lunch = [a for a in out if a.get("kind") == "meal" and a.get("period") == "午餐"][0]
    assert lunch["time"] == "12:00-12:45"
    # 插在上午之后、下午之前
    assert [a["period"] for a in out] == ["上午", "午餐", "下午", "晚餐"]
    assert meals[0]["time"] == "12:00-12:45"


def test_lunch_starts_right_after_morning_when_it_runs_late() -> None:
    acts = [_act("上午", "09:00-12:40"), _act("下午", "14:30-16:00")]
    out, _ = _splice_meals(acts, _meals())
    lunch = [a for a in out if a.get("period") == "午餐"][0]
    # 上个活动 12:40 结束，留 10 分钟走到餐厅
    assert lunch["time"] == "12:50-13:35"


def test_meal_never_overlaps_the_next_activity() -> None:
    acts = [_act("上午", "09:00-12:50"), _act("下午", "13:10-15:00")]
    out, _ = _splice_meals(acts, _meals())
    # 只剩 10 分钟，塞不下就不插——宁可饭只留在 meals 里，也不要挤出一条重叠的活动
    assert not [a for a in out if a.get("period") == "午餐"]


def test_meal_shrinks_to_fit_the_gap() -> None:
    acts = [_act("上午", "09:00-12:50"), _act("下午", "13:40-15:00")]
    out, _ = _splice_meals(acts, _meals())
    lunch = [a for a in out if a.get("period") == "午餐"][0]
    assert lunch["time"] == "13:00-13:40"  # 45 压到 40，正好接上下午


def test_dinner_goes_before_evening_activity() -> None:
    acts = [_act("下午", "14:00-16:00"), _act("晚上", "19:30-21:00", "古城夜游")]
    out, _ = _splice_meals(acts, _meals())
    dinner = [a for a in out if a.get("period") == "晚餐"][0]
    assert dinner["time"] == "18:30-19:30"
    assert [a["period"] for a in out] == ["午餐", "下午", "晚餐", "晚上"]


def test_dinner_appends_when_no_evening_activity() -> None:
    acts = [_act("上午", "09:00-11:00"), _act("下午", "14:00-16:00")]
    out, _ = _splice_meals(acts, _meals())
    assert out[-1]["period"] == "晚餐"


def test_meal_does_not_double_count_money() -> None:
    out, _ = _splice_meals([_act("上午", "09:00-10:00")], _meals())
    assert all(a["cost"] == 0.0 for a in out if a.get("kind") == "meal")


def test_empty_inputs_are_untouched() -> None:
    acts = [_act("上午", "09:00-10:00")]
    assert _splice_meals(acts, []) == (acts, [])
    assert _splice_meals([], _meals()) == ([], _meals())


def test_critic_counts_sights_not_meals() -> None:
    """插了餐之后，「轻松」节奏不能被自己插的两顿饭判成超标。"""
    from app.agents.critic_agent import rule_issues

    draft = {
        "requirements": {"pace": "轻松"},
        "days": [
            {
                "day": 1,
                "activities": [
                    _act("上午", "09:00-11:00", "喜洲古镇"),
                    {"period": "午餐", "kind": "meal", "time": "12:00-12:45", "title": "午餐：某店"},
                    _act("下午", "14:00-16:00", "海舌公园"),
                    {"period": "晚餐", "kind": "meal", "time": "18:30-19:30", "title": "晚餐：另一家"},
                ],
                "meals": [{"slot": "午餐"}, {"slot": "晚餐"}],
                "hotel": {"name": "某客栈"},
            }
        ],
    }
    pace_issues = [i for i in rule_issues(draft) if i["field"] == "pace"]
    assert not pace_issues


# ---------------------------------------------------------------- 晚餐锚点选址
# 住宿固定在古城、白天跑到双廊（东岸约 24 km）时，旧逻辑把晚餐锚点硬拉回住处，
# 结果就是"18:30 先返程 40 分钟、再在古城吃饭"，凭空多一趟跨岸往返。
DALI_HOTEL = (100.1637, 25.6930)  # 大理古城
DALI_SHUANG = (100.1890, 25.9080)  # 双廊古镇


def _food(fid: str, name: str, point: tuple[float, float], cost: float = 90.0) -> dict:
    return {
        "id": fid,
        "name": name,
        "location": (point[0], point[1]),
        "address": f"{name}地址",
        "cost": cost,
        "rating": 4.6,
    }


def _build(req: dict, groups: dict, foods: list[dict]) -> list[dict]:
    from app.agents.planner_agent import _build_meals

    return _build_meals(
        req,
        {"foods": foods},
        {},
        {f["id"]: f for f in foods},
        groups,
        DALI_HOTEL,
        set(),
        2,
    )


def test_dinner_stays_on_far_bank_instead_of_returning_to_hotel() -> None:
    """白天在双廊，晚饭就地吃再返程，不要"先回古城再吃饭"。"""
    foods = [
        _food("s1", "双廊白族私房菜", DALI_SHUANG, 95),
        _food("s2", "双廊海景小馆", (100.1900, 25.9050), 88),
        _food("g1", "古城酸辣鱼", (100.1650, 25.6940), 80),
        _food("g2", "古城菌子火锅", (100.1620, 25.6910), 130),
    ]
    meals = _build({"travel_type": "自由行"}, {"下午": [{"location": "100.1890,25.9080", "name": "双廊古镇"}]}, foods)
    dinner = [m for m in meals if m["slot"] == "晚餐"][0]
    assert "双廊" in dinner["name"]
    assert "返程" in dinner["why"]


def test_dinner_returns_to_hotel_when_day_is_near() -> None:
    """白天就在古城附近，晚饭仍锚回住处，吃完就能回房。"""
    foods = [
        _food("g1", "古城酸辣鱼", (100.1650, 25.6940), 80),
        _food("g2", "古城菌子火锅", (100.1620, 25.6910), 130),
        _food("s1", "双廊白族私房菜", DALI_SHUANG, 95),
    ]
    meals = _build({"travel_type": "自由行"}, {"下午": [{"location": "100.1670,25.6980", "name": "人民路"}]}, foods)
    dinner = [m for m in meals if m["slot"] == "晚餐"][0]
    assert "古城" in dinner["name"]
    assert "返程" not in dinner["why"]
