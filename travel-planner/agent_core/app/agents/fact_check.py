"""事实核对：出稿前的确定性校验，不调模型。

质检查的是"结构合不合理"——超预算、跨天重复、单日跨度太长；
它查不了"这条是不是编的"。模型排程时完全可能补一个不在候选集里的点、
把隔壁城市的点挪过来、或者把没取到票价的点写成"免费"，
这些在结构、预算、时间轴上都看不出来，但恰好是最伤可信度的部分。

这里只做能用代码判定的比对：
  来源   每个点位是否真的来自调研结果，有没有跨城搬点
  定位   有没有可用经纬度
  时间   排的时间是不是在开放窗口之前
  价格   写着 ¥0 却没取到票价，是不是把"未知"说成了"免费"
  算术   分项加总对不对得上总价，餐饮小计与人均是否自洽
  覆盖   需求里的城市有没有哪座一天都没排上

输出只写进 draft["fact_check"] 与轨迹，不阻断出稿：
缺数据是常态，如实标注比假装完整更有用。
"""

from __future__ import annotations

import re
from typing import Any

from app.tools.route import parse_open_window
from app.utils.geo import parse_location
from app.utils.text import short_city

# 同一个 code 最多列几条：问题成片出现时逐条列会把行程单撑爆，
# 保留前几条给用户看清是什么问题，剩下的折算成一句"另有 N 处"
MAX_PER_CODE = 3

_NAME_SUFFIX = ("风景名胜区", "旅游景区", "风景区", "景区", "公园")
_FREE_WORDS = ("免费", "免票", "无需门票", "不收费")


def _norm(name: Any) -> str:
    """名称归一：去空白、去"景区/公园"这类后缀，用于同名比对。

    只做这两个动作。再往下削（去"古镇""寺"之类）会把
    "沙溪古镇"和"沙溪"这类不同层级的地名混成一个，反而制造假匹配。
    """
    text = re.sub(r"[\s\u3000]+", "", str(name or ""))
    for suffix in _NAME_SUFFIX:
        if text.endswith(suffix) and len(text) > len(suffix) + 1:
            return text[: -len(suffix)]
    return text


def _num(value: Any) -> float:
    try:
        return float(value)
    except (TypeError, ValueError):
        return 0.0


def _minutes(text: Any) -> int | None:
    matched = re.match(r"\s*(\d{1,2}):(\d{2})", str(text or ""))
    if not matched:
        return None
    return int(matched.group(1)) * 60 + int(matched.group(2))


def _clock(minutes: int) -> str:
    return f"{minutes // 60:02d}:{minutes % 60:02d}"


def _issue(level: str, code: str, msg: str, day: Any = None, subject: str = "") -> dict[str, Any]:
    return {"level": level, "code": code, "day": day, "subject": subject, "msg": msg}


def _says_free(poi: dict[str, Any] | None) -> bool:
    """票价字段里明确写了"免费"的，才算已知免费。"""
    if not poi:
        return False
    for key in ("ticket", "price", "ticket_note"):
        text = str(poi.get(key) or "")
        if any(word in text for word in _FREE_WORDS):
            return True
    return False


def _ticket_amount(poi: dict[str, Any] | None) -> float:
    """从票价字段里取金额。取不到（空、"暂无"、"免费"）返回 0。

    高德的票价格式很杂："75"、"￥75","75元/人"、"免费","暂无报价"。
    只认第一个数字，宁可少判也不误判——把"75-142元"取成 75 是可接受的近似。
    """
    if not poi:
        return 0.0
    for key in ("ticket", "ticket_price", "price"):
        text = str(poi.get(key) or "")
        if not text or any(word in text for word in _FREE_WORDS):
            continue
        matched = re.search(r"\d+(?:\.\d+)?", text)
        if matched:
            return float(matched.group())
    return 0.0


def _index(research: dict[str, Any]) -> tuple[dict, dict, dict, dict, list[str]]:
    """把调研结果摊平成按 id 与按名称的两套索引。

    名称索引带城市维度：同名不同城的"古城""博物馆"很常见，
    不带城市会把大理的"古城"匹配到丽江的候选上，反而放过真正的串城错误。
    """
    attractions: dict[str, dict[str, Any]] = {}
    foods: dict[str, dict[str, Any]] = {}
    hotels: dict[str, dict[str, Any]] = {}
    by_name: dict[tuple[str, str], dict[str, Any]] = {}
    cities: list[str] = []

    for city in research.get("cities") or []:
        if not isinstance(city, dict):
            continue
        cname = short_city(city.get("name") or city.get("input_name") or "")
        if cname:
            cities.append(cname)
        for bucket, target in (("attractions", attractions), ("foods", foods), ("hotels", hotels)):
            for poi in city.get(bucket) or []:
                if not isinstance(poi, dict):
                    continue
                row = dict(poi)
                row["_city"] = cname
                pid = str(poi.get("id") or "")
                if pid:
                    target[pid] = row
                if bucket == "attractions":
                    key = _norm(poi.get("name"))
                    if key:
                        by_name.setdefault((cname, key), row)
    return attractions, foods, hotels, by_name, cities


def _compress(issues: list[dict[str, Any]]) -> list[dict[str, Any]]:
    kept: list[dict[str, Any]] = []
    counter: dict[str, int] = {}
    for item in issues:
        code = item["code"]
        counter[code] = counter.get(code, 0) + 1
        if counter[code] <= MAX_PER_CODE:
            kept.append(item)
    for code, total in counter.items():
        if total > MAX_PER_CODE:
            sample = next(i for i in issues if i["code"] == code)
            kept.append(
                _issue(
                    sample["level"],
                    f"{code}_more",
                    f"同类问题另有 {total - MAX_PER_CODE} 处，未逐条列出",
                )
            )
    return kept


def check(
    draft: dict[str, Any],
    research: dict[str, Any] | None,
    requirements: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """核对一份行程，返回可直接挂到 draft["fact_check"] 的报告。"""
    req = requirements or draft.get("requirements") or {}
    people = int(_num(req.get("people")) or 1) or 1
    days = draft.get("days") or []

    if not days:
        return {
            "checked": 0,
            "issues": [_issue("P1", "empty", "行程没有任何一天内容，无法核对来源")],
            "counts": {"P0": 0, "P1": 1},
            "ok": False,
            "summary": "行程为空，无可核对内容",
        }

    # 跨境框架版本来就没有点位数据，按"空行程"报错只会淹没真正的问题
    if draft.get("framework"):
        return {
            "checked": 0,
            "issues": [],
            "counts": {"P0": 0, "P1": 0},
            "ok": True,
            "skipped": True,
            "summary": "跨境框架版：境外点位未接入数据源，无点位可核对",
        }

    attractions, foods, hotels, by_name, _ = _index(research or {})
    issues: list[dict[str, Any]] = []
    checked = 0

    for day in days:
        day_no = day.get("day")
        dcity = short_city(day.get("city") or "")
        if not day.get("date"):
            issues.append(_issue("P1", "no_date", f"D{day_no} 没有日期，无法按日核对开放与天气", day_no))

        for act in day.get("activities") or []:
            if act.get("kind") == "meal":
                continue
            title = str(act.get("title") or "").strip()
            if not title:
                continue
            checked += 1
            pid = str(act.get("poi_id") or "")
            poi = attractions.get(pid) if pid else None

            if pid and poi is None:
                issues.append(
                    _issue(
                        "P0",
                        "poi_unknown",
                        f"D{day_no}「{title}」不在调研结果里（候选集中没有这个点），"
                        "可能是编排阶段补出来的，请核实是否真实存在、是否已改名",
                        day_no,
                        title,
                    )
                )
            elif poi is None:
                poi = by_name.get((dcity, _norm(title)))
                if poi is None:
                    issues.append(
                        _issue(
                            "P1",
                            "poi_no_source",
                            f"D{day_no}「{title}」没有 POI 编号，也没有同名调研记录，"
                            "请核实该点是否存在、当天是否营业",
                            day_no,
                            title,
                        )
                    )

            if poi and poi.get("_city") and dcity and poi["_city"] != dcity:
                issues.append(
                    _issue(
                        "P1",
                        "cross_city",
                        f"D{day_no} 当天在{dcity}，但「{title}」属于{poi['_city']}，"
                        "若不是顺路请换成本城点位",
                        day_no,
                        title,
                    )
                )

            if not parse_location(act.get("location")):
                issues.append(
                    _issue(
                        "P1",
                        "no_coords",
                        f"D{day_no}「{title}」没有可用经纬度，地图上定位不到，出发前请再确认地址",
                        day_no,
                        title,
                    )
                )

            # ¥0 有两种含义：真的免费，或者根本没取到票价。后者被写进行程单就是假信息。
            # 点本身就查不到来源时不重复报——上一条已经说过"请核实该点"，再提票价只是噪声
            if poi is not None and not _says_free(poi):
                cost = _num(act.get("cost"))
                amount = _ticket_amount(poi)
                if cost == 0 and amount > 0:
                    issues.append(
                        _issue(
                            "P1",
                            "ticket_missing",
                            f"D{day_no}「{title}」票面 ¥{amount:.0f}，但费用记成 ¥0，门票没计进去",
                            day_no,
                            title,
                        )
                    )
                elif cost == 0:
                    issues.append(
                        _issue(
                            "P1",
                            "free_unknown",
                            f"D{day_no}「{title}」没取到票价，行程单按 ¥0 记成了免费，现场可能收费",
                            day_no,
                            title,
                        )
                    )
                elif amount > 0 and abs(cost - amount * people) > max(5.0, amount * people * 0.2):
                    issues.append(
                        _issue(
                            "P1",
                            "ticket_math",
                            f"D{day_no}「{title}」票面 ¥{amount:.0f} × {people} 人 应为 ¥{amount * people:.0f}，"
                            f"行程单记 ¥{cost:.0f}，请确认是否漏算或已含优惠",
                            day_no,
                            title,
                        )
                    )

            open_text = (poi or {}).get("open_time") or act.get("open_time")
            window = parse_open_window(open_text)
            start = _minutes(act.get("time"))
            if window and start is not None and start < window[0] - 15:
                issues.append(
                    _issue(
                        "P1",
                        "open_early",
                        f"D{day_no}「{title}」排在 {act.get('time')}，"
                        f"但开放时间 {_clock(window[0])} 起，到场要等门",
                        day_no,
                        title,
                    )
                )

        for meal in day.get("meals") or []:
            name = str(meal.get("name") or "").strip()
            if not name:
                continue
            pid = str(meal.get("poi_id") or "")
            if pid and pid not in foods:
                issues.append(
                    _issue(
                        "P1",
                        "meal_unknown",
                        f"D{day_no} 的「{name}」不在餐饮候选里，可能是编排时补的店，请确认是否营业",
                        day_no,
                        name,
                    )
                )
            unit = _num(meal.get("unit_cost"))
            total = _num(meal.get("avg_cost"))
            if unit and total and abs(unit * people - total) > max(5.0, total * 0.05):
                issues.append(
                    _issue(
                        "P1",
                        "meal_math",
                        f"D{day_no}「{name}」人均 ¥{unit:.0f} × {people} 人 与 小计 ¥{total:.0f} 对不上",
                        day_no,
                        name,
                    )
                )

        hotel = day.get("hotel") or {}
        hname = str(hotel.get("name") or "").strip()
        hpid = str(hotel.get("poi_id") or "")
        if hname and hpid and hpid not in hotels:
            issues.append(
                _issue(
                    "P1",
                    "hotel_unknown",
                    f"D{day_no} 住宿「{hname}」不在酒店候选里，房价与房态需重新确认",
                    day_no,
                    hname,
                )
            )

    # 分项与总价：这一条能抓到"某一处数字是后改的，其余没跟着动"
    if draft.get("total_cost") is not None:
        summed = sum(_num(d.get("day_cost")) for d in days)
        total = _num(draft.get("total_cost"))
        if total and abs(summed - total) > max(10.0, total * 0.01):
            issues.append(
                _issue(
                    "P1",
                    "cost_mismatch",
                    f"各日费用相加 ¥{summed:.0f}，与总费用 ¥{total:.0f} 相差 ¥{abs(summed - total):.0f}，"
                    "说明有一处金额没有同步重算",
                )
            )

    # 需求里的城市有没有被整座漏掉（天数不够时最容易发生）
    planned = {short_city(d.get("city") or "") for d in days}
    for name in req.get("destinations") or []:
        city = short_city(name)
        if city and city not in planned:
            issues.append(
                _issue(
                    "P1",
                    "missing_city",
                    f"「{city}」在需求里，但行程里一天都没排上（天数不够，或该城候选点为空）",
                    None,
                    city,
                )
            )

    issues = _compress(issues)
    p0 = sum(1 for item in issues if item["level"] == "P0")
    p1 = len(issues) - p0
    if issues:
        summary = f"核对 {checked} 个点位：{p0} 处来源冲突、{p1} 处待确认"
    else:
        summary = f"核对 {checked} 个点位，未发现来源或时间冲突"

    return {
        "checked": checked,
        "issues": issues,
        "counts": {"P0": p0, "P1": p1},
        "ok": p0 == 0,
        "summary": summary,
    }
