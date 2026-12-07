"""问答智能体：基于当前行程回答行前/行中问题，输出旅行锦囊式建议。

分三条路：
- 普通问题：单次生成即可，省 token；
- 交通类问题（怎么走 / 多远 / 打车还是地铁 …）：带路径规划工具跑一轮工具循环，
  用高德实时距离与耗时作答，避免模型凭印象报数字；
- 地点清单类问题（"北京有什么景点"）：先查本地知识图谱拿到招牌景区，再让模型组织答案，
  名单有据可依，不会漏也不会编。
"""

from __future__ import annotations

from typing import Any

from app.agents.common import digest, history_text
from app.agents.tool_loop import run_tool_loop
from app.config import settings
from app.llm import LLMError, chat_text
from app.prompts import QA_SYSTEM, QA_TOOLS_SYSTEM, qa_prompt, qa_tools_prompt
from app.tools import kg
from app.tools.registry import (
    geocode_place,
    plan_bicycling_route,
    plan_driving_route,
    plan_electrobike_route,
    plan_transit_route,
    plan_walking_route,
)
from app.utils.geo import format_location, parse_location

# 命中这些词才值得查一次真实路径（"到哪儿吃饭"这类不带位移的问句不算）
ROUTE_KEYWORDS = (
    "怎么去",
    "怎么走",
    "多远",
    "多少公里",
    "多久到",
    "要多久",
    "几分钟",
    "打车",
    "地铁",
    "公交",
    "步行",
    "走路",
    "骑行",
    "骑车",
    "电动车",
    "自驾",
    "换乘",
    "路线",
    "线路",
)

ROUTE_TOOLS = [
    geocode_place,
    plan_driving_route,
    plan_walking_route,
    plan_bicycling_route,
    plan_electrobike_route,
    plan_transit_route,
]


def _wants_route(question: str) -> bool:
    return any(word in question for word in ROUTE_KEYWORDS)


# 问"这地方有什么"的信号词：命中才值得查一次知识库
KNOWLEDGE_HINTS = (
    "景点", "景区", "好玩", "值得去", "必去", "5a", "5A", "五a", "逛", "玩什么",
    "看什么", "有什么", "有哪些", "推荐",
)


def _wants_knowledge(question: str) -> bool:
    low = question.lower()
    return any(word.lower() in low for word in KNOWLEDGE_HINTS)


def _place_in(text: str) -> tuple[str, str]:
    """从问题里抽地名，返回 (名称, "province" | "city")；抽不到返回 ("", "")。

    取最长命中："新疆维吾尔自治区"要压过"新疆"，"大理"不要被"理"之类误伤。
    """
    best, kind = "", ""
    for province, meta in settings.provinces.items():
        if province and province in text and len(province) > len(best):
            best, kind = province, "province"
        for city in (meta or {}).get("cities") or []:
            if city and city in text and len(city) > len(best):
                best, kind = city, "city"
    return best, kind


def _history_place(messages: list[Any]) -> tuple[str, str]:
    """从最近几轮对话里倒着找最近提到的地名；"12月去"这种接话全靠它。

    优先只看用户说过的话：助手上一轮往往一口气列了七八个城市，
    拿它当"当前目的地"会把话题带偏（问湖南的事，却按张家界去查）。
    """
    recent = messages[-6:]
    for msg in reversed(recent):
        if getattr(msg, "type", "") != "human":
            continue
        place, kind = _place_in(str(getattr(msg, "content", "") or ""))
        if place:
            return place, kind
    for msg in reversed(recent):
        place, kind = _place_in(str(getattr(msg, "content", "") or ""))
        if place:
            return place, kind
    return "", ""


def _knowledge(question: str, messages: list[Any] | None = None) -> tuple[list[dict[str, Any]], str]:
    """查本地图谱里与问题地点相关的条目；返回 (条目, trace)。

    只做"召回 + 去重 + 裁短"，判断哪条最相关交给模型——图谱里的度只表示连接数，
    不等于"最值得去"，按度硬排会把省会节点排到第一。

    问题本身没地名时（"12月去""那好玩吗"），从历史里沿用最近提到的地点，
    否则这一轮就不查图谱，答案会飘回通用常识。
    """
    if not _wants_knowledge(question) or not kg.available():
        return [], ""
    place, kind = _place_in(question)
    carried = ""
    if not place and messages:
        place, kind = _history_place(messages)
        if place:
            carried = f"[qa] 问句没带地名，沿用上文「{place}」"
    payloads = []
    try:
        if place:
            if kind == "province":
                payloads.append(kg.search("", province=place, limit=12))
            payloads.append(kg.search("", city=place, limit=12))
        else:
            payloads.append(kg.search(question.strip()[:16], limit=10))
    except Exception as exc:  # noqa: BLE001 - 知识库坏了不能让问答挂掉
        return [], f"[qa] 知识库查询异常，按通用知识作答：{exc}"

    items: list[dict[str, Any]] = []
    seen: set[str] = set()
    for payload in payloads:
        for item in (payload or {}).get("items") or []:
            key = str(item.get("nodeKey") or item.get("name") or "")
            if not key or key in seen:
                continue
            # 省/市本身是"归属中心"节点，不是景点，放进清单只会占位
            if item.get("type") == "地点" and str(item.get("name") or "") in {
                place, f"{place}市", f"{place}省", f"{place}维吾尔自治区", f"{place}壮族自治区",
            }:
                continue
            seen.add(key)
            items.append(
                {
                    "name": item.get("name"),
                    "type": item.get("type"),
                    "province": item.get("province"),
                    "city": item.get("city"),
                    "description": (item.get("description") or "")[:120],
                }
            )
    items = items[:15]
    if not items:
        trace = f"[qa] 知识库无「{place or question[:8]}」相关条目，按通用知识作答"
        return [], "；".join(x for x in (carried, trace) if x)
    trace = f"[qa] 知识库命中 {len(items)} 条（{place or '关键词'}）"
    return items, "；".join(x for x in (carried, trace) if x)


def _spots(draft: dict[str, Any], limit: int = 20) -> list[dict[str, Any]]:
    """把行程里的点位整理成「名称 + 坐标」表，模型可直接拿来当起终点。"""
    spots: list[dict[str, Any]] = []
    for day in (draft.get("days") or [])[:6]:
        for act in day.get("activities") or []:
            point = parse_location(act.get("location"))
            if not point:
                continue
            spots.append(
                {
                    "day": day.get("day"),
                    "city": day.get("city"),
                    "name": act.get("title"),
                    "lnglat": format_location(point),
                }
            )
    return spots[:limit]


def run(state: dict[str, Any]) -> dict[str, Any]:
    question = str(state.get("query") or "").strip()
    draft = state.get("draft") or {}
    research = state.get("research") or {}
    trace: list[str] = []

    local_notes: list[str] = []
    for city in research.get("cities", []):
        for note in (city.get("notes") or [])[:6]:
            local_notes.append(f"{city.get('name')}：{note}")
    local_notes.extend((research.get("source_note") and [research.get("source_note")]) or [])

    knowledge, kb_trace = _knowledge(question, state.get("messages") or [])
    if kb_trace:
        trace.append(kb_trace)

    context = {
        "itinerary_digest": digest(draft),
        "knowledge": knowledge,
        "notes": local_notes[:14],
        "history": history_text(state.get("messages") or []),
    }

    spots = _spots(draft)
    if _wants_route(question) and len(spots) >= 2:
        try:
            answer, tool_trace, tool_calls = run_tool_loop(
                QA_TOOLS_SYSTEM,
                qa_tools_prompt(question, {**context, "spots": spots}),
                tools=ROUTE_TOOLS,
                temperature=0.3,
                max_tokens=1800,
                max_rounds=3,
            )
            trace.extend(tool_trace)
            trace.append("[qa] 已结合高德路径工具作答")
            # tool_calls 交给 engine：由它在节点结束后统一发 tool.result，落进轨迹表
            return {"answer": answer, "trace": trace, "tool_calls": tool_calls}
        except LLMError as exc:
            trace.append(f"[qa] 路径工具链路不可用，退回普通问答：{exc}")

    try:
        answer = chat_text(QA_SYSTEM, qa_prompt(question, context), temperature=0.4, max_tokens=1600)
        trace.append("[qa] 已基于当前行程作答")
    except LLMError as exc:
        answer = (
            "抱歉，问答服务暂时不可用。\n\n"
            f"可以先参考行程里的「旅行锦囊」；紧急情况请拨打 110 / 120。\n\n（原因：{exc}）"
        )
        trace.append(f"[qa] 调用失败：{exc}")

    return {"answer": answer, "trace": trace}
