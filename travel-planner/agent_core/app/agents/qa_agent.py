"""问答智能体：基于当前行程回答行前/行中问题，输出旅行锦囊式建议。

分两条路：
- 普通问题：单次生成即可，省 token；
- 交通类问题（怎么走 / 多远 / 打车还是地铁 …）：带路径规划工具跑一轮工具循环，
  用高德实时距离与耗时作答，避免模型凭印象报数字。
"""

from __future__ import annotations

from typing import Any

from app.agents.common import digest, history_text
from app.agents.tool_loop import run_tool_loop
from app.llm import LLMError, chat_text
from app.prompts import QA_SYSTEM, QA_TOOLS_SYSTEM, qa_prompt, qa_tools_prompt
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

    context = {
        "itinerary_digest": digest(draft),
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
