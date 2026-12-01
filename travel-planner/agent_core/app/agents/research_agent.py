"""信息采集智能体：规划检索词 → 调用高德工具 → 模型校核补充。"""

from __future__ import annotations

import json
import time
from typing import Any

from app.llm import LLMError, chat_json
from app.prompts import RESEARCH_ENRICH_SYSTEM, RESEARCH_PLAN_SYSTEM, research_enrich_prompt, research_plan_prompt
from app.tools.gather import collect_research


def _plan_keywords(requirements: dict[str, Any]) -> tuple[dict[str, list[str]], list[str]]:
    trace: list[str] = []
    try:
        data = chat_json(
            RESEARCH_PLAN_SYSTEM,
            research_plan_prompt(requirements),
            temperature=0.2,
            max_tokens=900,
        )
        cities = data.get("cities") or []
        keywords = {
            str(item.get("city")): [str(k) for k in item.get("keywords") or []][:6]
            for item in cities
            if isinstance(item, dict) and item.get("city")
        }
        trace.append(f"[research] 检索计划：{sum(len(v) for v in keywords.values())} 个关键词 / {len(keywords)} 城")
        if keywords:
            return keywords, trace
    except (LLMError, ValueError) as exc:
        trace.append(f"[research] 检索计划生成失败，使用默认关键词：{exc}")

    interests = requirements.get("interests") or []
    defaults = ["古城", "博物馆", "公园", "地标", "夜市"]
    keywords = {city: list(dict.fromkeys(interests + defaults))[:6] for city in requirements.get("destinations", [])}
    return keywords, trace


def _enrich(city_bundle: dict[str, Any], requirements: dict[str, Any]) -> list[str]:
    trace: list[str] = []
    attractions = city_bundle.get("attractions") or []
    if not attractions:
        return trace
    try:
        data = chat_json(
            RESEARCH_ENRICH_SYSTEM,
            research_enrich_prompt(
                city_bundle.get("name", ""),
                attractions[:12],
                season_note=f"出发日期 {requirements.get('start_date')}，"
                f"节奏 {requirements.get('pace')}，风格 {requirements.get('travel_type')}",
            ),
            temperature=0.2,
            max_tokens=2600,
        )
    except (LLMError, ValueError) as exc:
        trace.append(f"[research] {city_bundle.get('name')} 信息校核失败：{exc}")
        return trace

    pois = data.get("pois") or {}
    updated = 0
    for poi in attractions:
        info = pois.get(poi.get("id")) or pois.get(poi.get("name"))
        if not isinstance(info, dict):
            continue
        for key in ("ticket", "duration_min", "booking", "highlights", "indoor", "best_time"):
            if key in info and info[key] not in ("", None):
                poi[key] = info[key]
        updated += 1
    city_bundle["weather_note"] = str(data.get("city_weather_note") or "")
    city_bundle["notes"] = list(dict.fromkeys((city_bundle.get("notes") or []) + list(data.get("city_tips") or [])))[:10]
    city_bundle["enriched"] = updated
    trace.append(f"[research] {city_bundle.get('name')}：校核 {updated} 个景点（门票/时长/预约）")
    return trace


def run(state: dict[str, Any]) -> dict[str, Any]:
    requirements = state.get("requirements") or {}
    trace: list[str] = []
    keywords, plan_trace = _plan_keywords(requirements)
    trace.extend(plan_trace)

    started_at = time.perf_counter()
    research = collect_research(requirements, keywords)
    elapsed_ms = max(0, int((time.perf_counter() - started_at) * 1000))
    for city in research.get("cities", []):
        trace.append(
            f"[research] {city.get('name')}：景点 {len(city.get('attractions') or [])} 个 / "
            f"住宿 {len(city.get('hotels') or [])} 家 / 餐饮 {len(city.get('foods') or [])} 家 / "
            f"天气 {'有' if (city.get('weather') or {}).get('casts') else '无'}"
        )
        trace.extend(_enrich(city, requirements))

    for err in research.get("errors") or []:
        trace.append(f"[research] ⚠ {err}")

    known_ticket = sum(
        1
        for c in research.get("cities", [])
        for p in c.get("attractions", [])
        if p.get("ticket") not in (None, "")
    )
    trace.append(f"[research] 完成：门票信息覆盖 {known_ticket} 个景点")
    research["keywords"] = keywords
    errors = list(research.get("errors") or [])
    tool_calls = [{
        "name": "research.collect",
        "round": 1,
        "status": "degraded" if errors else "ok",
        "ms": elapsed_ms,
        "reason": "；".join(errors)[:512],
        "output": json.dumps({
            "cities": [c.get("name") for c in research.get("cities", [])],
            "attractions": sum(len(c.get("attractions") or []) for c in research.get("cities", [])),
            "errors": errors,
        }, ensure_ascii=False)[:480],
    }]
    return {"research": research, "trace": trace, "tool_calls": tool_calls}
