"""大交通规划：飞机/高铁/自驾方案生成。高铁优先用极速数据实时车次，其余为区间估算。"""

from __future__ import annotations

import math
import re
from datetime import date as date_cls
from typing import Any

import httpx

from app.config import ESTIMATE, settings
from app.tools.train import best_train
from app.utils.geo import haversine_km, parse_location


def _price_range(center: float, spread: float = 0.18) -> tuple[float, float]:
    return (round(center * (1 - spread), -1), round(center * (1 + spread), -1))


def _road_distance(origin_geo: dict[str, Any], dest_geo: dict[str, Any]) -> tuple[float, str]:
    """优先用高德驾车距离，失败则用球面距离×1.35 估算。"""
    if not origin_geo.get("raw_location") or not dest_geo.get("raw_location"):
        straight = haversine_km(origin_geo.get("location"), dest_geo.get("location"))
        return round(straight * 1.35, 1), "球面距离估算"
    try:
        from app.tools.amap import get_amap

        a = get_amap()
        route = a.driving(origin_geo["raw_location"], dest_geo["raw_location"])
        if route and route.get("distance_km"):
            return float(route["distance_km"]), "高德驾车路径"
    except Exception:
        pass
    straight = haversine_km(origin_geo.get("location"), dest_geo.get("location"))
    return round(straight * 1.35, 1), "球面距离估算"


class FeizhuClient:
    """飞猪 AI API 适配层。

    飞猪开放平台的班次查询接口需要具体的网关地址与鉴权方式，
    本项目预留 `FEIZHU_BASE_URL`，未配置时自动回退到估算模式。
    """

    def __init__(self) -> None:
        self.key = settings.feizhu_key
        self.base_url = settings.feizhu_base_url.rstrip("/") if settings.feizhu_base_url else ""

    @property
    def enabled(self) -> bool:
        return bool(self.key and self.base_url)

    def search_transport(
        self, origin: str, destination: str, date: str, people: int = 1
    ) -> list[dict[str, Any]] | None:
        if not self.enabled:
            return None
        try:
            resp = httpx.post(
                f"{self.base_url}/openapi/transport/search",
                headers={"Authorization": f"Bearer {self.key}", "Content-Type": "application/json"},
                json={"origin": origin, "destination": destination, "date": date, "adults": people},
                timeout=settings.request_timeout,
            )
            resp.raise_for_status()
            payload = resp.json()
            items = payload.get("data") or payload.get("items") or []
            if not isinstance(items, list) or not items:
                return None
            return [
                {
                    "mode": str(it.get("mode") or "航班"),
                    "route": f"{origin} → {destination}",
                    "detail": it.get("detail") or it.get("flightNo") or it.get("trainNo") or "",
                    "depart_time": it.get("departTime", ""),
                    "duration_min": int(float(it.get("durationMin") or 0)),
                    "price": float(it.get("price") or 0),
                    "confidence": "飞猪实时",
                }
                for it in items
            ]
        except Exception:  # noqa: BLE001
            return None


feizhu = FeizhuClient()


def build_long_transport_options(
    origin_geo: dict[str, Any],
    dest_geo: dict[str, Any],
    requirements: dict[str, Any],
) -> list[dict[str, Any]]:
    """基于距离、风格、人数生成往返大交通候选方案（价格/时长为区间估算）。"""
    people = int(requirements.get("people") or 2)
    pref = str(requirements.get("transport_preference") or "不限")
    origin_name = requirements.get("origin", "")
    dest_name = dest_geo.get("city") or dest_geo.get("formatted_address") or ""
    dist, basis = _road_distance(origin_geo, dest_geo)

    options: list[dict[str, Any]] = []

    # 飞机
    if dist >= 500:
        flight_min = int(dist / ESTIMATE["flight_speed_kmh"] * 60 + ESTIMATE["flight_fixed_min"])
        price_center = ESTIMATE["flight_price_base"] + ESTIMATE["flight_price_per_km"] * dist
        lo, hi = _price_range(price_center)
        options.append(
            {
                "mode": "飞机",
                "route": f"{origin_name} ✈ {dest_name}",
                "distance_km": dist,
                "duration_min": flight_min,
                "duration_text": f"约 {flight_min // 60} 小时 {flight_min % 60} 分（含机场流程）",
                "price_per_person": f"¥{lo:.0f}-{hi:.0f}",
                "price_center": round(price_center, -1),
                "notes": "含值机、安检、往返机场时间；建议提前 21-45 天购票",
                "confidence": "估算",
                "basis": basis,
            }
        )

    # 高铁 / 动车
    if dist <= 1900:
        rail_min = int(dist / ESTIMATE["rail_speed_kmh"] * 60 + ESTIMATE["rail_fixed_min"])
        price_center = ESTIMATE["rail_price_per_km"] * dist
        lo, hi = _price_range(price_center, 0.22)
        options.append(
            {
                "mode": "高铁",
                "route": f"{origin_name} ⇄ {dest_name}",
                "distance_km": dist,
                "duration_min": rail_min,
                "duration_text": f"约 {rail_min // 60} 小时 {rail_min % 60} 分（含候车）",
                "price_per_person": f"¥{lo:.0f}-{hi:.0f}（二等座）",
                "price_center": round(price_center, -1),
                "notes": "按 12306 实时余票为准；跨省长途可考虑夜车省一晚住宿",
                "confidence": "估算",
                "basis": basis,
            }
        )

    # 自驾
    if dist <= 1600 and pref in ("自驾", "不限", "自驾优先"):
        drive_min = int(dist / ESTIMATE["drive_speed_kmh"] * 60)
        toll = round(dist * 0.45, -1)
        fuel = round(dist * 0.075 * 7.5, -1)
        options.append(
            {
                "mode": "自驾",
                "route": f"{origin_name} 🚗 {dest_name}",
                "distance_km": dist,
                "duration_min": drive_min,
                "duration_text": f"约 {drive_min // 60} 小时 {drive_min % 60} 分（不含休息）",
                "price_per_person": f"过路费约 ¥{toll:.0f} + 油费约 ¥{fuel:.0f}（整车）",
                "price_center": round((toll + fuel) / max(1, people), -1),
                "notes": "长途建议两人轮换驾驶，每 2 小时休息一次",
                "confidence": "估算",
                "basis": basis,
            }
        )

    # 排序：偏好优先，其次综合时间成本
    weight = {"飞机": 0, "高铁": 1, "自驾": 2}
    if pref.startswith("高铁"):
        weight = {"高铁": 0, "飞机": 1, "自驾": 2}
    elif pref.startswith("自驾"):
        weight = {"自驾": 0, "高铁": 1, "飞机": 2}
    options.sort(key=lambda o: (weight.get(o["mode"], 9), o["duration_min"] + o["price_center"] / 10))

    if options:
        options[0]["recommended"] = True
        options[0]["reason"] = _recommend_reason(options[0], dist, pref, people)
    return options


def _recommend_reason(option: dict[str, Any], dist: float, pref: str, people: int) -> str:
    mode = option["mode"]
    if mode == "飞机":
        return f"{dist:.0f} km 适合飞行，{option['duration_text']}，比自驾省约 {max(0, int(dist / 75 * 60) - option['duration_min']) // 60} 小时。"
    if mode == "高铁":
        return f"{dist:.0f} km 在高铁舒适区，市区到市区、准点率高，适合不想折腾机场的行程。"
    return "自驾灵活，可顺路串联中途城市，但需考虑疲劳驾驶与停车。"


def pick_transport(options: list[dict[str, Any]]) -> dict[str, Any] | None:
    for opt in options:
        if opt.get("recommended"):
            return opt
    return options[0] if options else None


def _train_option(train: dict[str, Any], origin_name: str, dest_name: str, query_date: str) -> dict[str, Any]:
    """把一趟真实车次变成和高铁估值选项同构的 dict，字段名保持一致。"""
    price = float(train["price"])
    return {
        "mode": train.get("type") or "高铁",
        "route": f"{origin_name} ⇄ {dest_name}",
        "detail": f"{train['trainno']} {train['depart']}→{train['arrive']}",
        "train": train,
        "duration_min": 0,
        "duration_text": (
            f"{train['trainno']} {train['depart']}→{train['arrive']}，{train['duration_text']}，"
            f"{train['seat']} ¥{price:.0f}/人"
        ),
        "price_per_person": f"¥{price:.0f}（{train['seat']}）",
        "price_center": round(price, 0),
        "notes": (
            f"{train['from_station']}→{train['to_station']}，{train['seats_text']}；"
            f"12306 实名购票，{query_date} 当日车次"
        ),
        "confidence": "实时",
        "basis": "12306 车次（极速数据）",
        "recommended": True,
        "reason": f"查到 {query_date} 的实际车次 {train['trainno']}，{train['duration_text']}，{train['seat']} ¥{price:.0f}/人。",
    }


def _train_duration(train: dict[str, Any]) -> int:
    text = str(train.get("duration_text") or "")
    hours = re.search(r"(\d+)\s*小时", text)
    minutes = re.search(r"(\d+)\s*分", text)
    return (int(hours.group(1)) * 60 if hours else 0) + (int(minutes.group(1)) if minutes else 0)


def transport_plan(
    origin_geo: dict[str, Any],
    dest_geo: dict[str, Any],
    requirements: dict[str, Any],
    flight_date: str,
) -> dict[str, Any]:
    """完整往返方案：去程 + 返程 + 建议。高铁能用实时车次就用，用不上退回估算。"""
    real = feizhu.search_transport(
        requirements.get("origin", ""), dest_geo.get("city", ""), flight_date, int(requirements.get("people", 2))
    )
    options = build_long_transport_options(origin_geo, dest_geo, requirements)
    best = pick_transport(options)
    people = int(requirements.get("people") or 2)

    origin_name = requirements.get("origin", "")
    dest_name = dest_geo.get("city") or ""
    query_date = flight_date or date_cls.today().isoformat()
    train = best_train(origin_name, dest_name, query_date)
    if train:
        rail = next((o for o in options if o["mode"] == "高铁"), None)
        if rail is None:
            rail = {"mode": "高铁", "distance_km": options[0]["distance_km"] if options else 0}
            options.append(rail)
        rail.update(_train_option(train, origin_name, dest_name, query_date))
        rail["duration_min"] = _train_duration(train)
        # 10 小时内的车次才值得当主推；跨夜慢车只作为信息展示，推荐仍交给原逻辑
        pref = str(requirements.get("transport_preference") or "不限")
        if rail["duration_min"] and rail["duration_min"] <= 600 and not pref.startswith("飞机"):
            for option in options:
                option.pop("recommended", None)
            rail["recommended"] = True
            best = rail
        elif best and best["mode"] == "高铁":
            best = rail

    round_trip_cost = 0.0
    if best:
        round_trip_cost = float(best.get("price_center") or 0) * people * 2
    return {
        "origin": origin_name,
        "destination": dest_name,
        "distance_km": options[0]["distance_km"] if options else 0,
        "options": options,
        "recommended": best,
        "round_trip_estimate": round(round_trip_cost, -1),
        "realtime": real or [],
        "train_realtime": train or None,
        "note": (
            "高铁已用 12306 实时车次与票价"
            if train
            else "航班/车次价格为区间估算，出行前请在 12306 / 飞猪 / 航司官网核实"
        ),
    }
