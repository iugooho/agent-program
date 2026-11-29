"""地理计算：坐标解析、球面距离、市内通勤估算、就近排序。"""

from __future__ import annotations

import math
from typing import Any, Iterable, Sequence

from app.config import ESTIMATE

Point = tuple[float, float]


def parse_location(value: Any) -> Point | None:
    """高德坐标 'lng,lat' -> (lng, lat)。"""
    if isinstance(value, (tuple, list)) and len(value) >= 2:
        try:
            return (float(value[0]), float(value[1]))
        except Exception:
            return None
    if isinstance(value, str) and "," in value:
        parts = value.split(",")
        try:
            return (float(parts[0]), float(parts[1]))
        except Exception:
            return None
    return None


def format_location(point: Point | None) -> str:
    if not point:
        return ""
    return f"{point[0]:.6f},{point[1]:.6f}"


def haversine_km(a: Point | None, b: Point | None) -> float:
    if not a or not b:
        return 0.0
    lng1, lat1 = math.radians(a[0]), math.radians(a[1])
    lng2, lat2 = math.radians(b[0]), math.radians(b[1])
    dlng = lng2 - lng1
    dlat = lat2 - lat1
    h = math.sin(dlat / 2) ** 2 + math.cos(lat1) * math.cos(lat2) * math.sin(dlng / 2) ** 2
    return 2 * 6371.0 * math.asin(min(1.0, math.sqrt(h)))


def drive_minutes(km: float, in_city: bool = True) -> int:
    """粗略驾车时长（含红绿灯/堵车缓冲）。"""
    speed = ESTIMATE["city_drive_speed_kmh"] if in_city else ESTIMATE["drive_speed_kmh"]
    return int(round(km / speed * 60 + (6 if in_city else 0)))


def taxi_cost(km: float) -> float:
    return round(ESTIMATE["taxi_start_yuan"] + ESTIMATE["taxi_per_km"] * max(0.0, km), 0)


def walk_minutes(km: float) -> int:
    return int(round(km / 4.5 * 60))


def local_transport_text(km: float) -> str:
    if km <= 0.6:
        return f"步行 {max(3, walk_minutes(km))} 分钟（{km:.1f} km）"
    if km <= 2.0:
        return f"步行/骑行 {max(6, walk_minutes(km))} 分钟（{km:.1f} km）"
    mins = drive_minutes(km)
    cost = taxi_cost(km)
    return f"打车约 {mins} 分钟（{km:.1f} km，约 ¥{cost:.0f}）"


def nearest_neighbor_order(
    items: Sequence[dict[str, Any]],
    start: Point | None = None,
) -> list[dict[str, Any]]:
    """最近邻排序：避免来回折返。items 需含 location 字段。"""
    remaining = list(items)
    if not remaining:
        return []
    ordered: list[dict[str, Any]] = []
    cursor = start if start else (remaining[0].get("location") or (0, 0))
    # 起点很近时，先取离起点最近的点
    while remaining:
        nearest = min(
            remaining,
            key=lambda it: haversine_km(cursor, it.get("location")),
        )
        ordered.append(nearest)
        remaining.remove(nearest)
        cursor = nearest.get("location") or cursor
    return ordered


def two_opt(order: list[dict[str, Any]], start: Point | None) -> list[dict[str, Any]]:
    """2-opt 局部优化，消除明显交叉路线。"""
    if len(order) < 4:
        return order
    points = [start] + [it.get("location") for it in order] if start else [it.get("location") for it in order]

    def total(seq: list[dict[str, Any]]) -> float:
        pts = ([start] if start else []) + [it.get("location") for it in seq]
        return sum(haversine_km(pts[i], pts[i + 1]) for i in range(len(pts) - 1))

    best = order[:]
    improved = True
    rounds = 0
    while improved and rounds < 12:
        improved = False
        rounds += 1
        for i in range(len(best) - 1):
            for j in range(i + 2, len(best)):
                cand = best[:i] + best[i : j + 1][::-1] + best[j + 1 :]
                if total(cand) + 1e-9 < total(best):
                    best = cand
                    improved = True
    return best


def route_legs(
    pois: Iterable[dict[str, Any]], start: Point | None
) -> tuple[list[dict[str, Any]], float]:
    """返回排序后的 POI 序列与总距离（km）。"""
    ordered = nearest_neighbor_order(pois, start)
    ordered = two_opt(ordered, start)
    total = 0.0
    cursor = start
    for poi in ordered:
        total += haversine_km(cursor, poi.get("location"))
        cursor = poi.get("location")
    return ordered, round(total, 1)
