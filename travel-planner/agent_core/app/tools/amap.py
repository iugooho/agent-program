"""高德地图 Web 服务 API 封装：地理编码、POI 检索、天气、路径规划。"""

from __future__ import annotations

import json
import time
from typing import Any

import httpx

from app.config import settings
from app.storage.cache import cache
from app.utils.geo import format_location, haversine_km, parse_location


class AmapError(RuntimeError):
    """高德接口异常。"""


TTL = {
    "geo": 60 * 60 * 24 * 30,
    "poi": 60 * 60 * 24 * 7,
    "weather": 60 * 60 * 3,
    "route": 60 * 60 * 12,
}


def _num(value: Any) -> float | None:
    try:
        if value in (None, "", [], "[]"):
            return None
        return float(value)
    except Exception:
        return None


class AmapClient:
    BASE = "https://restapi.amap.com"

    def __init__(self, key: str | None = None, timeout: float | None = None) -> None:
        self.key = key or settings.amap_key
        if not self.key:
            raise AmapError("未配置 AMAP_API_KEY")
        self.timeout = timeout or settings.request_timeout
        self._http = httpx.Client(timeout=self.timeout, headers={"User-Agent": "TripPlannerAgent/1.0"})

    # ------------------------------------------------------------------
    def _get(self, path: str, params: dict[str, Any], namespace: str, ttl: int) -> dict[str, Any]:
        clean = {k: v for k, v in params.items() if v not in (None, "")}
        cache_key = path + "?" + json.dumps(clean, ensure_ascii=False, sort_keys=True)
        hit = cache.get(namespace, cache_key, ttl)
        if hit is not None:
            return hit
        payload = {**clean, "key": self.key, "output": "json"}
        for attempt in range(2):
            try:
                resp = self._http.get(f"{self.BASE}{path}", params=payload)
                resp.raise_for_status()
                data = resp.json()
                break
            except Exception as exc:  # noqa: BLE001
                if attempt == 1:
                    raise AmapError(f"高德请求失败：{path} -> {exc}") from exc
                time.sleep(0.8)
        if str(data.get("status")) != "1":
            raise AmapError(f"高德接口返回错误：{data.get('info')}（{path}）")
        cache.set(namespace, cache_key, data)
        return data

    # ------------------------------------------------------------------
    def geocode(self, address: str, city: str | None = None) -> dict[str, Any] | None:
        data = self._get(
            "/v3/geocode/geo",
            {"address": address, "city": city or ""},
            "geo",
            TTL["geo"],
        )
        items = data.get("geocodes") or []
        if not items:
            return None
        first = items[0]
        point = parse_location(first.get("location"))
        return {
            "formatted_address": first.get("formatted_address"),
            "province": first.get("province"),
            "city": first.get("city") or first.get("province"),
            "district": first.get("district"),
            "adcode": first.get("adcode"),
            "level": first.get("level"),
            "location": point,
            "raw_location": first.get("location"),
        }

    def city_center(self, city_name: str) -> dict[str, Any] | None:
        """城市名 -> 中心坐标 + adcode（用于天气与市内检索）。"""
        geo = self.geocode(city_name, city=city_name)
        if not geo:
            geo = self.geocode(city_name + "市")
        return geo

    # ------------------------------------------------------------------
    def weather(self, adcode: str) -> dict[str, Any] | None:
        data = self._get(
            "/v3/weather/weatherInfo",
            {"city": adcode, "extensions": "all"},
            "weather",
            TTL["weather"],
        )
        forecasts = data.get("forecasts") or []
        if not forecasts:
            return None
        f0 = forecasts[0]
        casts = []
        for c in f0.get("casts", []):
            casts.append(
                {
                    "date": c.get("date"),
                    "week": c.get("week"),
                    "day_weather": c.get("dayweather"),
                    "night_weather": c.get("nightweather"),
                    "day_temp": _num(c.get("daytemp")),
                    "night_temp": _num(c.get("nighttemp")),
                    "day_wind": c.get("daywind"),
                    "day_power": c.get("daypower"),
                }
            )
        return {"city": f0.get("city"), "adcode": f0.get("adcode"), "casts": casts}

    # ------------------------------------------------------------------
    def text_search(
        self,
        keywords: str,
        city: str | None = None,
        types: str | None = None,
        page: int = 1,
        offset: int = 25,
        citylimit: bool = True,
    ) -> list[dict[str, Any]]:
        data = self._get(
            "/v3/place/text",
            {
                "keywords": keywords,
                "city": city or "",
                "types": types or "",
                "citylimit": "true" if citylimit else "false",
                "offset": offset,
                "page": page,
                "extensions": "all",
            },
            "poi",
            TTL["poi"],
        )
        return data.get("pois") or []

    def around_search(
        self,
        location: str,
        keywords: str,
        radius: int = 3000,
        types: str | None = None,
        offset: int = 10,
    ) -> list[dict[str, Any]]:
        data = self._get(
            "/v3/place/around",
            {
                "location": location,
                "keywords": keywords,
                "radius": radius,
                "types": types or "",
                "offset": offset,
                "extensions": "all",
            },
            "poi",
            TTL["poi"],
        )
        return data.get("pois") or []

    # ------------------------------------------------------------------
    def driving(self, origin: str, destination: str) -> dict[str, Any] | None:
        data = self._get(
            "/v3/direction/driving",
            {"origin": origin, "destination": destination, "extensions": "base", "strategy": 0},
            "route",
            TTL["route"],
        )
        paths = (data.get("route") or {}).get("paths") or []
        if not paths:
            return None
        p = paths[0]
        return {
            "distance_km": round(float(p.get("distance", 0)) / 1000, 1),
            "duration_min": int(round(float(p.get("duration", 0)) / 60)),
            "tolls": _num(p.get("tolls")),
            "traffic_lights": _num(p.get("traffic_lights")),
        }

    def walking(self, origin: str, destination: str) -> dict[str, Any] | None:
        data = self._get(
            "/v3/direction/walking",
            {"origin": origin, "destination": destination},
            "route",
            TTL["route"],
        )
        paths = (data.get("route") or {}).get("paths") or []
        if not paths:
            return None
        p = paths[0]
        return {
            "distance_km": round(float(p.get("distance", 0)) / 1000, 1),
            "duration_min": int(round(float(p.get("duration", 0)) / 60)),
        }

    def transit(self, origin: str, destination: str, city: str) -> list[dict[str, Any]]:
        data = self._get(
            "/v3/direction/transit/integrated",
            {
                "origin": origin,
                "destination": destination,
                "city": city,
                "cityd": city,
                "extensions": "base",
            },
            "route",
            TTL["route"],
        )
        transits = (data.get("route") or {}).get("transits") or []
        out = []
        for t in transits[:2]:
            segs = t.get("segments") or []
            lines = []
            for seg in segs:
                bus = (seg.get("bus") or {}).get("buslines") or []
                if bus:
                    lines.append(bus[0].get("name", ""))
            out.append(
                {
                    "distance_km": round(float(t.get("distance", 0)) / 1000, 1),
                    "duration_min": int(round(float(t.get("duration", 0)) / 60)),
                    "walking_m": int(float(t.get("walking_distance", 0))),
                    "lines": lines,
                    "cost": _num(t.get("cost")),
                }
            )
        return out


# ----------------------------------------------------------------------
def normalize_poi(raw: dict[str, Any], city: str = "") -> dict[str, Any] | None:
    """把高德原始 POI 归一化成系统内部结构。"""
    location = parse_location(raw.get("location"))
    if not location:
        return None
    biz = raw.get("biz_ext") if isinstance(raw.get("biz_ext"), dict) else {}
    photos = raw.get("photos") if isinstance(raw.get("photos"), list) else []
    name = str(raw.get("name") or "").strip()
    if not name:
        return None
    return {
        "id": str(raw.get("id") or ""),
        "name": name,
        "type": str(raw.get("type") or ""),
        "typecode": str(raw.get("typecode") or ""),
        "address": str(raw.get("address") if isinstance(raw.get("address"), str) else ""),
        "location": location,
        "lnglat": format_location(location),
        "tel": str(raw.get("tel") if isinstance(raw.get("tel"), str) else ""),
        "rating": _num(biz.get("rating")),
        "cost": _num(biz.get("cost")),
        "open_time": str(biz.get("open_time") or ""),
        "business_area": str(biz.get("business_area") or ""),
        "tag": str(biz.get("tag") or ""),
        "city": city,
        "photo": (photos[0].get("url") if photos and isinstance(photos[0], dict) else ""),
        "source": "高德地图",
    }


amap: AmapClient | None = None


def get_amap() -> AmapClient:
    global amap
    if amap is None:
        amap = AmapClient()
    return amap


def distance_km(a: dict[str, Any], b: dict[str, Any]) -> float:
    return haversine_km(parse_location(a.get("location")), parse_location(b.get("location")))
