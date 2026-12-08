"""收尾智能体：生成旅行锦囊、紧急信息，渲染最终 Markdown 行程单。"""

from __future__ import annotations

from typing import Any

from app import cross_border
from app.agents import fact_check
from app.agents.common import digest
from app.config import settings
from app.llm import LLMError, chat_json
from app.prompts import TIPS_SYSTEM, tips_prompt
from app.render import render_markdown
from app.tools import constraints


def _constraint_checklist(draft: dict[str, Any], existing: list[str]) -> list[str]:
    """把行程里每个点的「必须提前办」补进行前清单。

    LLM 写的清单常常只覆盖它想到的点；约束层是确定性的，行程里排了就必须出现。
    与已有条目重复的（同景点 + 同诉求）不再加。
    """
    extra: list[str] = []
    for day in draft.get("days") or []:
        for act in day.get("activities") or []:
            poi = {"name": act.get("title"), "id": act.get("poi_id")}
            for item in constraints.checklist_items(poi):
                name = str(act.get("title") or "")
                dup = any(
                    name and name in e and ("预约" in e or "限流" in e or "预订" in e)
                    for e in existing + extra
                )
                if not dup:
                    extra.append(item)
    return list(dict.fromkeys(extra))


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
    degraded_reason = ""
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
        degraded_reason = f"锦囊生成不可用，改用本地知识库：{exc}"
        trace.append(f"[finalize] {degraded_reason}")

    # 约束层兜底：行程里排了「必须提前预约/限流」的点，清单里就必须有这一条
    current = list(draft.get("booking_checklist") or [])
    extra = _constraint_checklist(draft, current)
    if extra:
        draft["booking_checklist"] = list(dict.fromkeys(extra + current))[:14]
        trace.append(f"[finalize] 约束层补 {len(extra)} 条预约提醒")

    if req.get("cross_border"):
        countries = list(req.get("countries") or [])
        facts = cross_border.facts(countries)
        draft["cross_border"] = {"countries": countries, "facts": facts}
        draft["booking_checklist"] = list(
            dict.fromkeys(cross_border.checklist(countries) + list(draft.get("booking_checklist") or []))
        )[:14]
        draft["packing"] = list(
            dict.fromkeys(cross_border.packing_extra(countries) + list(draft.get("packing") or []))
        )[:14]
        draft["tips"] = list(dict.fromkeys(facts + list(draft.get("tips") or [])))[:12]
        trace.append(f"[finalize] 跨境行程：{('、'.join(countries)) or '目的地待确认'}，已补签证核实清单")

    # 出稿前再核一遍来源。质检查的是"合不合理"，这里查的是"是不是真的"：
    # 点位在不在候选集、有没有跨城搬点、票价是不是把未知写成了免费。
    # 有问题只标注、不阻断——缺数据是常态，如实告知比假装完整有用。
    report = fact_check.check(draft, research, req)
    draft["fact_check"] = report
    trace.append(f"[verify] {report['summary']}")
    for item in (report.get("issues") or [])[:5]:
        trace.append(f"[verify] {item['level']}·{item['code']}：{item['msg']}")

    draft["requirements"] = req
    markdown = render_markdown(draft, state.get("review"))
    trace.append(f"[finalize] 行程单渲染完成：{len(markdown)} 字")

    return {
        "draft": draft,
        "final_markdown": markdown,
        "exports": [],
        "trace": trace,
        "degraded": bool(degraded_reason),
        "degraded_reason": degraded_reason,
    }
