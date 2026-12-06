"""信息采集智能体：规划检索词 → 调用高德工具 → 模型校核补充。"""

from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor
from typing import Any

from app.llm import LLMError, chat_json
from app.prompts import (
    RESEARCH_ENRICH_SYSTEM,
    RESEARCH_PLAN_SYSTEM,
    research_enrich_prompt,
    research_plan_prompt,
)
from app.tools import kg
from app.tools.gather import collect_research


def _plan_keywords(requirements: dict[str, Any]) -> tuple[dict[str, list[str]], list[str], str]:
    """生成每城检索词；第三项是"用了兜底"的原因，正常时为空串。"""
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
            return keywords, trace, ""
    except (LLMError, ValueError) as exc:
        trace.append(f"[research] 检索计划生成失败，使用默认关键词：{exc}")
        interests = requirements.get("interests") or []
        defaults = ["古城", "博物馆", "公园", "地标", "夜市"]
        keywords = {city: list(dict.fromkeys(interests + defaults))[:6] for city in requirements.get("destinations", [])}
        return keywords, trace, f"检索词生成不可用，按默认关键词采集：{exc}"

    interests = requirements.get("interests") or []
    defaults = ["古城", "博物馆", "公园", "地标", "夜市"]
    keywords = {city: list(dict.fromkeys(interests + defaults))[:6] for city in requirements.get("destinations", [])}
    return keywords, trace, ""


_CITY_SUFFIX = (
    "白族自治州", "傣族自治州", "彝族自治州", "藏族自治州", "苗族自治州", "哈尼族彝族自治州",
    "壮族自治州", "回族自治州", "朝鲜族自治州", "土家族苗族自治州", "布依族苗族自治州",
    "侗族自治州", "瑶族自治州", "景颇族自治州", "傈僳族自治州", "拉祜族自治州",
    "佤族自治州", "纳西族自治州", "羌族自治州", "自治州", "地区", "市", "盟",
)


def _city_variants(city_name: str) -> list[str]:
    """同一个城市在图谱里可能存成"大理"和"大理白族自治州"两种口径。

    只查一种会漏掉另一批节点（景点多挂俗称、补采的店多挂全称），所以两种都查再合并。
    """
    name = (city_name or "").strip()
    if not name:
        return []
    out = [name]
    for suffix in _CITY_SUFFIX:
        if name.endswith(suffix) and len(name) > len(suffix):
            short = name[: -len(suffix)]
            if short not in out:
                # 简称排在前面：头部景区多挂简称，先占名额才不会被补采的店挤掉
                out.insert(0, short)
            break
    return out


def _query_knowledge(city_name: str) -> tuple[list[dict[str, Any]], str]:
    """查该城的本地知识库条目；返回 (条目, trace)。

    图谱里既有 5A 景区（city 前缀匹配，如"大理"→"大理白族自治州"），
    也有大理语料抽出的地点与关系。拿不到就返回空，不影响高德采集。
    """
    if not city_name or not kg.available():
        return [], ""
    merged: dict[str, dict[str, Any]] = {}
    total = 0
    variants = _city_variants(city_name)
    per_variant = max(1, 12 // max(1, len(variants)))
    for variant in variants:
        try:
            payload = kg.search("", city=variant, limit=per_variant) or {}
        except Exception as exc:  # noqa: BLE001 - 知识库是增强，坏了不能拖垮 research
            return [], f"[research] {city_name} 知识库查询异常：{exc}"
        total += int(payload.get("total") or 0)
        for item in payload.get("items") or []:
            key = str(item.get("nodeKey") or item.get("name") or "")
            if key and key not in merged:
                merged[key] = item
    if not merged:
        return [], f"[research] {city_name} 知识库未返回结果（跳过）"
    # 进 state 的内容会被写进 checkpoint，字段按"够用"裁：描述只留前 160 字
    items = [
        {
            "nodeKey": item.get("nodeKey"),
            "name": item.get("name"),
            "type": item.get("type"),
            "province": item.get("province"),
            "city": item.get("city"),
            "degree": item.get("degree"),
            "description": (item.get("description") or "")[:160],
        }
        for item in list(merged.values())[:12]
        if item.get("name")
    ]
    if not items:
        return [], f"[research] {city_name} 知识库无匹配条目"
    return items, f"[research] {city_name} 知识库命中 {len(items)}/{total or len(items)} 条"


def _enrich(city_bundle: dict[str, Any], requirements: dict[str, Any]) -> tuple[list[str], str]:
    """模型校核门票/时长；第二项是失败原因，正常时为空串。"""
    trace: list[str] = []
    attractions = city_bundle.get("attractions") or []
    if not attractions:
        return trace, ""
    try:
        data = chat_json(
            RESEARCH_ENRICH_SYSTEM,
            research_enrich_prompt(
                city_bundle.get("name", ""),
                attractions[:12],
                season_note=f"出发日期 {requirements.get('start_date')}，"
                f"节奏 {requirements.get('pace')}，风格 {requirements.get('travel_type')}",
                knowledge=city_bundle.get("knowledge") or None,
            ),
            temperature=0.2,
            max_tokens=2600,
        )
    except (LLMError, ValueError) as exc:
        trace.append(f"[research] {city_bundle.get('name')} 信息校核失败：{exc}")
        return trace, f"{city_bundle.get('name')}门票/时长未校核：{exc}"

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
    return trace, ""


def run(state: dict[str, Any]) -> dict[str, Any]:
    requirements = state.get("requirements") or {}
    trace: list[str] = []
    degraded: list[str] = []
    keywords, plan_trace, plan_reason = _plan_keywords(requirements)
    trace.extend(plan_trace)
    if plan_reason:
        degraded.append(plan_reason)

    research = collect_research(requirements, keywords)
    cities = research.get("cities", [])
    # 知识库命中另记一条"伪工具调用"：右栏要知道这次查到了什么，
    # 而这里的查询走的是 Python 直连，不经过模型工具循环，engine 补发不了事件
    kb_calls: list[dict[str, Any]] = []
    for city in cities:
        # 知识库是本地图谱，先查再交给模型校核：命中条目会作为"本地招牌"参照进 prompt
        knowledge, kb_trace = _query_knowledge(city.get("name", ""))
        city["knowledge"] = knowledge
        if knowledge:
            kb_calls.append(
                {
                    "name": "query_knowledge",
                    "round": 1,
                    "status": "ok",
                    "ms": 0,
                    "args": f"city={city.get('name')}",
                    "output": f"{len(knowledge)} 条",
                    "knowledge": {
                        "hits": [
                            {
                                "key": item.get("nodeKey") or "",
                                "name": item.get("name") or "",
                                "type": item.get("type") or "",
                                "city": item.get("city") or "",
                                "summary": (item.get("description") or "")[:120],
                            }
                            for item in knowledge
                        ],
                        "total": len(knowledge),
                    },
                }
            )
        if kb_trace:
            trace.append(kb_trace)
        trace.append(
            f"[research] {city.get('name')}：景点 {len(city.get('attractions') or [])} 个 / "
            f"住宿 {len(city.get('hotels') or [])} 家 / 餐饮 {len(city.get('foods') or [])} 家 / "
            f"天气 {'有' if (city.get('weather') or {}).get('casts') else '无'}"
        )

    # 各城富化互不依赖，串行跑等于把 N 次模型延迟相加；
    # 多城行程里这一项能省掉 (N-1) 个模型的等待时间。结果按原顺序收口，保证 trace 可复现。
    def _safe_enrich(city: dict[str, Any]) -> tuple[list[str], str]:
        try:
            return _enrich(city, requirements)
        except Exception as exc:  # noqa: BLE001
            # 并行执行时一个城的意外不能把整个 research 节点带崩
            return (
                [f"[research] {city.get('name')} 信息校核异常：{exc}"],
                f"{city.get('name')}门票/时长未校核：{exc}",
            )

    if len(cities) > 1:
        with ThreadPoolExecutor(max_workers=min(3, len(cities))) as pool:
            outcomes = list(pool.map(_safe_enrich, cities))
    else:
        outcomes = [_safe_enrich(c) for c in cities]

    for enrich_trace, enrich_reason in outcomes:
        trace.extend(enrich_trace)
        if enrich_reason:
            degraded.append(enrich_reason)

    for err in research.get("errors") or []:
        trace.append(f"[research] ⚠ {err}")
    if research.get("errors"):
        degraded.append(f"{len(research['errors'])} 个城市数据源不完整")

    known_ticket = sum(
        1
        for c in research.get("cities", [])
        for p in c.get("attractions", [])
        if p.get("ticket") not in (None, "")
    )
    trace.append(f"[research] 完成：门票信息覆盖 {known_ticket} 个景点")
    kb_cities = sum(1 for c in research.get("cities", []) if c.get("knowledge"))
    if kb_cities:
        trace.append(f"[research] 知识库覆盖 {kb_cities}/{len(cities)} 城，已作为校核参照")
    research["keywords"] = keywords
    # 把采集阶段的真实工具调用交回 engine 补发 tool.result：
    # Java 的七段进度依赖它点亮"查交通/筛景点/匹配酒店"
    return {
        "research": research,
        "trace": trace,
        "tool_calls": (research.get("tool_calls") or []) + kb_calls,
        "degraded": bool(degraded),
        "degraded_reason": "；".join(dict.fromkeys(degraded))[:400],
    }
