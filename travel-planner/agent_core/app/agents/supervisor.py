"""主管智能体：根据当前状态决定下一步交给哪个专家智能体。"""

from __future__ import annotations

from typing import Any

from langgraph.graph import END

from app.config import settings

MAX_REVISIONS = settings.max_revisions


def supervisor_node(state: dict[str, Any]) -> dict[str, Any]:
    intent = str(state.get("intent") or "plan")
    review = state.get("review") or {}
    revisions = int(state.get("revisions") or 0)

    if intent == "ask":
        next_agent = "qa" if not state.get("answer") else END
    elif intent == "adjust" and not state.get("adjust_done"):
        next_agent = "adjust"
    elif not state.get("requirements"):
        next_agent = "intake"
    elif state.get("missing_info"):
        next_agent = END
    elif not state.get("research"):
        next_agent = "research"
    elif not state.get("draft"):
        next_agent = "planner"
    elif not review:
        next_agent = "critic"
    elif review.get("verdict") == "pass" or revisions >= MAX_REVISIONS:
        next_agent = "finalize"
    else:
        next_agent = "planner"

    label = "结束" if next_agent == END else next_agent
    return {"next_agent": next_agent, "trace": [f"[supervisor] 下一步 → {label}"]}


def route(state: dict[str, Any]) -> str:
    return state.get("next_agent") or END
