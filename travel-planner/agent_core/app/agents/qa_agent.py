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
from app import cross_border
from app.config import settings
from app.llm import LLMError, chat_text
from app.prompts import QA_SYSTEM, QA_TOOLS_SYSTEM, qa_prompt, qa_tools_prompt
from app.tools import kg
from app.tools.registry import (
    ToolBudget,
    geocode_place,
    plan_bicycling_route,
    plan_driving_route,
    plan_electrobike_route,
    plan_transit_route,
    plan_walking_route,
    web_search,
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


# 必须在"当下"才知道答案的问题：开放时间、票价、预约、签证政策、临时闭馆。
# 命中才走联网检索——这类问题靠模型记忆答错得最离谱，也最容易被用户当场拆穿
FRESH_KEYWORDS = (
    "开放时间", "几点开", "几点关", "闭馆", "营业时间", "门票", "票价", "多少钱",
    "预约", "需要预约", "限流", "免签", "签证", "落地签", "入境", "海关",
    "最新", "现在", "最近", "今年", "明年", "涨价", "停运", "维修", "施工", "关闭",
)


def _wants_fresh(question: str) -> bool:
    return settings.has_web_search and any(word in question for word in FRESH_KEYWORDS)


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


def _knowledge(
    question: str,
    messages: list[Any] | None = None,
    focus: list[str] | None = None,
) -> tuple[list[dict[str, Any]], str]:
    """查本地图谱里与问题地点相关的条目；返回 (条目, trace)。

    只做"召回 + 去重 + 裁短"，判断哪条最相关交给模型——图谱里的度只表示连接数，
    不等于"最值得去"，按度硬排会把省会节点排到第一。

    问题本身没地名时（"12月去""那好玩吗"），分两种情况：本轮带了话题（换了话题，
    或只给了"国外/境外"这种范围）就按本轮的问，不再回头捞历史——历史里的地名
    往往是上一个话题，捞出来答案就答错对象了。

    Args:
        focus: 本轮话题地点。engine 判出"话题切换"或"只给了范围"时给出。
    """
    if not _wants_knowledge(question) or not kg.available():
        return [], ""
    place, kind = _place_in(question)
    carried = ""
    if not place and focus:
        target = next(
            (
                str(item)
                for item in focus
                if str(item) in cross_border.COUNTRY_FACTS or str(item) in cross_border.CITY_TO_COUNTRY
            ),
            "",
        )
        if target:
            place, kind = target, "province"
            carried = f"[qa] 按本轮话题「{target}」查图谱"
        else:
            scope = "、".join(str(item) for item in focus)
            return [], f"[qa] 本轮只给了范围「{scope}」，按通用知识作答，不套用上文地点"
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

    knowledge, kb_trace = _knowledge(
        question,
        [] if state.get("topic_shift") else (state.get("messages") or []),
        focus=[str(x) for x in (state.get("topic_places") or [])],
    )
    if kb_trace:
        trace.append(kb_trace)

    context = {
        "itinerary_digest": digest(draft),
        "knowledge": knowledge,
        "notes": local_notes[:14],
        "history": history_text(state.get("messages") or []),
        # 话题切换标记跟着走：prompt 里会明确"以本轮为准，旧行程只作背景"，
        # 光靠规则屏蔽历史地名不够，模型还是会顺手把上一轮的景点带进来
        "topic": {
            "shifted": bool(state.get("topic_shift")),
            "from": [str(x) for x in (state.get("topic_from") or [])],
            "to": [str(x) for x in (state.get("topic_places") or [])],
        },
    }

    # 换了话题，旧行程的点位就不是这一轮的起终点了：
    # 不清掉的话，问"从东京站怎么去浅草"会拿上一条行程的坐标去算路
    spots = [] if state.get("topic_shift") else _spots(draft)
    # 两条工具线：路径（要有坐标点位才值得查）与联网（时效信息）。
    # 都可能为空——都没有就走单次生成，别为了"看起来在工作"白跑一轮
    loop_tools = []
    if _wants_route(question) and len(spots) >= 2:
        loop_tools.extend(ROUTE_TOOLS)
    web_on = _wants_fresh(question)
    if web_on:
        loop_tools.append(web_search)
    if loop_tools:
        try:
            answer, tool_trace, tool_calls = run_tool_loop(
                QA_TOOLS_SYSTEM,
                qa_tools_prompt(question, {**context, "spots": spots, "web": web_on}),
                tools=loop_tools,
                temperature=0.3,
                max_tokens=1800,
                max_rounds=3,
                # 联网按次计费：一次问答最多 4 次工具调用，够查"开放时间 + 签证"两件事
                budget=ToolBudget(limit=4) if web_on else None,
            )
            trace.extend(tool_trace)
            trace.append(
                "[qa] 已联网检索后作答" if web_on and len(loop_tools) == 1
                else "[qa] 已结合联网检索与路径工具作答" if web_on
                else "[qa] 已结合高德路径工具作答"
            )
            # tool_calls 交给 engine：由它在节点结束后统一发 tool.result，落进轨迹表
            return {"answer": answer, "trace": trace, "tool_calls": tool_calls}
        except LLMError as exc:
            trace.append(f"[qa] 工具链路不可用，退回普通问答：{exc}")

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
