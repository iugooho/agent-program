"""手动改稿 → 确定性重排。

编辑面板提交的是"改完之后的完整列表"（增删、调序、换酒店都在里面）。
v2 引擎的 adjust 智能体会把它当"再规划"的参考重新生成，顺序与取舍不保证遵守，
所以这里不走模型：直接按编辑清单重建 draft 的 days，再本地重算
时间段、点间通行、每天花费与总预算。规则与 planner 的口径保持一致：

- 餐饮 avg_cost 是"本桌合计"，unit_cost 是人均
- day_cost = 当天餐饮合计 + 门票 + 住宿 + 当地交通（天均）
- total_cost = budget 各项之和
"""

from __future__ import annotations

import re
from copy import deepcopy
from typing import Any

from app.utils.geo import (
    drive_minutes,
    haversine_km,
    local_transport_text,
    parse_location,
    walk_minutes,
)

TRANSIT_MIN = re.compile(r"(\d+)\s*分钟")


def _hhmm(minutes: int) -> str:
    minutes = max(0, min(23 * 60 + 59, minutes))
    return f"{minutes // 60:02d}:{minutes % 60:02d}"


def _period(minutes: int) -> str:
    if minutes < 11 * 60 + 30:
        return "上午"
    if minutes < 13 * 60:
        return "中午"
    if minutes < 18 * 60:
        return "下午"
    return "晚上"


def _transit_minutes(text: str) -> int:
    found = TRANSIT_MIN.search(str(text or ""))
    return int(found.group(1)) if found else 0


def _point(location: Any) -> Any:
    return parse_location(location)


def _meal(item: dict[str, Any], base: dict[str, Any], people: int) -> dict[str, Any]:
    meal = deepcopy(base) or {
        "slot": "午餐",
        "name": "",
        "address": "",
        "avg_cost": 0.0,
        "unit_cost": 0.0,
        "why": "手动加入的安排",
        "poi_id": "",
        "time": "",
    }
    meal["name"] = str(item.get("name") or meal.get("name") or "").strip()
    if item.get("address"):
        meal["address"] = str(item["address"])
    if item.get("cost") is not None:
        # 编辑面板里的餐饮价是"人均"（成稿段展示人均），换回本桌合计
        unit = float(item.get("cost") or 0)
        meal["unit_cost"] = unit
        meal["avg_cost"] = round(unit * max(1, people), 1)
    if item.get("note"):
        meal["why"] = str(item["note"])
    return meal


def _activity(item: dict[str, Any], base: dict[str, Any], day: dict[str, Any]) -> dict[str, Any]:
    act = deepcopy(base) or {
        "period": "上午",
        "time": "",
        "title": "",
        "poi_id": "",
        "city": day.get("city") or "",
        "address": "",
        "duration_min": 90,
        "transport": "",
        "cost": 0.0,
        "tips": "手动加入的安排，开放时间与预约请出行前再确认。",
        "indoor": None,
        "location": None,
        "tel": "",
        "open_time": "",
        "booking": "",
    }
    act["title"] = str(item.get("name") or act.get("title") or "").strip()
    if item.get("cost") is not None:
        act["cost"] = float(item.get("cost") or 0)
    if item.get("duration_min"):
        act["duration_min"] = int(item["duration_min"])
    if item.get("address"):
        act["address"] = str(item["address"])
    if item.get("open_time"):
        act["open_time"] = str(item["open_time"])
    if item.get("note"):
        act["tips"] = str(item["note"])
    lat, lng = item.get("lat"), item.get("lng")
    try:
        if lat and lng:
            act["location"] = [float(lng), float(lat)]
    except Exception:  # noqa: BLE001
        pass
    act.setdefault("city", day.get("city") or "")
    return act


def apply_edit(
    draft: dict[str, Any],
    days: list[dict[str, Any]],
    hotel: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """按编辑清单重建 days，并重算时间、通行、费用。返回新的 draft dict。"""
    out = deepcopy(draft or {})
    people = int((out.get("requirements") or {}).get("people") or 2)
    old_days = out.get("days") or []

    old_acts: dict[str, dict[str, Any]] = {}
    old_meals: dict[str, dict[str, Any]] = {}
    for day in old_days:
        for act in day.get("activities") or []:
            title = str(act.get("title") or "").strip()
            if title and title not in old_acts:
                old_acts[title] = act
        for meal in day.get("meals") or []:
            name = str(meal.get("name") or "").strip()
            if name and name not in old_meals:
                old_meals[name] = meal

    new_days: list[dict[str, Any]] = []
    for index, edit_day in enumerate(days or []):
        source = old_days[index] if index < len(old_days) else (old_days[-1] if old_days else {})
        day = deepcopy(source) or {}
        day["day"] = index + 1
        if edit_day.get("date"):
            day["date"] = str(edit_day["date"])
        if edit_day.get("theme"):
            day["theme"] = str(edit_day["theme"])

        activities: list[dict[str, Any]] = []
        meals: list[dict[str, Any]] = []
        clock = 12 * 60 if index == 0 else 9 * 60 + 30
        prev_point = None

        for item in edit_day.get("items") or []:
            if not isinstance(item, dict):
                continue
            name = str(item.get("name") or "").strip()
            if not name:
                continue
            kind = str(item.get("kind") or "")
            if kind == "food" or name in old_meals:
                meal = _meal(item, old_meals.get(name) or {}, people)
                # 餐饮贴饭点：沿用原稿的午/晚餐属性，没有就按时钟推
                slot = str(meal.get("slot") or "")
                if slot == "晚餐":
                    start = max(clock, 18 * 60 + 30)
                elif slot == "午餐":
                    start = max(clock, 12 * 60)
                elif clock < 14 * 60:
                    start = max(clock, 12 * 60)
                    meal["slot"] = "午餐"
                elif clock < 20 * 60 + 30:
                    start = max(clock, 18 * 60 + 30)
                    meal["slot"] = "晚餐"
                else:
                    start = clock
                meal["time"] = f"{_hhmm(start)}-{_hhmm(start + 60)}"
                clock = start + 60
                meals.append(meal)
                prev_point = None
                continue

            act = _activity(item, old_acts.get(name) or {}, day)
            point = _point(act.get("location"))
            if point and prev_point:
                km = haversine_km(prev_point, point)
                act["transport"] = act.get("transport") or local_transport_text(km)
                clock += walk_minutes(km) if km <= 1.2 else drive_minutes(km)
            duration = int(act.get("duration_min") or 90)
            act["time"] = f"{_hhmm(clock)}-{_hhmm(clock + duration)}"
            act["period"] = _period(clock)
            clock += duration
            activities.append(act)
            prev_point = point or prev_point

        day["activities"] = activities
        day["meals"] = meals

        stay = deepcopy(day.get("hotel") or {})
        wanted = str((hotel or {}).get("name") or "").strip()
        if wanted and wanted != str(stay.get("name") or "").strip():
            stay = {
                "name": wanted,
                "city": stay.get("city") or day.get("city") or "",
                "address": "",
                "price": float((hotel or {}).get("price") or 0),
                "rating": None,
                "rooms": stay.get("rooms") or 1,
                "nights": stay.get("nights") or 1,
                "reason": "手动指定的住宿，出行前请核对价格与可退政策",
                "poi_id": "",
                "checkin": stay.get("checkin") or "14:00 后",
                "location": stay.get("location"),
            }
        elif wanted and stay:
            if (hotel or {}).get("price"):
                stay["price"] = float((hotel or {})["price"])
        day["hotel"] = stay or None

        local_share = 0.0
        if index < len(old_days):
            local_share = float(((old_days[index].get("day_cost") or 0))
                                - sum(float(m.get("avg_cost") or 0) for m in old_days[index].get("meals") or [])
                                - sum(float(a.get("cost") or 0) for a in old_days[index].get("activities") or [])
                                - float(((old_days[index].get("hotel") or {}).get("price")) or 0))
            local_share = max(0.0, local_share)
        day["day_cost"] = round(
            sum(float(m.get("avg_cost") or 0) for m in meals)
            + sum(float(a.get("cost") or 0) for a in activities)
            + float((day.get("hotel") or {}).get("price") or 0)
            + local_share,
            1,
        )
        new_days.append(day)

    out["days"] = new_days

    budget = dict(out.get("budget") or {})
    if budget:
        budget["餐饮"] = round(sum(float(m.get("avg_cost") or 0)
                                    for d in new_days for m in d.get("meals") or []), 1)
        budget["门票/体验"] = round(sum(float(a.get("cost") or 0)
                                        for d in new_days for a in d.get("activities") or []), 1)
        # 住宿按"晚数 × 每晚房价"算：daily 计划里每天挂着同一家酒店，直接按天累加会翻倍
        nights = int((out.get("requirements") or {}).get("nights") or max(0, len(new_days) - 1))
        night_price = next((float((d.get("hotel") or {}).get("price") or 0)
                            for d in new_days if (d.get("hotel") or {}).get("price")), 0.0)
        budget["住宿"] = round(night_price * max(0, nights), 1)
        out["budget"] = budget
        out["total_cost"] = round(sum(float(v or 0) for v in budget.values()), 1)

    notes = list(out.get("assumptions") or [])
    note = "已按手动改稿重排：时间段、点间通行与费用由系统重算。"
    if note not in notes:
        notes.append(note)
    out["assumptions"] = notes
    return out
