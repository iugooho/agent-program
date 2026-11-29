"""信息采集：景点 / 住宿 / 美食 / 天气 / 紧急信息 / 城际交通。"""

from __future__ import annotations

import re
from datetime import datetime
from typing import Any

from app.config import settings
from app.schemas import trip_dates
from app.tools.amap import AmapError, get_amap, normalize_poi
from app.tools.fallback import llm_city_bundle
from app.tools.hotel import rank_hotels
from app.tools.transport import transport_plan
from app.utils.geo import parse_location

JUNK_MARKERS = (
    "停车场", "售票", "游客中心", "服务中心", "入口", "出口", "卫生间", "厕所",
    "充电站", "加油站", "取款", "银行", "便利店", "招聘", "售楼",
)

TYPE_WEIGHT = (
    ("风景名胜", 10),
    ("博物馆", 8),
    ("公园", 5),
    ("寺庙", 6),
    ("古城", 9),
    ("古镇", 9),
)


def _norm_name(name: str) -> str:
    name = re.sub(r"[（(].*?[)）]", "", name)
    for suffix in ("风景名胜区", "风景区", "景区", "旅游区"):
        name = name.replace(suffix, "")
    return name.strip()


def _is_junk(name: str, type_str: str) -> bool:
    text = f"{name} {type_str}"
    return any(marker in text for marker in JUNK_MARKERS)


def _attr_score(poi: dict[str, Any], keywords: list[str]) -> float:
    rating = float(poi.get("rating") or 4.2)
    score = rating * 12
    text = f"{poi.get('name','')} {poi.get('type','')}"
    for marker, weight in TYPE_WEIGHT:
        if marker in text:
            score += weight
            break
    if poi.get("open_time"):
        score += 4
    if poi.get("tel"):
        score += 2
    for kw in keywords:
        if kw and kw in str(poi.get("name", "")):
            score += 6
    return score


def _dedupe(items: list[dict[str, Any]]) -> list[dict[str, Any]]:
    seen_ids: set[str] = set()
    seen_names: set[str] = set()
    out: list[dict[str, Any]] = []
    for item in items:
        pid = item.get("id")
        key = _norm_name(item.get("name", ""))
        if not key:
            continue
        if pid and pid in seen_ids:
            continue
        if key in seen_names:
            continue
        if pid:
            seen_ids.add(pid)
        seen_names.add(key)
        out.append(item)
    return out


def _merge_notes(city_short: str) -> list[str]:
    notes: list[str] = []
    general = settings.city_notes.get("_general") or {}
    city = settings.city_notes.get(city_short) or {}
    notes.extend(general.get("tips") or [])
    notes.extend(city.get("tips") or [])
    return notes


def collect_city_bundle(
    city_name: str,
    keywords: list[str] | None = None,
    requirements: dict[str, Any] | None = None,
    limit: int = 14,
) -> dict[str, Any]:
    """采集单城市的景点、酒店、美食、天气、紧急信息。"""
    requirements = requirements or {}
    keywords = [k for k in (keywords or []) if k][:6]
    amap = get_amap()

    try:
        geo = amap.city_center(city_name)
    except AmapError as exc:
        return llm_city_bundle(city_name, requirements, keywords) | {"error": str(exc)}
    if not geo:
        return llm_city_bundle(city_name, requirements, keywords) | {"error": f"高德未找到城市：{city_name}"}

    display_city = geo.get("city") or city_name
    adcode = geo.get("adcode") or ""
    center = geo.get("location")
    center_lnglat = geo.get("raw_location") or ""

    # ---- 景点 ----
    queries = ["景点", "古城", "古镇", "博物馆", "公园"] + keywords
    raw_attrs: list[dict[str, Any]] = []
    for kw in list(dict.fromkeys(queries))[:7]:
        try:
            raws = amap.text_search(kw, city=adcode, types="风景名胜", offset=25)
        except AmapError:
            continue
        for raw in raws:
            poi = normalize_poi(raw, display_city)
            if not poi or _is_junk(poi["name"], poi["type"]):
                continue
            if poi.get("typecode", "").startswith("1102"):  # 公园广场类权重低但不排除
                pass
            poi["matched_keyword"] = kw
            raw_attrs.append(poi)

    attrs = _dedupe(raw_attrs)
    for poi in attrs:
        poi["score"] = round(_attr_score(poi, keywords), 1)
    attrs.sort(key=lambda p: p.get("score", 0), reverse=True)
    attrs = attrs[:limit]

    # ---- 住宿 ----
    raw_hotels: list[dict[str, Any]] = []
    for kw in ("酒店", "民宿"):
        try:
            raws = amap.text_search(kw, city=adcode, types="住宿服务", offset=25)
        except AmapError:
            continue
        for raw in raws:
            poi = normalize_poi(raw, display_city)
            if poi and not _is_junk(poi["name"], poi["type"]):
                raw_hotels.append(poi)
    hotels = _dedupe(raw_hotels)
    anchor = attrs[0].get("location") if attrs else center
    hotels = rank_hotels(hotels, anchor, requirements, limit=8)

    # ---- 美食 ----
    raw_foods: list[dict[str, Any]] = []
    for kw in ("餐厅", "小吃", "特色菜"):
        try:
            raws = amap.text_search(kw, city=adcode, types="餐饮服务", offset=25)
        except AmapError:
            continue
        for raw in raws:
            poi = normalize_poi(raw, display_city)
            if poi and not _is_junk(poi["name"], poi["type"]):
                raw_foods.append(poi)
    foods = _dedupe(raw_foods)[:30]

    # ---- 天气 ----
    weather: dict[str, Any] = {"casts": []}
    if adcode:
        try:
            weather = amap.weather(adcode) or {"casts": []}
        except AmapError:
            weather = {"casts": []}

    # ---- 紧急信息 ----
    emergency = {"hospitals": [], "police": []}
    if center_lnglat:
        for key, kw, types in (
            ("hospitals", "医院", "医疗保健服务"),
            ("police", "派出所", "政府机构及社会团体"),
        ):
            try:
                raws = amap.around_search(center_lnglat, kw, radius=6000, types=types, offset=5)
            except AmapError:
                continue
            for raw in raws[:2]:
                poi = normalize_poi(raw, display_city)
                if poi:
                    emergency[key].append(
                        {"name": poi["name"], "address": poi["address"], "tel": poi["tel"] or "110/120"}
                    )

    short = display_city.replace("市", "").replace("地区", "")
    return {
        "name": display_city,
        "input_name": city_name,
        "adcode": adcode,
        "center": center,
        "center_lnglat": center_lnglat,
        "attractions": attrs,
        "hotels": hotels,
        "foods": foods,
        "weather": weather,
        "emergency": emergency,
        "notes": _merge_notes(short),
        "source": "高德地图",
        "error": "",
    }


def collect_research(
    requirements: dict[str, Any],
    city_keywords: dict[str, list[str]] | None = None,
    progress=None,
) -> dict[str, Any]:
    """多城市信息汇总 + 往返大交通 + 城际交通。"""
    city_keywords = city_keywords or {}
    amap = get_amap()
    errors: list[str] = []
    cities: list[dict[str, Any]] = []

    origin_geo = None
    try:
        origin_geo = amap.city_center(requirements.get("origin") or settings.default_origin)
    except AmapError as exc:
        errors.append(f"出发地解析失败：{exc}")

    destinations = requirements.get("destinations") or []
    for idx, city in enumerate(destinations):
        if progress:
            progress(f"采集 {city} 的景点/住宿/美食/天气…")
        bundle = collect_city_bundle(
            city,
            city_keywords.get(city, []),
            requirements,
            limit=max(12, min(20, int(requirements.get("days", 3)) * 3)),
        )
        if bundle.get("error"):
            errors.append(f"{city}: {bundle['error']}")
        cities.append(bundle)

    # ---- 城际交通 ----
    intercity: list[dict[str, Any]] = []
    for i in range(len(cities) - 1):
        a, b = cities[i], cities[i + 1]
        if not a.get("center") or not b.get("center"):
            continue
        intercity.append(
            _intercity_leg(a, b, requirements)
        )

    # ---- 往返大交通 ----
    long_transport: dict[str, Any] = {}
    if origin_geo and cities and cities[0].get("center"):
        long_transport = transport_plan(
            origin_geo, _bundle_geo(cities[0]), requirements, requirements.get("start_date", "")
        )
        # 返程按最后一天算，单城也要查，否则预算里只有单程
        if cities[-1].get("center"):
            back_date = requirements.get("start_date", "")
            dates = trip_dates(back_date, int(requirements.get("days") or 1))
            if dates:
                back_date = dates[-1]
            back_req = dict(requirements, origin=cities[-1].get("name", ""))
            back = transport_plan(_bundle_geo(cities[-1]), origin_geo, back_req, back_date)
            long_transport["return"] = back.get("recommended")
            long_transport["return_options"] = back.get("options", [])
        long_transport["destination"] = cities[0].get("name", "")

    return {
        "generated_at": datetime.now().isoformat(timespec="seconds"),
        "origin": origin_geo,
        "cities": cities,
        "intercity": intercity,
        "long_transport": long_transport,
        "errors": errors,
        "source_note": "景点/住宿/餐饮/天气/距离来自高德地图开放平台；门票与开放时间为参考值，出行前需在官方渠道核实。",
    }


def _bundle_geo(city: dict[str, Any]) -> dict[str, Any]:
    """把城市采集结果转成地理编码结构，供交通估算使用。"""
    return {
        "location": city.get("center"),
        "raw_location": city.get("center_lnglat"),
        "city": city.get("name"),
        "adcode": city.get("adcode"),
    }


def _intercity_leg(a: dict[str, Any], b: dict[str, Any], requirements: dict[str, Any]) -> dict[str, Any]:
    from app.tools.transport import build_long_transport_options

    options = build_long_transport_options(_bundle_geo(a), _bundle_geo(b), requirements)
    best = options[0] if options else None
    return {
        "from": a.get("name"),
        "to": b.get("name"),
        "distance_km": best.get("distance_km") if best else 0,
        "recommended": best,
        "options": options,
    }
