"""高德地图 Web 服务 API 封装：地理编码、POI 检索、天气、路径规划。"""

from __future__ import annotations

import json
import time
from typing import Any

import httpx

from app.config import settings
from app.storage.cache import cache
from app.tools import java_bridge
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
        # 首选经 Java 代理取数：Key 只留在 Java 一处，限流与溯源也统一；
        # Java 不可达时落回本地直连，桥不是单点
        proxied = java_bridge.amap_proxy(path, clean) if java_bridge.enabled() else None
        if proxied is not None:
            if str(proxied.get("status")) != "1":
                raise AmapError(f"高德接口返回错误：{proxied.get('info')}（{path}）")
            cache.set(namespace, cache_key, proxied)
            return proxied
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

    # ------------------------------------------------------------------
    # 路径规划 2.0（v5）：驾车 / 步行 / 骑行 / 电动车 / 公交
    # 与上面的 v3 老接口并存：v3 只给"两点距离"做里程估算，
    # v5 带 cost（耗时、过路费、打车费）、多方案与分步指引，供智能体回答"怎么走"。
    # ------------------------------------------------------------------
    V5_ROUTE = {
        "driving": "/v5/direction/driving",
        "walking": "/v5/direction/walking",
        "bicycling": "/v5/direction/bicycling",
        "electrobike": "/v5/direction/electrobike",
    }

    def citycode(self, city_name: str) -> str | None:
        """城市名 -> 高德 citycode（公交路径规划必填，如成都 028）。"""
        data = self._get(
            "/v3/config/district",
            {"keywords": city_name, "subdistrict": 0, "extensions": "base"},
            "geo",
            TTL["geo"],
        )
        districts = data.get("districts") or []
        if not districts:
            return None
        code = str(districts[0].get("citycode") or "").strip()
        return code or None

    def _route_v5(
        self,
        mode: str,
        origin: str,
        destination: str,
        extra: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        params: dict[str, Any] = {
            "origin": origin,
            "destination": destination,
            "show_fields": "cost",
        }
        params.update(extra or {})
        return self._get(self.V5_ROUTE[mode], params, "route", TTL["route"])

    @staticmethod
    def _path_summary(path: dict[str, Any]) -> dict[str, Any]:
        """把 v5 的一条方案压成智能体能直接读的摘要。"""
        cost = path.get("cost") or {}
        distance = _num(path.get("distance")) or 0.0
        duration = _num(cost.get("duration")) or _num(path.get("duration")) or 0.0
        steps = []
        for step in (path.get("steps") or [])[:8]:
            step_cost = step.get("cost") or {}
            steps.append(
                {
                    "instruction": step.get("instruction"),
                    "road": step.get("road_name") or step.get("road") or "",
                    "distance_m": _num(step.get("step_distance")),
                    "duration_s": _num(step_cost.get("duration")),
                    "action": (step.get("navi") or {}).get("action") or "",
                }
            )
        return {
            "distance_km": round(distance / 1000, 1),
            "duration_min": int(round(duration / 60)),
            "tolls": _num(cost.get("tolls")),
            "traffic_lights": _num(cost.get("traffic_lights")),
            "steps": steps,
        }

    def _two_point_route(
        self,
        mode: str,
        origin: str,
        destination: str,
        extra: dict[str, Any] | None = None,
    ) -> dict[str, Any] | None:
        data = self._route_v5(mode, origin, destination, extra)
        route = data.get("route") or {}
        paths = route.get("paths") or []
        if not paths:
            return None
        return {
            "mode": mode,
            "origin": route.get("origin"),
            "destination": route.get("destination"),
            "taxi_cost": _num(route.get("taxi_cost")),
            "path_count": len(paths),
            "best": self._path_summary(paths[0]),
            "paths": [self._path_summary(p) for p in paths[:3]],
        }

    def driving_v5(
        self,
        origin: str,
        destination: str,
        strategy: int = 32,
        alternative_route: int = 0,
    ) -> dict[str, Any] | None:
        """驾车路径 2.0。strategy 32 为高德推荐，alternative_route 1~3 返回多方案。"""
        extra: dict[str, Any] = {"strategy": int(strategy)}
        if alternative_route:
            extra["alternative_route"] = int(alternative_route)
        result = self._two_point_route("driving", origin, destination, extra)
        if result:
            result["mode"] = "驾车"
        return result

    def walking_v5(self, origin: str, destination: str) -> dict[str, Any] | None:
        """步行路径 2.0。"""
        result = self._two_point_route("walking", origin, destination)
        if result:
            result["mode"] = "步行"
        return result

    def bicycling_v5(self, origin: str, destination: str) -> dict[str, Any] | None:
        """骑行（自行车）路径 2.0。"""
        result = self._two_point_route("bicycling", origin, destination)
        if result:
            result["mode"] = "骑行"
        return result

    def electrobike_v5(self, origin: str, destination: str) -> dict[str, Any] | None:
        """电动车路径 2.0。"""
        result = self._two_point_route("electrobike", origin, destination)
        if result:
            result["mode"] = "电动车"
        return result

    def transit_v5(
        self,
        origin: str,
        destination: str,
        city1: str,
        city2: str | None = None,
        strategy: int = 0,
    ) -> dict[str, Any] | None:
        """公交路径 2.0（含地铁、步行接驳）。city1/city2 为 citycode。"""
        data = self._get(
            "/v5/direction/transit/integrated",
            {
                "origin": origin,
                "destination": destination,
                "city1": city1,
                "city2": city2 or city1,
                "strategy": int(strategy),
                "show_fields": "cost",
            },
            "route",
            TTL["route"],
        )
        route = data.get("route") or {}
        transits = route.get("transits") or []
        options = []
        for transit in transits[:3]:
            cost = transit.get("cost") or {}
            legs = []
            for segment in transit.get("segments") or []:
                walking = segment.get("walking") or {}
                lines = (segment.get("bus") or {}).get("buslines") or []
                if lines:
                    line = lines[0]
                    legs.append(
                        {
                            "type": "bus",
                            "line": line.get("name"),
                            "departure_stop": (line.get("departure_stop") or {}).get("name"),
                            "arrival_stop": (line.get("arrival_stop") or {}).get("name"),
                            "stops": _num(line.get("via_num")),
                        }
                    )
                elif walking:
                    walk_cost = walking.get("cost") or {}
                    legs.append(
                        {
                            "type": "walk",
                            "distance_m": _num(walking.get("distance")),
                            "duration_min": int(round((_num(walk_cost.get("duration")) or 0) / 60)),
                        }
                    )
            options.append(
                {
                    "distance_km": round((_num(transit.get("distance")) or 0) / 1000, 1),
                    "duration_min": int(round((_num(cost.get("duration")) or 0) / 60)),
                    "walking_m": _num(transit.get("walking_distance")),
                    "fare_yuan": _num(cost.get("transit_fee")),
                    "legs": legs,
                }
            )
        if not options:
            return None
        return {
            "mode": "公交/地铁",
            "city1": city1,
            "city2": city2 or city1,
            "option_count": len(options),
            "best": options[0],
            "options": options,
        }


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
