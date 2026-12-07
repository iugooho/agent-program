"""把 v2 成稿（schemas.Itinerary）翻译成前端既有的成稿结构。

为什么要一层翻译：v2 的模型按"天 → 活动 / 餐饮 / 住宿"分组，前端按
"天 → 时间轴 segments" 渲染。两边都合理，硬改任何一边都会牵动大量代码，
所以在服务边界上做一次单向映射，前端与 Java 一行不用改。
"""

from __future__ import annotations

import re
from typing import Any


def _num(value: Any, default: float = 0.0) -> float:
    try:
        if value is None or value == "":
            return default
        return float(str(value).replace("¥", "").replace("元", "").replace(",", "").strip())
    except Exception:  # noqa: BLE001
        return default


def _split_time(text: str) -> tuple[str, str]:
    """"13:44-15:14" → ("13:44", "15:14")；拆不出来就原样放 start。"""
    raw = str(text or "").strip()
    if not raw:
        return "", ""
    found = re.findall(r"\d{1,2}:\d{2}", raw)
    if len(found) >= 2:
        return found[0], found[1]
    if len(found) == 1:
        return found[0], ""
    return "", ""


def _coord(value: Any) -> tuple[float | None, float | None]:
    """v2 的 location 是 [lng, lat]（高德口径），前端要分开两个字段。

    高德原始 POI 也常把坐标写成 "lng,lat" 字符串，餐厅这类直接透传的字段就是这种形状，
    所以这里两种都认，统一换成 (lat, lng)。
    """
    if isinstance(value, str) and "," in value:
        parts = value.split(",")
        try:
            return float(parts[1]), float(parts[0])
        except Exception:  # noqa: BLE001
            return None, None
    if isinstance(value, (list, tuple)) and len(value) >= 2:
        try:
            return float(value[1]), float(value[0])
        except Exception:  # noqa: BLE001
            return None, None
    if isinstance(value, dict):
        lat = value.get("lat") or value.get("latitude")
        lng = value.get("lng") or value.get("lon") or value.get("longitude")
        try:
            return (float(lat) if lat is not None else None), (float(lng) if lng is not None else None)
        except Exception:  # noqa: BLE001
            return None, None
    return None, None


def _transfer(text: str) -> dict[str, Any] | None:
    """activity.transport 是"步行 4 分钟（0.3 km）"这类自然语言，尽量抠成结构化。"""
    raw = str(text or "").strip()
    if not raw:
        return None
    mode = ""
    for key in ("步行", "打车", "公交", "地铁", "驾车", "骑行", "包车"):
        if key in raw:
            mode = key
            break
    minutes = re.search(r"(\d+)\s*分钟", raw)
    km = re.search(r"([\d.]+)\s*(?:km|公里)", raw)
    out: dict[str, Any] = {"mode": mode, "source": "agent_v2"}
    if minutes:
        out["duration_min"] = int(minutes.group(1))
    if km:
        out["distance_m"] = int(float(km.group(1)) * 1000)
    out["road"] = raw
    return out


def _activity_segment(act: dict[str, Any]) -> dict[str, Any]:
    start, end = _split_time(act.get("time"))
    lat, lng = _coord(act.get("location"))
    # 午餐/晚餐是被 _splice_meals 塞进时间轴的占位条目，本质是吃饭而不是景点：
    # 标成 food，前端地图才会把它算成餐饮，而不是多冒出一个蓝色景点点
    is_meal = str(act.get("kind") or "") == "meal"
    seg: dict[str, Any] = {
        "type": "food" if is_meal else "attraction",
        "type_label": "餐饮" if is_meal else "景点",
        "name": str(act.get("title") or "").strip(),
        "slot": str(act.get("period") or "").strip(),
        "start": start,
        "end": end,
        "duration_min": int(act.get("duration_min") or 0),
        "cost": _num(act.get("cost")),
        "note": str(act.get("tips") or "").strip(),
        "address": str(act.get("address") or "").strip(),
        "open_time": str(act.get("open_time") or "").strip(),
        "poi_id": str(act.get("poi_id") or ""),
    }
    transfer = _transfer(act.get("transport") or "")
    if transfer:
        seg["transfer"] = transfer
    if lat is not None and lng is not None:
        seg["lat"], seg["lng"] = lat, lng
    if act.get("booking"):
        seg["booking"] = str(act["booking"])
    if act.get("tel"):
        seg["tel"] = str(act["tel"])
    return seg


def _meal_segment(meal: dict[str, Any]) -> dict[str, Any]:
    start, end = _split_time(meal.get("time"))
    lat, lng = _coord(meal.get("location"))
    seg: dict[str, Any] = {
        "type": "food",
        "type_label": str(meal.get("slot") or "餐饮"),
        "name": str(meal.get("name") or "").strip(),
        "slot": str(meal.get("slot") or "").strip(),
        "start": start,
        "end": end,
        "cost": _num(meal.get("unit_cost") or meal.get("avg_cost")),
        "note": str(meal.get("why") or "").strip(),
        "address": str(meal.get("address") or "").strip(),
        "poi_id": str(meal.get("poi_id") or ""),
    }
    if lat is not None and lng is not None:
        seg["lat"], seg["lng"] = lat, lng
    return seg


def _stay_segment(hotel: dict[str, Any]) -> dict[str, Any]:
    lat, lng = _coord(hotel.get("location"))
    seg: dict[str, Any] = {
        "type": "hotel",
        "type_label": "住宿",
        "name": str(hotel.get("name") or "").strip(),
        "slot": "",
        "start": "",
        "end": "",
        "cost": _num(hotel.get("price")),
        "note": str(hotel.get("reason") or "").strip(),
        "address": str(hotel.get("address") or "").strip(),
        "poi_id": str(hotel.get("poi_id") or ""),
    }
    if hotel.get("checkin"):
        seg["checkin"] = str(hotel["checkin"])
    if lat is not None and lng is not None:
        seg["lat"], seg["lng"] = lat, lng
    return seg


def _day(day: dict[str, Any]) -> dict[str, Any]:
    segments: list[dict[str, Any]] = []
    meals = day.get("meals") or []
    # 餐有两条来源：_splice_meals 塞进时间轴的占位条目（kind=meal，不带价格）
    # 和 meals 列表（带人均价与餐厅坐标）。两个都渲染，时间轴上就是同一顿饭出现两次，
    # 一次标"景点 ¥0"、一次标"餐饮 ¥63"。这里以 meals 为准，占位条目只在没有 meals 时兜底。
    meal_names = {str(m.get("name") or "").strip() for m in meals}
    meal_names.discard("")
    for act in day.get("activities") or []:
        kind = str(act.get("kind") or "")
        title = str(act.get("title") or "")
        if meals and kind == "meal":
            continue
        bare = re.sub(r"^(午餐|晚餐|早餐|早饭)[：:]\s*", "", title).strip()
        if meals and bare and bare in meal_names:
            continue
        segments.append(_activity_segment(act))
    for meal in meals:
        segments.append(_meal_segment(meal))
    hotel = day.get("hotel")
    if hotel:
        segments.append(_stay_segment(hotel))

    # 时间轴要按时刻排；没有时刻的（住宿、自由活动）沉到最后
    def sort_key(seg: dict[str, Any]) -> tuple[int, str]:
        return (0, seg.get("start") or "99:99") if seg.get("start") else (1, "")

    segments.sort(key=sort_key)
    weather = str(day.get("weather") or "").strip()
    return {
        "day": int(day.get("day") or 0),
        "date": str(day.get("date") or ""),
        "label": str(day.get("theme") or ""),
        "city": str(day.get("city") or ""),
        "segments": segments,
        "cost": _num(day.get("day_cost")),
        "weather": {"text": weather} if weather else {},
        "notes": str(day.get("notes") or "").strip(),
        "intensity": str(day.get("intensity") or ""),
    }


def _legs(items: list[dict[str, Any]]) -> list[dict[str, Any]]:
    legs: list[dict[str, Any]] = []
    total = len(items)
    for index, item in enumerate(items):
        raw_leg = str(item.get("leg") or "")
        parts = re.split(r"\s*(?:→|->|—>)\s*", raw_leg)
        origin = parts[0].strip() if parts else ""
        target = parts[1].strip() if len(parts) > 1 else ""
        role = "outbound" if index == 0 else ("return" if index == total - 1 and total > 1 else "between")
        price_text = str(item.get("price") or "")
        price = _num(re.sub(r"[^\d.]", "", re.findall(r"[\d,]+(?:\.\d+)?", price_text)[0])
                     if re.findall(r"[\d,]+(?:\.\d+)?", price_text) else 0)
        duration_min = _num(item.get("duration_min")) or 0
        train = item.get("train") or {}
        legs.append({
            "from": origin,
            "to": target,
            "role": role,
            "date": "",
            "options": [],
            "picked": {
                "mode": str(item.get("mode") or ""),
                "no": str(train.get("trainno") or ""),
                "from_station": origin,
                "to_station": target,
                "depart": str(train.get("depart") or ""),
                "arrive": str(train.get("arrive") or ""),
                "duration_h": round(duration_min / 60, 1) if duration_min else 0,
                "price": price,
                "seat": str(item.get("detail") or ""),
                "source": "realtime" if train else "estimate",
            },
            "note": str(item.get("note") or ""),
        })
    return legs


def _hotel_options(days: list[dict[str, Any]]) -> list[dict[str, Any]]:
    seen: set[str] = set()
    out: list[dict[str, Any]] = []
    for day in days:
        hotel = day.get("hotel") or {}
        name = str(hotel.get("name") or "").strip()
        if not name or name in seen:
            continue
        seen.add(name)
        out.append({
            "name": name,
            "city": str(hotel.get("city") or ""),
            "area": str(hotel.get("address") or ""),
            "price": _num(hotel.get("price")),
            "rating": _num(hotel.get("rating")) or None,
            "tags": [],
            "highlights": [str(hotel.get("reason") or "").strip()] if hotel.get("reason") else [],
            "price_source": "sample",
            "vacancy": "unknown",
        })
    return out


def _selected_hotel(days: list[dict[str, Any]]) -> str:
    """多晚可能换宿：只报第一家会误导，按夜数拼成「古城店 2 晚 / 喜洲店 1 晚」。"""
    order: list[str] = []
    counts: dict[str, int] = {}
    for day in days:
        name = str((day.get("hotel") or {}).get("name") or "").strip()
        if not name:
            continue
        if name not in counts:
            order.append(name)
            counts[name] = 0
        counts[name] += 1
    if not order:
        return ""
    if len(order) == 1:
        return order[0]
    return " / ".join(f"{name} {counts[name]} 晚" for name in order)


def session_name(requirements: dict[str, Any] | None,
                 destinations: list[Any] | None = None) -> str:
    """拼会话名：出发地_目的地_天数_人数_预算_风格，缺项跳过。

    例：成都_西安_4天_2人_5000_美食。
    为什么在 agent 侧拼：出发地、预算口径、风格这三样只有 requirements 里有，
    Java 侧拿到的成稿只到"目的地/天数/人数"，拼不全。
    """
    req = requirements or {}
    origin = str(req.get("origin") or "").strip().removesuffix("市")
    dests = [str(x).strip().removesuffix("市") for x in (destinations or req.get("destinations") or [])
             if str(x).strip()]
    # 出发地不算目的地，避免"成都-成都"
    dests = [d for d in dict.fromkeys(dests) if d != origin]
    parts: list[str] = []
    if origin:
        parts.append(origin)
    if dests:
        parts.append("-".join(dests))
    days = int(_num(req.get("days")))
    if days > 0:
        parts.append(f"{days}天")
    people = int(_num(req.get("people")))
    if people > 0:
        parts.append(f"{people}人")
    budget = int(_num(req.get("budget")))
    if budget > 0:
        parts.append(str(budget))
    # 风格：travel_type 是具体玩法（亲子/美食/摄影…）才用，默认的"自由行"这类空词退回节奏
    style = str(req.get("travel_type") or "").strip()
    if style in ("", "自由行", "跟团", "其他", "未知"):
        style = str(req.get("pace") or "").strip()
    if style:
        parts.append(style)
    return "_".join(parts)[:60]


def to_itinerary(draft: dict[str, Any] | None, review: dict[str, Any] | None = None,
                 requirements: dict[str, Any] | None = None) -> dict[str, Any]:
    """v2 的 draft(+requirements/review) → 前端 Itinerary。空稿返回 {}。"""
    draft = draft or {}
    if not draft:
        return {}
    requirements = requirements or draft.get("requirements") or {}
    days = [_day(day) for day in (draft.get("days") or [])]
    budget = {str(k): _num(v) for k, v in (draft.get("budget") or {}).items()}
    destinations = draft.get("destination_names") or requirements.get("destinations") or []
    long_transport = draft.get("long_transport") or []
    legs = _legs(long_transport)
    issues = list((review or {}).get("issues") or [])

    return {
        "title": str(draft.get("title") or ""),
        # 会话列表要的名字：出发地_目的地_天数_人数_预算_风格（Java 落库后回写 conversations.title）
        "session_name": session_name(requirements, destinations),
        "origin": str(requirements.get("origin") or ""),
        "destination": "、".join(str(x) for x in destinations),
        "days_count": int(requirements.get("days") or len(days)),
        "people": int(requirements.get("people") or 1),
        "budget": _num(requirements.get("budget")) or None,
        "estimated_total": _num(draft.get("total_cost")),
        "currency": "CNY",
        "days": days,
        "budget_breakdown": budget,
        "narrative": str(draft.get("summary") or ""),
        "tips": [str(x) for x in (draft.get("tips") or [])],
        "issues": issues,
        "degraded_agents": [],
        "origin_note": "",
        "data_notes": [str(x) for x in (draft.get("sources") or [])]
                      + [str(x) for x in (draft.get("assumptions") or [])],
        "packing": [str(x) for x in (draft.get("packing") or [])],
        "booking_checklist": [str(x) for x in (draft.get("booking_checklist") or [])],
        "emergency": draft.get("emergency") or {},
        "transport_options": [leg["picked"] for leg in legs[:1]],
        "return_options": [leg["picked"] for leg in legs[-1:]] if len(legs) > 1 else [],
        "legs": legs,
        "route_cities": [str(x) for x in destinations],
        "hotel_options": _hotel_options(draft.get("days") or []),
        "selected_hotel": _selected_hotel(draft.get("days") or []),
        "hotel_note": "住宿价格为查询日参考价，节假日可能上浮，请以可免费取消的房型为准。",
        "sources": [{"text": str(x)} for x in (draft.get("sources") or [])],
        "total_cost": _num(draft.get("total_cost")),
        "per_person": _num(draft.get("per_person")),
        "budget_fit": str(draft.get("budget_fit") or ""),
        "data_quality": draft.get("data_quality") or {},
    }
