"""质检智能体：规则体检 + 模型评审，输出 P0/P1 问题清单。"""

from __future__ import annotations

from typing import Any

from app.agents.common import day_span_minutes, digest, names_in_draft
from app.config import settings
from app.llm import LLMError, chat_json
from app.prompts import CRITIC_SYSTEM, critic_prompt
from app.utils.geo import haversine_km, parse_location


def rule_issues(draft: dict[str, Any]) -> list[dict[str, Any]]:
    issues: list[dict[str, Any]] = []
    req = draft.get("requirements") or {}
    days = draft.get("days") or []

    def add(level: str, field: str, msg: str) -> None:
        issues.append({"level": level, "field": field, "msg": msg})

    if not days:
        add("P0", "data", "行程没有任何一天内容，需要重新生成。")
        return issues

    # 预算
    fit = draft.get("budget_fit") or {}
    if fit.get("over"):
        add(
            "P0",
            "budget",
            f"预计总费用 ¥{fit.get('total', 0):.0f}，超出预算 ¥{fit.get('user_budget', 0):.0f} "
            f"约 ¥{fit.get('gap', 0):.0f}（>5%）。建议降档住宿、减少收费景点或压缩 1 天。",
        )

    # 重复景点
    seen: dict[str, int] = {}
    for d in days:
        for a in d.get("activities", []):
            name = a.get("title", "")
            if name in seen and seen[name] != d.get("day"):
                add("P0", "route", f"「{name}」在第 {seen[name]} 天和第 {d.get('day')} 天重复安排。")
            seen.setdefault(name, d.get("day"))

    # 单日强度
    for d in days:
        span = day_span_minutes(d)
        if span > 720:
            add("P0", "pace", f"第 {d.get('day')} 天从 {span // 60} 小时跨度，实际难以完成，需删减 1-2 个点。")
        elif span > 600:
            add("P1", "pace", f"第 {d.get('day')} 天安排 {span // 60} 小时，节奏偏紧，建议留白。")

        acts = d.get("activities", [])
        if req.get("pace") == "轻松" and len(acts) > 3:
            add("P1", "pace", f"第 {d.get('day')} 天安排了 {len(acts)} 个景点，与「轻松」节奏不符。")

        if not acts and d.get("day") != len(days):
            add("P0", "data", f"第 {d.get('day')} 天没有任何活动，需要补排或与相邻日合并。")

        # 住宿 / 餐饮
        if not d.get("hotel") and d.get("day") != len(days):
            add("P0", "hotel", f"第 {d.get('day')} 天缺少住宿安排。")
        meals = d.get("meals") or []
        if len(meals) < 2:
            add("P0", "meal", f"第 {d.get('day')} 天餐饮安排不足（需要午餐+晚餐）。")

    # 跨点距离
    for d in days:
        acts = [a for a in d.get("activities", []) if a.get("location")]
        for i in range(len(acts) - 1):
            a, b = acts[i], acts[i + 1]
            km = haversine_km(parse_location(a.get("location")), parse_location(b.get("location")))
            if km > 100:
                add(
                    "P0",
                    "route",
                    f"第 {d.get('day')} 天「{a.get('title')}」到「{b.get('title')}」相距 {km:.0f} km，同日往返不合理。",
                )
            elif km > 45:
                add("P1", "route", f"第 {d.get('day')} 天两点相距 {km:.0f} km，建议确认交通方式。")

    # 禁忌
    taboos = " ".join(req.get("taboos") or [])
    if "不购物" in taboos:
        for name in names_in_draft(draft):
            if any(k in name for k in ("购物", "特产", "商城", "免税", "奥特莱斯")):
                add("P0", "taboo", f"用户明确不购物，但行程含「{name}」。")

    # 天气（只校验真实预报，气候参考类长文本跳过）
    for d in days:
        weather = str(d.get("weather") or "")
        if "气候参考" in weather or len(weather) > 60:
            continue
        acts = d.get("activities", [])
        if ("雨" in weather or "雪" in weather) and acts and not any(a.get("indoor") for a in acts):
            add("P1", "weather", f"第 {d.get('day')} 天{weather}，全天户外安排，需备雨具或准备室内备选。")

    # 大交通
    if not draft.get("long_transport"):
        add("P1", "data", "未生成往返大交通方案，建议补充机票/高铁比价。")

    # 数据完整度
    quality = draft.get("data_quality") or {}
    total_attr = quality.get("attractions") or 0
    with_ticket = quality.get("with_ticket") or 0
    if total_attr and with_ticket / total_attr < 0.5:
        add("P1", "data", f"门票信息仅覆盖 {with_ticket}/{total_attr} 个景点，预算可能偏差，需在官方渠道核实。")

    # 城际转场日
    for d in days:
        if d.get("notes") and "转场" in str(d.get("notes")):
            if len(d.get("activities", [])) >= 4:
                add("P1", "route", f"第 {d.get('day')} 天既要跨城又排了 4 个以上景点，建议减到 2 个。")

    return issues


def run(state: dict[str, Any]) -> dict[str, Any]:
    draft = state.get("draft") or {}
    trace: list[str] = []
    issues = rule_issues(draft)
    comments = ""
    score = 0

    try:
        data = chat_json(CRITIC_SYSTEM, critic_prompt(digest(draft)), temperature=0.2, max_tokens=1200)
        for item in data.get("issues") or []:
            if not isinstance(item, dict) or not item.get("msg"):
                continue
            level = "P0" if str(item.get("level", "")).upper().startswith("P0") else "P1"
            # 去重：规则已覆盖的同一句话不重复
            if not any(str(item["msg"])[:20] in str(i["msg"]) for i in issues):
                issues.append({"level": level, "field": str(item.get("field") or "review"), "msg": str(item["msg"])})
        comments = str(data.get("comments") or "")
        try:
            score = int(float(data.get("score") or 0))
        except Exception:
            score = 0
        trace.append(f"[critic] 模型评审：{data.get('verdict')} / 评分 {score}")
    except (LLMError, ValueError) as exc:
        trace.append(f"[critic] 模型评审不可用，仅执行规则体检：{exc}")

    p0 = [i for i in issues if i["level"] == "P0"]
    verdict = "revise" if p0 else "pass"
    if score <= 0:
        score = max(45, 96 - len(p0) * 14 - (len(issues) - len(p0)) * 4)

    trace.append(f"[critic] 结论：{verdict}，P0 {len(p0)} 项 / P1 {len(issues) - len(p0)} 项，评分 {score}")
    for item in issues[:8]:
        trace.append(f"[critic] {item['level']}·{item.get('field')}：{item.get('msg')}")
    return {
        "review": {
            "verdict": verdict,
            "score": score,
            "issues": issues,
            "comments": comments,
            "checked_at": __import__("datetime").datetime.now().isoformat(timespec="seconds"),
        },
        "revisions": int(state.get("revisions") or 0) + 1,
        "trace": trace,
    }
