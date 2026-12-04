"""行程排期算法：时段排布、市内交通、游玩时长与费用估算。

排期不只按"上午/下午/晚上"粗分，还吃两样真实数据：
- 景点开放时间（`open_time`）：早到要等开门、到得太晚算闭馆、临闭馆压缩游览时长；
- 日落时间（按坐标与日期算）：晚上排户外点会提示天黑后的开放与安全风险。

拿不到的（实时排队时长、临时闭园公告）不编，转成行程单上的提示。
"""

from __future__ import annotations

import re
from datetime import date, datetime
from typing import Any

from app.tools import constraints, local_route
from app.utils.geo import haversine_km
from app.utils.sun import sun_times

_TIME_RE = re.compile(r"(\d{1,2})\s*[:：]\s*(\d{2})")
_CLOSED_RE = re.compile(r"周([一二三四五六日天])\s*(?:全天)?\s*(?:闭馆|闭园|休息|不开放)")
_WEEKDAY_INDEX = {"一": 0, "二": 1, "三": 2, "四": 3, "五": 4, "六": 5, "日": 6, "天": 6}

# 固定日期的法定节假日高峰段（春节等按农历的节日不在这里硬编码，交给周末与人工核实）
_PEAK_RANGES = (((1, 1), (1, 3)), ((5, 1), (5, 5)), ((10, 1), (10, 7)))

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


def parse_open_window(text: Any) -> tuple[int, int] | None:
    """从开放时间文本里抠出 (开门分钟, 闭门分钟)。

    支持「09:00-17:00」「8:30-18:00」「全天」「24 小时」「09:00-12:00,13:30-17:00」
    $\text{（多段按最早开门、最晚闭门取整段，午休闭馆会单独提示）}$；
    抠不出两个时间点就返回 None，排程按"未知"处理，不猜。
    """
    if not text:
        return None
    raw = str(text)
    if "全天" in raw or "24小时" in raw or "24 小时" in raw:
        return (0, 24 * 60)
    times: list[int] = []
    for hour, minute in _TIME_RE.findall(raw):
        h, m = int(hour), int(minute)
        if h > 24 or m >= 60:
            continue
        times.append(h * 60 + m)
    # 只写了一个时间点的（如「09:00 起」）无法判断闭门时间
    if len(times) < 2:
        return None
    open_min, close_min = min(times), max(times)
    if close_min <= open_min:
        return None
    return (open_min, close_min)


def is_split_window(text: Any) -> bool:
    """开放时间是不是分段的（中午闭馆），用于提示"午休不接客"。"""
    if not text:
        return False
    return len(_TIME_RE.findall(str(text))) >= 3


def closed_weekdays(text: Any) -> set[int]:
    """解析「周一闭馆」这类固定闭馆日，返回 0=周一 的星期序号集合。"""
    if not text:
        return set()
    return {_WEEKDAY_INDEX[ch] for ch in _CLOSED_RE.findall(str(text)) if ch in _WEEKDAY_INDEX}


def _parse_date(date_str: Any) -> date | None:
    try:
        return datetime.strptime(str(date_str), "%Y-%m-%d").date()
    except (TypeError, ValueError):
        return None


def is_peak_day(day: date | None) -> bool:
    """周末或固定日期节假日：人多，排队与路况都会更差。"""
    if day is None:
        return False
    if day.weekday() >= 5:
        return True
    md = (day.month, day.day)
    return any(start <= md <= end for start, end in _PEAK_RANGES)


def local_leg(prev: tuple[float, float] | None, poi: dict[str, Any], people: int, travel_type: str) -> dict[str, Any]:
    """生成两点之间的市内交通说明与耗时。

    优先用 `local_route` 里预取的实测段（高德路径 2.0），没有命中再退回几何估算。
    """
    point = poi.get("location")
    if not prev or not point:
        return {"km": 0.0, "minutes": 0, "cost": 0.0, "text": "按导航前往"}
    measured = local_route.lookup(prev, point, travel_type)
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
    if km > 20:
        # 远郊/跨县：走高速或快速路，不能拿市区 24 km/h 的均速算，
        # 否则 76 km 会被估成 3 小时多，行程直接被推到傍晚
        minutes = int(km / 55 * 60) + 10
        cost = 2.2 * km
        return {
            "km": round(km, 1),
            "minutes": minutes,
            "cost": round(cost, 0),
            "text": f"包车/自驾约 {minutes} 分钟（{km:.1f} km，约 ¥{cost:.0f}）",
        }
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
    day: date | None = None,
    sunset_min: int | None = None,
) -> tuple[list[dict[str, Any]], int, tuple[float, float] | None]:
    """排布一个时段内的若干景点，返回活动列表、结束时间、最后位置。

    开放时间参与排程：早到顺延到开门、临闭馆压缩时长、已过闭馆时间直接记一条警告，
    由质检决定要不要重排；拿不到开放时间就按到达时间排，不猜。
    """
    activities: list[dict[str, Any]] = []
    cursor = start_min
    prev = start_point
    buffer = BUFFER.get(pace, 15)
    if is_peak_day(day):
        buffer += 15  # 周末/节假日路况与排队更差，多留一成余量

    for index, poi in enumerate(pois):
        # 高德没给开放时间/预约方式时，用离线语料抽出的约束兜底（只补空、不覆盖）
        poi = constraints.enrich_poi(poi)
        leg = local_leg(prev, poi, people, travel_type)
        cursor += leg["minutes"]
        duration = default_duration(poi)
        begin = cursor
        warnings: list[str] = constraints.notes_for(poi)

        window = parse_open_window(poi.get("open_time"))
        if window:
            open_min, close_min = window
            if begin < open_min:
                wait = open_min - begin
                begin = open_min
                if wait >= 20:
                    warnings.append(f"早到约 {wait} 分钟，需等 {clock(open_min)} 开门")
            if begin >= close_min:
                warnings.append(
                    f"抵达 {clock(begin)} 已过开放结束 {clock(close_min)}，需改次日或换点"
                )
            elif begin + duration > close_min:
                duration = max(30, close_min - begin)
                warnings.append(f"距闭门不足，游览压缩到 {duration} 分钟")
            if is_split_window(poi.get("open_time")):
                warnings.append("中午有闭馆时段，避开午休")
            if day is not None and day.weekday() in closed_weekdays(poi.get("open_time")):
                warnings.append("当天疑似固定闭馆日，出发前核实公告")

        name = str(poi.get("name") or "")
        indoor = bool(poi.get("indoor"))
        if day is not None and not indoor:
            if sunset_min is not None and period == "晚上" and begin >= sunset_min:
                warnings.append(f"约 {clock(sunset_min)} 日落，夜间户外注意开放与安全")
            if day.month in (12, 1, 2) and any(k in name for k in ("雪山", "山", "高原")) and begin >= 16 * 60 + 30:
                warnings.append("冬季山区 16:30 后降温快，注意保暖与返程时间")
            if day.month in (7, 8) and 11 * 60 <= begin <= 15 * 60:
                warnings.append("夏季正午暴晒，建议错峰或备防晒")

        end = begin + duration
        tips = _poi_tip(poi)
        if is_peak_day(day) and index == 0:
            tips = f"{tips}；周末/节假日已预留排队时间" if tips else "周末/节假日已预留排队时间"
        activities.append(
            {
                "period": period,
                "date": day.isoformat() if day else "",
                "time": f"{clock(begin)}-{clock(end)}",
                "title": poi.get("name", ""),
                "poi_id": poi.get("id", ""),
                "city": poi.get("city", ""),
                "address": poi.get("address", ""),
                "duration_min": duration,
                "transport": leg["text"] if index > 0 or period != "上午" else f"从酒店出发，{leg['text']}",
                "transport_cost": round(float(leg.get("cost") or 0), 0),
                "cost": round(float(poi.get("ticket") or 0) * people, 0),
                "tips": tips,
                "indoor": bool(poi.get("indoor")) if poi.get("indoor") is not None else None,
                "location": poi.get("location"),
                "tel": poi.get("tel", ""),
                "open_time": poi.get("open_time", ""),
                "booking": poi.get("booking", ""),
                "schedule_warnings": warnings,
                "sunset": clock(sunset_min) if sunset_min is not None else "",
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
    date_str: str | None = None,
) -> tuple[list[dict[str, Any]], float]:
    """把上午/下午/晚上的景点组排成带时间轴的日程。"""
    starts = dict(PERIOD_START.get(pace, PERIOD_START["适中"]))
    day = _parse_date(date_str)
    sunset_min = _day_sunset(groups, hotel_point, day)
    # 远郊日必须早出发：单程 1.5 小时以上，9 点才动身等于把景点排到下午后半段
    far_km = max(
        (
            haversine_km(hotel_point, p.get("location"))
            for key in ("morning", "afternoon", "evening")
            for p in groups.get(key) or []
            if hotel_point and p.get("location")
        ),
        default=0.0,
    )
    if far_km > 50:
        starts["上午"] = min(starts["上午"], 7 * 60 + 30)
    ordered: list[dict[str, Any]] = []
    cursor = starts["上午"]
    prev = hotel_point

    morning = groups.get("morning") or []
    afternoon = groups.get("afternoon") or []
    evening = groups.get("evening") or []

    acts, end, prev = schedule_period(
        morning, prev, "上午", cursor, pace, people, travel_type, day, sunset_min
    )
    ordered.extend(acts)
    # 午餐 50 分钟；上午收得早就直接接下午，别干等到 14:00
    # （原来写死 starts["下午"]，上午 10:21 结束就要空等 3 个多小时，质检直接判「空档」）
    if morning:
        cursor = min(max(end + 50, 12 * 60), starts["下午"])
    else:
        cursor = starts["下午"]
    acts, end, prev = schedule_period(
        afternoon, prev, "下午", cursor, pace, people, travel_type, day, sunset_min
    )
    ordered.extend(acts)
    cursor = max(starts["晚上"], end + 50)
    acts, end, prev = schedule_period(
        evening, prev, "晚上", cursor, pace, people, travel_type, day, sunset_min
    )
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


def _day_sunset(
    groups: dict[str, list[dict[str, Any]]],
    hotel_point: tuple[float, float] | None,
    day: date | None,
) -> int | None:
    """用当天第一个有坐标的点算日落，取不到坐标就不算。"""
    if day is None:
        return None
    point: tuple[float, float] | None = hotel_point
    for period in ("morning", "afternoon", "evening"):
        for poi in groups.get(period) or []:
            if poi.get("location"):
                point = poi.get("location")
                break
        if point:
            break
    if not point:
        return None
    times = sun_times(point[0], point[1], day)
    return times[1] if times else None


def day_intensity(activities: list[dict[str, Any]], total_km: float) -> str:
    minutes = sum(int(a.get("duration_min") or 0) for a in activities)
    if minutes >= 420 or total_km >= 60:
        return "紧凑"
    if minutes <= 240 and total_km <= 25:
        return "轻松"
    return "适中"
