"""收尾智能体：生成旅行锦囊、紧急信息，渲染最终 Markdown 行程单。"""

from __future__ import annotations

from datetime import datetime
from typing import Any

from app.agents.common import digest
from app.config import settings
from app.llm import LLMError, chat_json
from app.prompts import TIPS_SYSTEM, tips_prompt
from app.render import render_markdown


def _local_material(research: dict[str, Any]) -> dict[str, list[str]]:
    general = settings.city_notes.get("_general") or {}
    tips: list[str] = []
    packing: list[str] = list(general.get("packing") or [])
    pitfalls: list[str] = list(general.get("pitfalls") or [])
    booking: list[str] = list(general.get("booking") or [])
    for city in research.get("cities", []):
        short = str(city.get("name", "")).replace("市", "")
        note = settings.city_notes.get(short) or {}
        tips.extend(city.get("notes") or [])
        pitfalls.extend(note.get("pitfalls") or [])
        if note.get("tips"):
            tips.extend(note["tips"])
    return {
        "tips": list(dict.fromkeys(tips))[:12],
        "packing": list(dict.fromkeys(packing))[:12],
        "pitfalls": list(dict.fromkeys(pitfalls))[:12],
        "booking": list(dict.fromkeys(booking))[:10],
    }


def run(state: dict[str, Any]) -> dict[str, Any]:
    draft = dict(state.get("draft") or {})
    research = state.get("research") or {}
    req = state.get("requirements") or draft.get("requirements") or {}
    trace: list[str] = []
    local = _local_material(research)

    try:
        data = chat_json(
            TIPS_SYSTEM,
            tips_prompt(digest(draft), local["tips"]),
            temperature=0.4,
            max_tokens=1600,
        )
        draft["tips"] = list(dict.fromkeys((data.get("tips") or []) + local["tips"][:6]))[:10]
        draft["packing"] = list(dict.fromkeys((data.get("packing") or []) + local["packing"]))[:12]
        draft["pitfalls"] = list(dict.fromkeys((data.get("pitfalls") or []) + local["pitfalls"]))[:12]
        draft["booking_checklist"] = list(
            dict.fromkeys((data.get("booking_checklist") or []) + local["booking"])
        )[:12]
        emergency = draft.get("emergency") or {}
        emergency["notes"] = list(data.get("emergency_notes") or [])[:6]
        if not emergency.get("numbers"):
            emergency["numbers"] = list((settings.city_notes.get("_general") or {}).get("emergency_numbers") or [])
        draft["emergency"] = emergency
        trace.append("[finalize] 锦囊/避坑/预约清单已生成")
    except (LLMError, ValueError) as exc:
        draft["tips"] = local["tips"]
        draft["packing"] = local["packing"]
        draft["pitfalls"] = local["pitfalls"]
        draft["booking_checklist"] = local["booking"]
        trace.append(f"[finalize] 锦囊生成失败，使用本地知识库：{exc}")

    draft["requirements"] = req
    markdown = render_markdown(draft, state.get("review"))
    trace.append(f"[finalize] 行程单渲染完成：{len(markdown)} 字")

    return {
        "draft": draft,
        "final_markdown": markdown,
        "exports": [],
        "trace": trace,
    }
