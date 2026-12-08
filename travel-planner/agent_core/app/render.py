"""行程渲染：把结构化行程渲染成可直接发人的 Markdown 行程单。"""

from __future__ import annotations

from datetime import date
from typing import Any

from app.utils.text import short_city

WEEKDAY = ["周一", "周二", "周三", "周四", "周五", "周六", "周日"]


def date_label(value: str) -> str:
    try:
        d = date.fromisoformat(str(value)[:10])
        return f"{d.month}月{d.day}日 {WEEKDAY[d.weekday()]}"
    except Exception:
        return str(value or "")


def money(value: Any) -> str:
    try:
        return f"¥{float(value):,.0f}"
    except Exception:
        return "¥0"


_PACE_WORD = {"轻松": "节奏轻松", "紧凑": "节奏紧凑", "适中": "节奏适中"}
_TYPE_WORD = {
    "自由行": "自由行",
    "亲子": "亲子出行",
    "情侣": "情侣出行",
    "家庭": "家庭出行",
    "徒步": "徒步为主",
    "摄影": "摄影为主",
    "美食": "美食为主",
}


def style_line(req: dict[str, Any]) -> str:
    """把旅行风格拼成一行人话：出行类型 · 节奏 · 兴趣。

    默认值（自由行 / 适中 / 无兴趣）不硬凑：
    每份都写"自由行 · 节奏适中"等于没说，还会盖住真正有个性的那几份。
    """
    travel_type = str(req.get("travel_type") or "").strip()
    pace = str(req.get("pace") or "").strip()
    interests = [str(i).strip() for i in (req.get("interests") or []) if str(i).strip()]
    if travel_type in ("", "自由行") and pace in ("", "适中") and not interests:
        return ""
    parts: list[str] = []
    if travel_type:
        parts.append(_TYPE_WORD.get(travel_type, travel_type))
    if pace:
        parts.append(_PACE_WORD.get(pace, f"节奏{pace}"))
    if interests:
        parts.append("偏好 " + "、".join(interests[:4]))
    return "　·　".join(parts)


def profile_describe(prof: dict[str, Any]) -> str:
    """风格执行口径（每天几个点、单日几小时、住宿价带、餐标）。

    和 planner 排程、critic 质检用的是同一份 style_profile，
    写在行程单上就是为了让用户能核对"说好的亲子风格"到底按没按。
    """
    from app.agents.style_profile import describe

    return describe(prof)


def render_markdown(itinerary: dict[str, Any], review: dict[str, Any] | None = None) -> str:
    req = itinerary.get("requirements") or {}
    days = itinerary.get("days") or []
    lines: list[str] = []

    title = itinerary.get("title") or "旅行行程单"
    lines.append(f"# {title}")
    lines.append("")
    if itinerary.get("summary"):
        lines.append(f"> {itinerary['summary']}")
        lines.append("")

    meta = (
        f"**出发**：{req.get('origin', '')} → {'、'.join(itinerary.get('destination_names') or req.get('destinations') or [])}"
        f"　|　{req.get('days')} 天 {req.get('nights')} 晚　|　{req.get('people')} 人"
    )
    style = style_line(req)
    if style:
        meta += f"　|　{style}"
    lines.append(meta)
    profile = itinerary.get("style") or {}
    if profile:
        lines.append(f"**风格执行**：{profile_describe(profile)}")
    if req.get("budget"):
        total = itinerary.get("total_cost") or 0
        lines.append(
            f"**预算**：用户预算 {money(req.get('budget'))}　|　预计总花费 {money(total)}"
            f"（人均 {money(itinerary.get('per_person'))}）"
        )
    if review and review.get("score"):
        issues = review.get("issues") or []
        p0 = [i for i in issues if str(i.get("level")) == "P0"]
        if review.get("verdict") == "pass":
            status = "通过"
        elif p0:
            status = f"已达修订上限，仍有 {len(p0)} 项需人工确认"
        else:
            status = "已修订（仅余建议项）"
        lines.append(f"**质检**：评分 {review.get('score')} / 100　|　结论：{status}")
    lines.append("")

    # ---------------- 总览 ----------------
    lines.append("## 一、行程总览")
    lines.append("")
    lines.append("| 天 | 日期 | 城市 | 主题 | 强度 | 住宿 |")
    lines.append("| --- | --- | --- | --- | --- | --- |")
    for d in days:
        hotel = (d.get("hotel") or {}).get("name") or "返程/无需住宿"
        lines.append(
            f"| D{d.get('day')} | {date_label(d.get('date'))} | {short_city(d.get('city'))} | "
            f"{d.get('theme')} | {d.get('intensity')} | {hotel} |"
        )
    lines.append("")

    # ---------------- 预算 ----------------
    lines.append("## 二、预算构成")
    lines.append("")
    lines.append("| 项目 | 金额 | 说明 |")
    lines.append("| --- | --- | --- |")
    notes = {
        "大交通": "往返机票/高铁/自驾，按 2 人估算",
        "住宿": "按 2 人 1 间房计算",
        "门票/体验": "景点门票、索道、演出",
        "餐饮": "按推荐餐厅人均估算",
        "当地交通": "市内打车/包车分摊",
        "机动/购物预留": "临时改签、加餐、伴手礼",
    }
    for key, value in (itinerary.get("budget") or {}).items():
        lines.append(f"| {key} | {money(value)} | {notes.get(key, '')} |")
    lines.append(f"| **合计** | **{money(itinerary.get('total_cost'))}** | 人均 {money(itinerary.get('per_person'))} |")
    lines.append("")

    # ---------------- 大交通 ----------------
    lines.append("## 三、大交通")
    lines.append("")
    transport_items = itinerary.get("long_transport") or []
    if transport_items:
        for item in transport_items:
            lines.append(f"- **{item.get('leg', '')}**（{item.get('mode', '')}）：{item.get('detail', '')}，{item.get('price', '')}")
            if item.get("note"):
                lines.append(f"  - {item.get('note')}")
    else:
        lines.append("- 未获取到大交通方案，请补充出发地/目的地后重新生成。")
    lines.append("- 注：以上为参考时长与价格区间，具体车次/航班班次请按出行日期在 12306、航司官网查询；行程按上午出发排布。")
    lines.append("")

    # ---------------- 每日行程 ----------------
    lines.append("## 四、每日详细行程")
    lines.append("")
    for d in days:
        lines.append(
            f"### D{d.get('day')} · {date_label(d.get('date'))} · {short_city(d.get('city'))} · {d.get('theme')}"
        )
        lines.append("")
        weather = str(d.get("weather") or "")
        if weather.startswith("气候参考："):
            lines.append(f"- **气候**：{weather.replace('气候参考：', '')}")
        else:
            lines.append(f"- **天气**：{weather or '天气预报未获取'}")
        lines.append("")
        if itinerary.get("framework") and not d.get("activities"):
            lines.append("- 待补充：境外景点、开放时间与餐厅需接入当地数据源后自动排点，当前仅确定城市与日期。")
            lines.append("")
        for period in ("上午", "下午", "晚上"):
            acts = [a for a in d.get("activities", []) if a.get("period") == period]
            if not acts:
                continue
            lines.append(f"**{period}**")
            lines.append("")
            for act in acts:
                lines.append(f"- **{act.get('time', '')}｜{act.get('title', '')}**（建议 {act.get('duration_min', 90)} 分钟）")
                if act.get("transport"):
                    lines.append(f"  - 交通：{act['transport']}")
                if act.get("address"):
                    lines.append(f"  - 地址：{act['address']}")
                fee = act.get("cost") or 0
                fee_text = "免费" if fee == 0 else f"{money(fee)}（{req.get('people')} 人）"
                extra = []
                if act.get("open_time"):
                    extra.append(f"开放 {act['open_time']}")
                if act.get("tel"):
                    extra.append(f"电话 {act['tel']}")
                lines.append(f"  - 门票：{fee_text}" + (f"　|　{'；'.join(extra)}" if extra else ""))
                if act.get("tips"):
                    lines.append(f"  - 提示：{act['tips']}")
                for warning in act.get("schedule_warnings") or []:
                    lines.append(f"  - 排期提醒：{warning}")
            lines.append("")
        meals = d.get("meals") or []
        if meals:
            lines.append("**餐饮**")
            lines.append("")
            for meal in meals:
                unit = meal.get("unit_cost") or meal.get("avg_cost") or 0
                total = meal.get("avg_cost") or unit
                lines.append(
                    f"- **{meal.get('slot')}（{meal.get('time', '')}）**：{meal.get('name')}"
                    f"，人均 {money(unit)}，{req.get('people')} 人约 {money(total)}"
                    + (f"　|　{meal.get('address')}" if meal.get("address") else "")
                )
                if meal.get("why"):
                    lines.append(f"  - 选择理由：{meal.get('why')}")
            lines.append("")
        hotel = d.get("hotel")
        if hotel:
            lines.append(
                f"**住宿**：{hotel.get('name')}（{short_city(hotel.get('city'))}）"
                f"　{money(hotel.get('price'))}/晚 × {hotel.get('rooms', 1)} 间"
                + (f"　|　评分 {hotel['rating']}" if hotel.get("rating") else "")
            )
            lines.append("")
            if hotel.get("address"):
                lines.append(f"- 地址：{hotel['address']}")
            if hotel.get("checkin"):
                lines.append(f"- 入住/退房：{hotel['checkin']}")
            if hotel.get("reason"):
                lines.append(f"- 选择理由：{hotel['reason']}")
            lines.append("")
        elif d.get("day") == len(days):
            lines.append("**住宿**：返程日，无需预订住宿。")
            lines.append("")
        lines.append(f"- **当日费用**：{money(d.get('day_cost'))}")
        if d.get("notes"):
            lines.append(f"- **当日提醒**：{d['notes']}")
        lines.append("")

    # ---------------- 住宿汇总 ----------------
    lines.append("## 五、住宿安排")
    lines.append("")
    hotels = []
    for d in days:
        h = d.get("hotel")
        if not h:
            continue
        key = (h.get("name"), h.get("price"))
        if key not in [(x.get("name"), x.get("price")) for x in hotels]:
            hotels.append(h)
    if hotels:
        for h in hotels:
            lines.append(
                f"- **{h.get('name')}**（{short_city(h.get('city'))}）｜{money(h.get('price'))}/晚 ×{h.get('rooms', 1)} 间｜"
                f"{h.get('reason', '')}"
            )
            if h.get("address"):
                lines.append(f"  - 地址：{h['address']}")
    else:
        lines.append("- 行程未包含过夜住宿。")
    lines.append("")

    # ---------------- 美食 ----------------
    lines.append("## 六、美食清单")
    lines.append("")
    seen_food: set[str] = set()
    for d in days:
        for meal in d.get("meals", []):
            name = meal.get("name")
            if not name or name in seen_food:
                continue
            seen_food.add(name)
            unit = meal.get("unit_cost") or meal.get("avg_cost") or 0
            lines.append(
                f"- **D{d.get('day')} {meal.get('slot')}**：{name}"
                + (f"（{meal.get('address')}）" if meal.get("address") else "")
                + f"，人均 {money(unit)}"
            )
    if not seen_food:
        lines.append("- 未安排具体餐厅，可在当地按口味就近选择。")
    lines.append("")

    # ---------------- 锦囊 ----------------
    lines.append("## 七、旅行锦囊与避坑")
    lines.append("")
    if itinerary.get("tips"):
        lines.append("### 实用建议")
        lines.append("")
        for tip in itinerary["tips"]:
            lines.append(f"- {tip}")
        lines.append("")
    if itinerary.get("packing"):
        lines.append("### 必备物品")
        lines.append("")
        for item in itinerary["packing"]:
            lines.append(f"- {item}")
        lines.append("")
    cross_border = itinerary.get("cross_border") or {}
    if cross_border.get("countries"):
        lines.append("### 跨境提示")
        lines.append("")
        lines.append(f"- **目的地**：{'、'.join(cross_border['countries'])}")
        for fact in cross_border.get("facts") or []:
            lines.append(f"- {fact}")
        lines.append("- 签证、入境与检疫政策请以该国驻华使领馆或移民局官网为准，本行程不作签证结论。")
        lines.append("")
    if itinerary.get("pitfalls"):
        lines.append("### 避坑提示")
        lines.append("")
        for item in itinerary["pitfalls"]:
            lines.append(f"- {item}")
        lines.append("")
    if itinerary.get("booking_checklist"):
        lines.append("### 需要提前预约/购买")
        lines.append("")
        for item in itinerary["booking_checklist"]:
            lines.append(f"- [ ] {item}")
        lines.append("")

    # ---------------- 紧急信息 ----------------
    emergency = itinerary.get("emergency") or {}
    lines.append("## 八、紧急信息")
    lines.append("")
    numbers = emergency.get("numbers") or []
    if numbers:
        lines.append("- **紧急电话**：" + "　".join(f"{n.get('name')} {n.get('number')}" for n in numbers))
    for h in emergency.get("hospitals", [])[:4]:
        lines.append(f"- **医院**（{short_city(h.get('city', ''))}）：{h.get('name')}｜{h.get('address', '')}｜{h.get('tel', '')}")
    for p in emergency.get("police", [])[:4]:
        lines.append(f"- **派出所**（{short_city(p.get('city', ''))}）：{p.get('name')}｜{p.get('address', '')}｜{p.get('tel', '')}")
    for note in emergency.get("notes", [])[:4]:
        lines.append(f"- {note}")
    lines.append("")

    # ---------------- 说明 ----------------
    lines.append("## 九、数据来源与说明")
    lines.append("")
    for src in itinerary.get("sources", []):
        lines.append(f"- 数据来源：{src}")
    quality = itinerary.get("data_quality") or {}
    if quality:
        lines.append(
            f"- 数据覆盖：景点 {quality.get('attractions', 0)} 个，其中门票信息 {quality.get('with_ticket', 0)} 个，"
            f"开放时间 {quality.get('with_open_time', 0)} 个"
        )
    fact = itinerary.get("fact_check") or {}
    if fact.get("checked"):
        lines.append(
            f"- 事实核对：已核 {fact.get('checked')} 个点位，"
            f"{fact.get('counts', {}).get('P0', 0)} 处来源冲突、"
            f"{fact.get('counts', {}).get('P1', 0)} 处待确认"
        )
    if fact.get("issues"):
        lines.append("")
        lines.append("**事实核对结果（出发前请逐条确认）**")
        lines.append("")
        for item in fact["issues"]:
            lines.append(f"- [{item.get('level', 'P1')}] {item.get('msg', '')}")
    issues = (review or {}).get("issues") or []
    if issues:
        lines.append("")
        lines.append("**质检遗留问题（出发前请人工核实）**")
        lines.append("")
        for item in issues:
            lines.append(f"- [{item.get('level', 'P1')}] {item.get('msg') or item.get('message') or item.get('detail') or ''}")
    if itinerary.get("assumptions"):
        lines.append("")
        lines.append("**使用说明**")
        lines.append("")
        for item in itinerary["assumptions"]:
            lines.append(f"- {item}")
    lines.append("")
    lines.append("---")
    lines.append("*本行程由 TripPlanner Agent 自动生成，可在对话中继续调整。*")

    return "\n".join(lines).strip() + "\n"
