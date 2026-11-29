"""问答智能体：基于当前行程回答行前/行中问题，输出旅行锦囊式建议。"""

from __future__ import annotations

from typing import Any

from app.agents.common import digest, history_text
from app.llm import LLMError, chat_text
from app.prompts import QA_SYSTEM, qa_prompt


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
