"""质检智能体：规则体检 + 模型评审，输出 P0/P1 问题清单。"""

from __future__ import annotations

from typing import Any

from app.agents import style_profile
from app.agents.common import day_span_minutes, digest, names_in_draft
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

    # 跨境框架版：本来就没有景点/餐厅数据，不能按"空行程"判 P0，只留一条说明
    if draft.get("framework"):
        add(
            "P1",
            "data",
            "跨境框架版：境外景点、餐厅与住宿未接入数据源，需人工补充或接入当地平台后再排点。",
        )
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
            if a.get("kind") == "meal":  # 餐也在时间轴上，但不算景点
                continue
            name = a.get("title", "")
            if name in seen and seen[name] != d.get("day"):
                add("P0", "route", f"「{name}」在第 {seen[name]} 天和第 {d.get('day')} 天重复安排。")
            seen.setdefault(name, d.get("day"))

    # 风格是一条硬标准：点位数、单日跨度、住宿档、餐标都按同一份 profile 判，
    # 避免"编排时按亲子压到 2 个点、质检却按通用的 4 个点放行"
    prof = style_profile.profile(req)
    locked_days = {str(k) for k in (req.get("_day_focus") or {})}

    # 单日强度
    for d in days:
        span = day_span_minutes(d)
        day_key = str(d.get("day"))
        if day_key not in locked_days:
            if span > prof["span_max"] + 120:
                add("P0", "pace", f"第 {d.get('day')} 天从 {span // 60} 小时跨度，实际难以完成，需删减 1-2 个点。")
            elif span > prof["span_max"]:
                add(
                    "P1",
                    "pace",
                    f"第 {d.get('day')} 天安排 {span // 60} 小时，超出「{prof['label']}」"
                    f"单日 {prof['span_max'] // 60} 小时的口径，建议留白。",
                )

        acts = d.get("activities", [])
        # 饭也在时间轴上，但数"今天排了几个景点"时要排除，否则返程日必然被判超标
        sights = [a for a in acts if a.get("kind") != "meal"]
        if day_key not in locked_days and len(sights) > prof["sights_max"]:
            add(
                "P1",
                "pace",
                f"第 {d.get('day')} 天安排了 {len(sights)} 个景点，超出「{prof['label']}」"
                f"每天 {prof['sights_max']} 个的上限。",
            )
        # 与风格相冲的点位（亲子排索道、徒步排演出）：planner 换不掉的会挂提醒，
        # 这里统一升级成 P1 并在行程单上写明
        for act in sights:
            text = f"{act.get('title') or ''}{act.get('tips') or ''}"
            word = style_profile.hit_words(text, prof["avoid"])
            if word:
                add("P1", "taboo", f"第 {d.get('day')} 天「{act.get('title')}」与「{prof['travel_type']}」风格不符（{word}）。")

        # 开放时间 / 日落 / 季节：planner 排程时写入的提醒，这里升级成问题项
        for act in acts:
            for warning in act.get("schedule_warnings") or []:
                blocked = any(k in warning for k in ("已过开放结束", "固定闭馆日"))
                add(
                    "P0" if blocked else "P1",
                    "schedule",
                    f"第 {d.get('day')} 天「{act.get('title')}」{warning}。",
                )

        if not acts and d.get("day") != len(days):
            add("P0", "data", f"第 {d.get('day')} 天没有任何活动，需要补排或与相邻日合并。")

        # 住宿 / 餐饮
        if not d.get("hotel") and d.get("day") != len(days):
            add("P0", "hotel", f"第 {d.get('day')} 天缺少住宿安排。")
        hotel = d.get("hotel") or {}
        hotel_price = float(hotel.get("price") or hotel.get("nightly_price") or 0)
        if hotel.get("name") and prof["hotel_floor"] and hotel_price and hotel_price < prof["hotel_floor"]:
            add(
                "P1",
                "hotel",
                f"第 {d.get('day')} 天住「{hotel.get('name')}」¥{hotel_price:.0f}/晚，"
                f"低于「{prof['travel_type']}」的住宿档位（¥{prof['hotel_band'][0]:.0f} 起），与风格不符。",
            )
        meals = d.get("meals") or []
        for meal in meals:
            unit = float(meal.get("unit_cost") or 0)
            if unit > prof["meal_band"][1] * 1.15:
                add(
                    "P1",
                    "meal",
                    f"第 {d.get('day')} 天{meal.get('slot') or '用餐'}人均 ¥{unit:.0f}，"
                    f"超出「{prof['travel_type']}」餐标 ¥{prof['meal_band'][0]:.0f}-{prof['meal_band'][1]:.0f}/人。",
                )
        # 返程日没有景点、只留一条"按航班班次就近解决"，本身是对的：
        # 早班机的人不需要午餐，晚班机的人不需要落地晚餐，硬凑两顿反而错
        return_day = d.get("day") == len(days) and not [a for a in acts if a.get("kind") != "meal"]
        if len(meals) < 2 and not return_day:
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
            sights = [a for a in d.get("activities", []) if a.get("kind") != "meal"]
            if len(sights) >= 4:
                add("P1", "route", f"第 {d.get('day')} 天既要跨城又排了 4 个以上景点，建议减到 2 个。")

    return issues


def run(state: dict[str, Any]) -> dict[str, Any]:
    draft = state.get("draft") or {}
    trace: list[str] = []
    issues = rule_issues(draft)
    comments = ""
    score = 0
    degraded_reason = ""

    # 框架版没有可评审的排程细节，省掉一次模型调用，直接放行到收尾
    if draft.get("framework"):
        trace.append("[critic] 跨境框架版：跳过模型评审，保留数据缺口说明")
        return {
            "review": {
                "verdict": "pass",
                "score": 80,
                "issues": issues,
                "comments": "跨境框架版，景点与住宿待补",
                "checked_at": __import__("datetime").datetime.now().isoformat(timespec="seconds"),
            },
            "revisions": int(state.get("revisions") or 0) + 1,
            "trace": trace,
            "degraded": True,
            "degraded_reason": "跨境框架版无排程细节，跳过模型评审",
        }

    try:
        payload = digest(draft)
        # 把本次风格口径一并交给模型：只给 travel_type 两个字，它只能按"通用节奏"评审，
        # 判不出"亲子却排了 4 个点"这种与风格相悖的问题
        payload["style_rules"] = style_profile.profile(draft.get("requirements") or {})["rules"]
        data = chat_json(CRITIC_SYSTEM, critic_prompt(payload), temperature=0.2, max_tokens=1200)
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
        degraded_reason = f"模型评审不可用，仅执行规则体检：{exc}"
        trace.append(f"[critic] {degraded_reason}")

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
        "degraded": bool(degraded_reason),
        "degraded_reason": degraded_reason,
    }
