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
def plan_driving_route(origin_lnglat: str, destination_lnglat: str) -> str:
    """按高德驾车路径计算两点距离、时长与过路费。坐标格式 'lng,lat'。"""
    try:
        route = get_amap().driving(origin_lnglat, destination_lnglat)
    except AmapError as exc:
        return _json({"error": str(exc)})
    return _json(route or {"error": "无可用路线"})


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
    plan_driving_route,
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
