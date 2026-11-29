"""智能体公共工具：行程摘要、名称索引、对话历史。"""

from __future__ import annotations

from typing import Any


def history_text(messages: list[Any], limit: int = 6) -> str:
    lines: list[str] = []
    for msg in messages[-limit:]:
        role = "用户" if getattr(msg, "type", "") == "human" else "助手"
        content = str(getattr(msg, "content", "") or "").strip()
        if content:
            lines.append(f"{role}：{content[:240]}")
    return "\n".join(lines)


def digest(draft: dict[str, Any], with_requirements: bool = True) -> dict[str, Any]:
    if not draft:
        return {}
    days = []
    for d in draft.get("days", []):
        days.append(
            {
                "day": d.get("day"),
                "date": d.get("date"),
                "city": d.get("city"),
                "theme": d.get("theme"),
                "weather": d.get("weather"),
                "intensity": d.get("intensity"),
                "activities": [
                    {
                        "time": a.get("time"),
                        "title": a.get("title"),
                        "period": a.get("period"),
                        "cost": a.get("cost"),
                        "address": a.get("address"),
                    }
                    for a in d.get("activities", [])
                ],
                "meals": [
                    {"slot": m.get("slot"), "name": m.get("name"), "cost": m.get("avg_cost")}
                    for m in d.get("meals", [])
                ],
                "hotel": (d.get("hotel") or {}).get("name"),
                "day_cost": d.get("day_cost"),
            }
        )
    payload = {
        "title": draft.get("title"),
        "summary": draft.get("summary"),
        "days": days,
        "total_cost": draft.get("total_cost"),
        "budget": draft.get("budget"),
        "budget_fit": draft.get("budget_fit"),
        "long_transport": [
            {"leg": t.get("leg"), "mode": t.get("mode"), "price": t.get("price")}
            for t in draft.get("long_transport", [])
        ],
    }
    if with_requirements:
        req = draft.get("requirements") or {}
        payload["requirements"] = {
            k: req.get(k)
            for k in ("origin", "destinations", "days", "nights", "people", "budget", "travel_type", "pace", "dietary", "taboos")
        }
    return payload


def names_in_draft(draft: dict[str, Any]) -> list[str]:
    names: list[str] = []
    for d in draft.get("days", []):
        for a in d.get("activities", []):
            if a.get("title"):
                names.append(a["title"])
        for m in d.get("meals", []):
            if m.get("name"):
                names.append(m["name"])
        hotel = d.get("hotel") or {}
        if hotel.get("name"):
            names.append(hotel["name"])
    return list(dict.fromkeys(names))


def day_span_minutes(day: dict[str, Any]) -> int:
    """用第一天开始到最后结束的时间跨度估算当日总时长。"""
    starts: list[int] = []
    ends: list[int] = []
    for act in day.get("activities", []):
        text = str(act.get("time") or "")
        if "-" not in text:
            continue
        try:
            left, right = text.split("-", 1)
            starts.append(_to_minutes(left))
            ends.append(_to_minutes(right))
        except Exception:
            continue
    if not starts or not ends:
        return 0
    return max(0, max(ends) - min(starts))


def _to_minutes(text: str) -> int:
    hh, mm = text.strip().split(":")[:2]
    return int(hh) * 60 + int(mm)
