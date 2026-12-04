"""市内交通精修：用高德路径 2.0 把"打车约 20 分钟"这类估算换成实测。

为什么要单独一层：`route.local_leg` 是纯几何估算，一次规划要跑几十段，
每段都请求高德会拖慢排程、烧配额。这里只挑"值得查"的段（2~12 km 的市内段），
每天最多 2 段、整份行程最多 4 段，命中后写进进程内缓存，`local_leg` 查表即可，
时间轴与费用自动跟着真实值走。

任何异常都静默跳过：排程宁可用估算，也不能因为高德抖动而失败。
"""

from __future__ import annotations

from typing import Any

from app.config import settings
from app.tools.amap import AmapError, get_amap
from app.utils.geo import format_location, haversine_km, parse_location

# (起点坐标, 终点坐标) -> 实测交通段；坐标按 1e-4 聚合，避免浮点尾差导致查不到
_CACHE: dict[tuple[str, str], dict[str, Any]] = {}

# 一次规划内的调用预算，按天重置，避免长行程把配额打满
MAX_CALLS_PER_PLAN = 4
MAX_CALLS_PER_DAY = 2
MIN_KM = 2.0
MAX_KM = 12.0

_state = {"calls": 0}


def reset_budget() -> None:
    _state["calls"] = 0


def _key(point: Any) -> str:
    loc = parse_location(point) if not isinstance(point, str) else parse_location(point)
    if not loc:
        return ""
    return f"{loc[0]:.4f},{loc[1]:.4f}"


def _mode_of(travel_type: str) -> str:
    """把用户的出行方式归成能查哪条高德接口。

    之前不分方式，一律先查公交、查不到再查步行，于是「自驾 10 公里」被写成
    「步行约 136 分钟」、「包车去海东」被写成「地铁/公交 144 分钟」，
    时间轴被撑成一天 11 小时，交通费还只算了 5 块钱。
    """
    text = str(travel_type or "")
    if any(k in text for k in ("公交", "地铁", "巴士", "公共交通")):
        return "transit"
    if any(k in text for k in ("步行", "徒步", "骑行", "自行车")):
        return "walking"
    if any(k in text for k in ("自驾", "包车", "租车", "打车", "出租")):
        return "driving"
    return ""


def lookup(origin: Any, destination: Any, travel_type: str = "") -> dict[str, Any] | None:
    """查实测段（origin/destination 可为 'lng,lat' 字符串或 (lng, lat) 元组）。

    方式对不上就不复用：同一段坐标可能先被公交行程查过，直接套到自驾行程上会算错时间与费用。
    """
    a, b = _key(origin), _key(destination)
    if not a or not b:
        return None
    cached = _CACHE.get((a, b))
    if not cached:
        return None
    mode = _mode_of(travel_type)
    if mode and cached.get("mode") and mode != cached["mode"]:
        return None
    return cached


def _transit_text(route: dict[str, Any]) -> tuple[str, int, float]:
    best = route.get("best") or {}
    minutes = int(best.get("duration_min") or 0)
    fare = float(best.get("fare_yuan") or 0)
    legs = best.get("legs") or []
    names = [str(leg.get("line") or "") for leg in legs if leg.get("type") == "bus"]
    lines = "、".join(name for name in names if name) or (legs[0].get("line") if legs else "") or "公交"
    walk = float(best.get("walking_m") or 0)
    tail = f"，另需步行 {walk / 1000:.1f} km" if walk >= 300 else ""
    return f"地铁/公交 {lines}，约 {minutes} 分钟，¥{fare:.0f}{tail}", minutes, fare


def _walk_text(route: dict[str, Any]) -> tuple[str, int, float]:
    best = route.get("best") or {}
    minutes = int(best.get("duration_min") or 0)
    km = float(best.get("distance_km") or 0)
    return f"步行约 {minutes} 分钟（{km:.1f} km）", minutes, 0.0


def _drive_text(route: dict[str, Any], travel_type: str) -> tuple[str, int, float]:
    best = route.get("best") or {}
    minutes = int(best.get("duration_min") or 0)
    km = float(best.get("distance_km") or 0)
    text = str(travel_type or "")
    if "包车" in text:
        cost = 2.2 * km
    elif "自驾" in text or "租车" in text:
        cost = 0.75 * km
    else:
        cost = 10 + 2.6 * km
    return f"驾车约 {minutes} 分钟（{km:.1f} km，约 ¥{cost:.0f}）", minutes, round(cost, 0)


def prime_local_legs(
    points: list[Any], city_name: str, people: int = 2, travel_type: str = ""
) -> list[str]:
    """为相邻两点预取实测交通，写入缓存。返回可供 trace 展示的说明行。

    按出行方式查对应接口：自驾/包车查驾车、公共交通查公交、步行/骑行查步行。
    方式不明（跟团、空值）时干脆不查——用几何估算比用错方式的数据更接近真相。
    """
    traces: list[str] = []
    if not settings.precise_route_enabled or not settings.has_amap:
        return traces

    mode = _mode_of(travel_type)
    if not mode:
        return traces

    reset_budget()
    amap = None
    city_code: str | None = None
    per_day = 0

    for prev, point in zip(points, points[1:]):
        if per_day >= MAX_CALLS_PER_DAY or _state["calls"] >= MAX_CALLS_PER_PLAN:
            break
        start, end = parse_location(prev), parse_location(point)
        if not start or not end:
            continue
        km = haversine_km(start, end)
        if not (MIN_KM < km <= MAX_KM):
            continue
        key = (_key(start), _key(end))
        if key in _CACHE:
            continue
        try:
            amap = amap or get_amap()
            origin, destination = format_location(start), format_location(end)
            if mode == "transit":
                city_code = city_code or amap.citycode(city_name)
                if not city_code:
                    break
                transit = amap.transit_v5(origin, destination, city_code)
                if not transit:
                    continue
                text, minutes, fare = _transit_text(transit)
                cost = round(fare * max(1, people), 0)
            elif mode == "walking":
                walking = amap.walking_v5(origin, destination)
                if not walking:
                    continue
                text, minutes, _ = _walk_text(walking)
                cost = 0.0
            else:
                driving = amap.driving_v5(origin, destination)
                if not driving:
                    continue
                text, minutes, cost = _drive_text(driving, travel_type)
            _CACHE[key] = {
                "km": km,
                "minutes": minutes,
                "cost": cost,
                "mode": mode,
                "text": f"{text}（高德实测）",
            }
            _state["calls"] += 1
            per_day += 1
            traces.append(f"[route] 实测一段：{_CACHE[key]['text']}")
        except (AmapError, Exception):  # noqa: BLE001 - 高德抖动不应影响排程
            break
    return traces
