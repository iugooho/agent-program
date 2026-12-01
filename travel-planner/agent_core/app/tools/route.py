"""行程排期算法：时段排布、市内交通、游玩时长与费用估算。"""

from __future__ import annotations

from typing import Any

from app.tools import local_route
from app.utils.geo import haversine_km, parse_location

PERIOD_START = {
    "轻松": {"上午": 9 * 60 + 30, "下午": 13 * 60 + 40, "晚上": 18 * 60 + 30},
    "适中": {"上午": 9 * 60, "下午": 13 * 60 + 30, "晚上": 19 * 60},
    "紧凑": {"上午": 8 * 60 + 30, "下午": 13 * 60, "晚上": 19 * 60},
}

BUFFER = {"轻松": 25, "适中": 15, "紧凑": 10}

DEFAULT_DURATION = [
    ("博物馆", 120),
    ("古镇", 150),
    ("古城", 150),
    ("公园", 90),
    ("湖", 120),
    ("山", 180),
    ("寺", 90),
    ("街", 90),
    ("夜", 90),
]


def clock(minutes: int) -> str:
    minutes = max(0, int(minutes))
    return f"{minutes // 60:02d}:{minutes % 60:02d}"


def default_duration(poi: dict[str, Any]) -> int:
    if poi.get("duration_min"):
        return int(poi["duration_min"])
    name = str(poi.get("name") or "") + " " + str(poi.get("type") or "")
    for marker, minutes in DEFAULT_DURATION:
        if marker in name:
            return minutes
    return 100


def local_leg(prev: tuple[float, float] | None, poi: dict[str, Any], people: int, travel_type: str) -> dict[str, Any]:
    """生成两点之间的市内交通说明与耗时。

    优先用 `local_route` 里预取的实测段（高德路径 2.0），没有命中再退回几何估算。
    """
    point = poi.get("location")
    if not prev or not point:
        return {"km": 0.0, "minutes": 0, "cost": 0.0, "text": "按导航前往"}
    measured = local_route.lookup(prev, point)
    if measured:
        return dict(measured)
    km = haversine_km(prev, point)
    if travel_type == "自驾":
        minutes = int(km / 30 * 60) + 8
        cost = km * 0.75
        return {"km": round(km, 1), "minutes": minutes, "cost": round(cost, 0), "text": f"自驾约 {minutes} 分钟（{km:.1f} km）"}
    if km <= 0.8:
        minutes = max(4, int(km / 4.2 * 60))
        return {"km": round(km, 1), "minutes": minutes, "cost": 0.0, "text": f"步行 {minutes} 分钟（{km:.1f} km）"}
    if km <= 2.2:
        minutes = max(6, int(km / 4.6 * 60))
        return {"km": round(km, 1), "minutes": minutes, "cost": 0.0, "text": f"步行/骑行约 {minutes} 分钟（{km:.1f} km）"}
    minutes = int(km / 24 * 60) + 7
    cost = 10 + 2.6 * km
    return {
        "km": round(km, 1),
        "minutes": minutes,
        "cost": round(cost, 0),
        "text": f"打车约 {minutes} 分钟（{km:.1f} km，约 ¥{cost:.0f}）",
    }


def schedule_period(
    pois: list[dict[str, Any]],
    start_point: tuple[float, float] | None,
    period: str,
    start_min: int,
    pace: str,
    people: int,
    travel_type: str,
) -> tuple[list[dict[str, Any]], int, tuple[float, float] | None]:
    """排布一个时段内的若干景点，返回活动列表、结束时间、最后位置。"""
    activities: list[dict[str, Any]] = []
    cursor = start_min
    prev = start_point
    buffer = BUFFER.get(pace, 15)

    for index, poi in enumerate(pois):
        leg = local_leg(prev, poi, people, travel_type)
        cursor += leg["minutes"]
        duration = default_duration(poi)
        begin = cursor
        end = begin + duration
        activities.append(
            {
                "period": period,
                "time": f"{clock(begin)}-{clock(end)}",
                "title": poi.get("name", ""),
                "poi_id": poi.get("id", ""),
                "city": poi.get("city", ""),
                "address": poi.get("address", ""),
                "duration_min": duration,
                "transport": leg["text"] if index > 0 or period != "上午" else f"从酒店出发，{leg['text']}",
                "transport_cost": round(float(leg.get("cost") or 0), 0),
                "cost": round(float(poi.get("ticket") or 0) * people, 0),
                "tips": _poi_tip(poi),
                "indoor": bool(poi.get("indoor")) if poi.get("indoor") is not None else None,
                "location": poi.get("location"),
                "tel": poi.get("tel", ""),
                "open_time": poi.get("open_time", ""),
                "booking": poi.get("booking", ""),
            }
        )
        cursor = end + buffer
        prev = poi.get("location") or prev
    return activities, cursor, prev


def _poi_tip(poi: dict[str, Any]) -> str:
    bits: list[str] = []
    if poi.get("open_time"):
        bits.append(f"开放 {poi['open_time']}")
    if poi.get("ticket") not in (None, "", 0, "0", "免费"):
        bits.append(f"门票参考 ¥{poi['ticket']}")
    if poi.get("booking"):
        bits.append(str(poi["booking"]))
    if poi.get("highlights"):
        bits.append(str(poi["highlights"]))
    return "；".join(bits)


def build_day_activities(
    groups: dict[str, list[dict[str, Any]]],
    hotel_point: tuple[float, float] | None,
    pace: str,
    people: int,
    travel_type: str,
) -> tuple[list[dict[str, Any]], float]:
    """把上午/下午/晚上的景点组排成带时间轴的日程。"""
    starts = PERIOD_START.get(pace, PERIOD_START["适中"])
    ordered: list[dict[str, Any]] = []
    cursor = starts["上午"]
    prev = hotel_point

    morning = groups.get("morning") or []
    afternoon = groups.get("afternoon") or []
    evening = groups.get("evening") or []

    acts, end, prev = schedule_period(morning, prev, "上午", cursor, pace, people, travel_type)
    ordered.extend(acts)
    cursor = max(starts["下午"], end + 50)  # 午餐时间
    acts, end, prev = schedule_period(afternoon, prev, "下午", cursor, pace, people, travel_type)
    ordered.extend(acts)
    cursor = max(starts["晚上"], end + 50)
    acts, end, prev = schedule_period(evening, prev, "晚上", cursor, pace, people, travel_type)
    ordered.extend(acts)

    transport_cost = 0.0
    for act in ordered:
        # 交通费优先用分段成本字段（实测段带真实票价），老数据再回退到文本解析
        direct = act.get("transport_cost")
        if direct is not None:
            transport_cost += float(direct or 0)
            continue
        text = act.get("transport", "")
        if "约 ¥" in text:
            try:
                transport_cost += float(text.split("约 ¥")[-1].split("）")[0].replace("，", ""))
            except Exception:
                pass
    return ordered, round(transport_cost, 0)


def day_intensity(activities: list[dict[str, Any]], total_km: float) -> str:
    minutes = sum(int(a.get("duration_min") or 0) for a in activities)
    if minutes >= 420 or total_km >= 60:
        return "紧凑"
    if minutes <= 240 and total_km <= 25:
        return "轻松"
    return "适中"
