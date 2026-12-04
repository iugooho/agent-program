"""一天只排一个片区：跨片区的点先挪到"主玩那片"的那天，挪不走才丢。

旧逻辑是 `_enforce_district` 在成稿阶段按"当天第一个点"砍远点，
模型把双廊塞进西岸那天，砍掉的往往是最想去的，还留下一整天空日。
这里在成排之前按 `district` 把点归位。
"""

from __future__ import annotations

from app.agents.planner_agent import _balance_districts

SHUANG = (100.1890, 25.9080)
SANTA = (100.1550, 25.7150)
GUC = (100.1637, 25.6930)
LONGKAN = (100.1500, 25.6800)


def _attr(pid: str, name: str, point: tuple[float, float], district: str = "", score: float = 8.0) -> dict:
    return {"id": pid, "name": name, "location": point, "district": district, "score": score}


ATTRS = [
    _attr("gucheng", "大理古城", GUC, "市区", 8.8),
    _attr("santa", "崇圣寺三塔", SANTA, "市区", 9.0),
    _attr("longkan", "龙龛码头", LONGKAN, "市区", 8.6),
    _attr("shuang", "双廊古镇", SHUANG, "双廊镇", 9.1),
    _attr("yinsuo", "双廊玉几岛", (100.1905, 25.9067), "双廊镇", 7.9),
]
RESEARCH = {"cities": [{"name": "大理", "attractions": ATTRS}]}


def _day(no: int, morning: list[str], afternoon: list[str] | None = None, evening: list[str] | None = None) -> dict:
    return {
        "day": no,
        "city": "大理",
        "theme": "环洱海",
        "morning": morning,
        "afternoon": afternoon or [],
        "evening": evening or [],
    }


def _assignment(*days: dict) -> dict:
    return {"title": "大理", "summary": "", "days": list(days)}


def _ids(day: dict) -> list[str]:
    return [x for k in ("morning", "afternoon", "evening") for x in (day.get(k) or [])]


def test_cross_district_point_moves_to_its_district_day() -> None:
    """D1 市区 + 双廊，D2 只有双廊 → 双廊挪到 D2，D1 变纯市区。"""
    data = _assignment(
        _day(1, ["gucheng"], ["santa", "shuang"]),
        _day(2, ["yinsuo"]),
    )
    out = _balance_districts(data, RESEARCH, {})
    d1 = next(d for d in out["days"] if d["day"] == 1)
    d2 = next(d for d in out["days"] if d["day"] == 2)
    assert "shuang" not in _ids(d1)
    assert "shuang" in _ids(d2)
    assert {"gucheng", "santa"} == set(_ids(d1))


def test_cross_district_point_dropped_when_no_day_plays_it() -> None:
    """全程没有一天主玩双廊 → 双廊丢掉，并记进 _district_drops。"""
    data = _assignment(
        _day(1, ["gucheng"], ["santa", "shuang"]),
        _day(2, ["longkan"], ["gucheng"]),
    )
    out = _balance_districts(data, RESEARCH, {})
    assert all("shuang" not in _ids(d) for d in out["days"])
    assert "双廊古镇" in (out.get("_district_drops") or [])


def test_pinned_point_never_dropped() -> None:
    """用户点名"第 1 天去双廊"，那天就得以双廊为主线，点不能被挪走。"""
    data = _assignment(
        _day(1, ["gucheng"], ["santa", "shuang"]),
        _day(2, ["longkan"]),
    )
    out = _balance_districts(data, RESEARCH, {"_day_focus": {"1": ["shuang"]}})
    d1 = next(d for d in out["days"] if d["day"] == 1)
    assert "shuang" in _ids(d1)


def test_same_district_untouched() -> None:
    data = _assignment(
        _day(1, ["gucheng"], ["santa"]),
        _day(2, ["longkan"]),
    )
    out = _balance_districts(data, RESEARCH, {})
    assert _ids(out["days"][0]) == ["gucheng", "santa"]
    assert _ids(out["days"][1]) == ["longkan"]


def test_falls_back_to_geometry_without_districts() -> None:
    """老数据没有 district 字段时，仍按几何重心兜底，别直接放过。"""
    attrs = [
        _attr("gucheng", "大理古城", GUC),
        _attr("santa", "崇圣寺三塔", SANTA),
        _attr("shuang", "双廊古镇", SHUANG),
    ]
    research = {"cities": [{"name": "大理", "attractions": attrs}]}
    data = _assignment(
        _day(1, ["gucheng"], ["santa", "shuang"]),
        _day(2, ["gucheng"], ["santa"]),
    )
    out = _balance_districts(data, research, {})
    d1 = next(d for d in out["days"] if d["day"] == 1)
    assert "shuang" not in _ids(d1)


def test_single_day_untouched() -> None:
    data = _assignment(_day(1, ["gucheng"], ["shuang"]))
    out = _balance_districts(data, RESEARCH, {})
    assert "shuang" in _ids(out["days"][0])
