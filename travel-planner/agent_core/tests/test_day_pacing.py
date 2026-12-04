"""上午收得早，下午不该干等到 14:00。

原来 `build_day_activities` 里下午起点写死 `max(starts["下午"], end + 50)`，
上午 10:21 就逛完，也要等到 14:00 才动身——中间三个多小时在质检眼里就是「空档近 3.5 小时」，
在用户眼里就是「上午逛完没事干，站在街上等吃饭」。
"""

from __future__ import annotations

from app.tools.route import build_day_activities


def _poi(name: str) -> dict:
    return {"id": name, "name": name, "type": "风景名胜", "location": (100.16, 25.69)}


def _start_minutes(act: dict) -> int:
    hour, minute = str(act["time"]).split("-")[0].split(":")
    return int(hour) * 60 + int(minute)


def test_afternoon_starts_early_when_morning_is_short() -> None:
    groups = {"morning": [_poi("喜洲古镇")], "afternoon": [_poi("海舌生态公园")], "evening": []}
    acts, _ = build_day_activities(groups, (100.16, 25.69), "适中", 2, "自驾", "2026-12-01")
    afternoon = [a for a in acts if a["period"] == "下午"]
    assert afternoon
    assert _start_minutes(afternoon[0]) < 14 * 60, afternoon[0]["time"]


def test_afternoon_still_waits_for_lunch_when_morning_runs_long() -> None:
    groups = {
        "morning": [_poi("A"), _poi("B"), _poi("C")],
        "afternoon": [_poi("海舌生态公园")],
        "evening": [],
    }
    acts, _ = build_day_activities(groups, (100.16, 25.69), "适中", 2, "自驾", "2026-12-01")
    afternoon = [a for a in acts if a["period"] == "下午"]
    assert _start_minutes(afternoon[0]) >= 12 * 60


def test_arrival_day_keeps_afternoon_start() -> None:
    # 没有上午活动（抵达日），下午仍按习惯时间开始，不因为 morning 为空就提前
    groups = {"morning": [], "afternoon": [_poi("大理古城")], "evening": []}
    acts, _ = build_day_activities(groups, (100.16, 25.69), "适中", 2, "自驾", "2026-12-01")
    afternoon = [a for a in acts if a["period"] == "下午"]
    assert _start_minutes(afternoon[0]) >= 13 * 60
