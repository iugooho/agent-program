"""LangChain 工具注册：把底层能力暴露成可被智能体调用的工具。

当前编排中由 research 节点直接调用底层函数（更可控、可缓存）；
如需扩展成 ReAct 智能体，可直接 bind_tools(TOOLS)。
"""

from __future__ import annotations

import json
from typing import Any

from langchain_core.tools import tool

from app.tools.amap import AmapError, get_amap, normalize_poi
from app.tools.gather import collect_city_bundle
from app.tools.train import search_trains
from app.tools.transport import build_long_transport_options


def _json(data: Any) -> str:
    return json.dumps(data, ensure_ascii=False, default=str)


@tool
def search_attractions(city: str, keyword: str = "景点", limit: int = 6) -> str:
    """检索城市景点，返回名称、地址、评分、开放时间、门票参考与坐标。"""
    try:
        raws = get_amap().text_search(keyword, city=city, types="风景名胜", offset=25)
    except AmapError as exc:
        return _json({"error": str(exc)})
    items = [p for p in (normalize_poi(r, city) for r in raws) if p][: max(1, limit)]
    return _json(items)


@tool
def search_hotels(city: str, keyword: str = "酒店", limit: int = 6) -> str:
    """检索城市酒店/民宿，返回位置、评分、人均或每晚参考价。"""
    try:
        raws = get_amap().text_search(keyword, city=city, types="住宿服务", offset=25)
    except AmapError as exc:
        return _json({"error": str(exc)})
    items = [p for p in (normalize_poi(r, city) for r in raws) if p][: max(1, limit)]
    return _json(items)


@tool
def get_city_weather(city: str) -> str:
    """查询城市未来 4 天天气预报（高德天气）。"""
    try:
        amap = get_amap()
        geo = amap.city_center(city)
        if not geo:
            return _json({"error": f"未找到城市：{city}"})
        weather = amap.weather(geo["adcode"])
        return _json({"city": geo.get("city"), "casts": (weather or {}).get("casts", [])})
    except AmapError as exc:
        return _json({"error": str(exc)})


@tool
def geocode_place(name: str, city: str = "") -> str:
    """把地名/店名/景点名解析成经纬度，用于路径规划前定位。city 传城市名可提高准确率。"""
    try:
        geo = get_amap().geocode(name, city=city or None)
    except AmapError as exc:
        return _json({"error": str(exc)})
    if not geo:
        return _json({"error": f"未找到地点：{name}"})
    return _json(
        {
            "name": name,
            "lnglat": geo.get("raw_location"),
            "address": geo.get("formatted_address"),
            "city": geo.get("city"),
            "adcode": geo.get("adcode"),
        }
    )


@tool
def plan_driving_route(
    origin_lnglat: str,
    destination_lnglat: str,
    strategy: int = 32,
    alternative_route: int = 0,
) -> str:
    """驾车路径规划：两点之间开车的距离、耗时、过路费、红绿灯数与分步指引。

    坐标格式 'lng,lat'。strategy 32 为高德推荐（0 速度优先 / 1 费用优先 / 2 常规最快 /
    33 躲避拥堵 / 35 不走高速 …）；alternative_route 填 1~3 可返回多方案。
    """
    try:
        route = get_amap().driving_v5(
            origin_lnglat, destination_lnglat, strategy=strategy, alternative_route=alternative_route
        )
    except AmapError as exc:
        return _json({"error": str(exc)})
    return _json(route or {"error": "无可用路线"})


@tool
def plan_walking_route(origin_lnglat: str, destination_lnglat: str) -> str:
    """步行路径规划：两点之间步行的距离、耗时与分步指引。坐标格式 'lng,lat'。"""
    try:
        route = get_amap().walking_v5(origin_lnglat, destination_lnglat)
    except AmapError as exc:
        return _json({"error": str(exc)})
    return _json(route or {"error": "无可用步行路线"})


@tool
def plan_bicycling_route(origin_lnglat: str, destination_lnglat: str) -> str:
    """骑行（自行车）路径规划：两点之间骑行的距离、耗时与分步指引。坐标格式 'lng,lat'。"""
    try:
        route = get_amap().bicycling_v5(origin_lnglat, destination_lnglat)
    except AmapError as exc:
        return _json({"error": str(exc)})
    return _json(route or {"error": "无可用骑行路线"})


@tool
def plan_electrobike_route(origin_lnglat: str, destination_lnglat: str) -> str:
    """电动车路径规划：两点之间骑电动车的距离、耗时与分步指引。坐标格式 'lng,lat'。"""
    try:
        route = get_amap().electrobike_v5(origin_lnglat, destination_lnglat)
    except AmapError as exc:
        return _json({"error": str(exc)})
    return _json(route or {"error": "无可用电动车路线"})


@tool
def plan_transit_route(
    origin_lnglat: str,
    destination_lnglat: str,
    city: str,
    destination_city: str = "",
    strategy: int = 0,
) -> str:
    """公交/地铁路径规划：两点之间的乘车方案（线路名、上下车站、票价、步行接驳与总耗时）。

    city / destination_city 传中文城市名（同城只填 city）；strategy 0 推荐、1 最经济、
    2 最少换乘、3 最少步行。坐标格式 'lng,lat'。
    """
    try:
        amap = get_amap()
        city_code = amap.citycode(city)
        if not city_code:
            return _json({"error": f"未解析到城市编码：{city}"})
        dest_code = city_code
        if destination_city and destination_city != city:
            dest_code = amap.citycode(destination_city) or city_code
        route = amap.transit_v5(
            origin_lnglat,
            destination_lnglat,
            city_code,
            city2=dest_code,
            strategy=strategy,
        )
    except AmapError as exc:
        return _json({"error": str(exc)})
    return _json(route or {"error": "无可用公交方案"})


@tool
def estimate_long_transport(origin_city: str, destination_city: str, people: int = 2, preference: str = "不限") -> str:
    """估算两城之间的飞机/高铁/自驾方案与价格区间。"""
    try:
        amap = get_amap()
        a = amap.city_center(origin_city)
        b = amap.city_center(destination_city)
        if not a or not b:
            return _json({"error": "城市解析失败"})
        options = build_long_transport_options(
            a, b, {"people": people, "transport_preference": preference, "origin": origin_city}
        )
        return _json(options)
    except AmapError as exc:
        return _json({"error": str(exc)})


@tool
def search_train_tickets(origin_city: str, destination_city: str, date: str) -> str:
    """查两城之间某天的火车/高铁实时车次（时刻、历时、余票、票价）。date 格式 YYYY-MM-DD。"""
    trains = search_trains(origin_city, destination_city, date, limit=5)
    if not trains:
        return _json({"available": False, "note": "未取得实时车次，请按里程估算或让用户查 12306"})
    return _json({"available": True, "trains": trains})


@tool
def collect_city_info(city: str, keywords: str = "") -> str:
    """一次性采集城市景点、酒店、美食、天气与紧急信息（较重，建议每城调用一次）。"""
    bundle = collect_city_bundle(city, [k for k in keywords.split(",") if k])
    return _json(
        {
            "city": bundle.get("name"),
            "attractions": bundle.get("attractions", [])[:8],
            "hotels": bundle.get("hotels", [])[:5],
            "foods": bundle.get("foods", [])[:6],
            "weather": (bundle.get("weather") or {}).get("casts", []),
            "notes": bundle.get("notes", [])[:4],
            "source": bundle.get("source"),
        }
    )


TOOLS = [
    search_attractions,
    search_hotels,
    get_city_weather,
    geocode_place,
    plan_driving_route,
    plan_walking_route,
    plan_bicycling_route,
    plan_electrobike_route,
    plan_transit_route,
    estimate_long_transport,
    search_train_tickets,
    collect_city_info,
]

TOOL_MAP = {t.name: t for t in TOOLS}


def execute_tool(name: str, args: dict[str, Any]) -> str:
    tool_obj = TOOL_MAP.get(name)
    if not tool_obj:
        return _json({"error": f"未知工具：{name}"})
    return tool_obj.invoke(args)
