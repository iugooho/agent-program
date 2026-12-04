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
    total_days = len(draft.get("days") or [])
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
                        # 给坐标：质检看不到坐标时只能凭店名/路名猜片区，
                        # 会把"小宁邑1号"的客栈判成在古城，凭空生成一条"折返 20 公里"的 P0
                        "location": a.get("location"),
                    }
                    for a in d.get("activities", [])
                ],
                "meals": [
                    {
                        "slot": m.get("slot"),
                        "name": m.get("name"),
                        # 口径必须写清：cost 是这一顿全桌合计，人均另给。
                        # 原来只给合并后的数，质检就把「2 人共 120」读成「人均 120 偏高」。
                        "人均": m.get("unit_cost"),
                        "小计": m.get("avg_cost"),
                    }
                    for m in d.get("meals", [])
                ],
                # 住宿要给到地址与坐标：只给店名，质检会拿店名猜位置
                # （"北风摩旅驿站"被当成古城店，判"当天折返 20 公里回古城"）
                "hotel": (
                    {
                        "name": (d.get("hotel") or {}).get("name"),
                        "address": (d.get("hotel") or {}).get("address"),
                        "location": (d.get("hotel") or {}).get("location"),
                        "reason": (d.get("hotel") or {}).get("reason"),
                    }
                    if (d.get("hotel") or {}).get("name")
                    else ("返程日不住宿" if d.get("day") == total_days else "")
                ),
                "day_cost": d.get("day_cost"),
            }
        )
    payload = {
        "title": draft.get("title"),
        "summary": draft.get("summary"),
        # 金额口径写在最前面，避免质检把全队合计读成人均再判「偏高」
        "party": {
            "people": (draft.get("requirements") or {}).get("people") or 1,
            "note": "activities.cost、meals.小计、day_cost、total_cost 都是全队合计；人均看 meals.人均",
        },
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
        if act.get("kind") == "meal":
            continue  # 吃饭不算行程强度，否则一顿 19:30 的晚饭会把全天判成「10 小时偏紧」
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
