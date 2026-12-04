"""行程质量断言：把"这份行程算不算合格"写成可执行的检查。

和 critic 的区别：critic 是产品内质检（会给模型再打一次分，口径会漂），
这里是**回归评估**用的硬断言——同样的 case 跑两遍，通过率必须可比较。
所以每条检查只看可计算的事实，不调用任何模型。

用法见 `scripts/eval_runs.py`；断言定义在 `eval/cases.json` 的 `assert` 字段。
"""

from __future__ import annotations

from typing import Any, Callable

from app.agents.common import day_span_minutes


def _days(state: dict[str, Any]) -> list[dict[str, Any]]:
    draft = state.get("draft") or {}
    return list(draft.get("days") or [])


def _titles(day: dict[str, Any]) -> str:
    return "｜".join(str(a.get("title") or "") for a in day.get("activities") or [])


def _day_at(state: dict[str, Any], day_no: int) -> dict[str, Any] | None:
    for day in _days(state):
        if int(day.get("day") or 0) == int(day_no):
            return day
    return None


# ------------------------------------------------------------------ 检查项
_RETURN_WORDS = ("返程", "机场", "车站", "高铁", "航班", "退房", "火车站")


def _days_is(state, spec) -> tuple[bool, str]:
    want = int(spec["value"])
    got = len(_days(state))
    return got == want, f"天数 {got}，期望 {want}"


def _days_between(state, spec) -> tuple[bool, str]:
    low, high = int(spec["min"]), int(spec["max"])
    got = len(_days(state))
    return low <= got <= high, f"天数 {got}，期望 {low}~{high}"


def _each_day_has_activity(state, spec) -> tuple[bool, str]:
    days = _days(state)
    # 末日可以是纯返程日（上午退房、赶机场），没有景点是合理设计，不是排漏了
    if spec.get("except_last"):
        days = days[:-1]
    empty = [
        d.get("day")
        for d in days
        if not any(a.get("kind") != "meal" for a in d.get("activities") or [])
    ]
    return not empty, "空白天：" + (", ".join(str(x) for x in empty) or "无")


def _each_day_has_meals(state, spec) -> tuple[bool, str]:
    least = int(spec.get("value") or 2)
    short = [d.get("day") for d in _days(state) if len(d.get("meals") or []) < least]
    return not short, f"餐饮不足 {least} 顿的天：" + (", ".join(str(x) for x in short) or "无")


def _hotel_before_last_day(state, spec) -> tuple[bool, str]:
    days = _days(state)
    missing = [d.get("day") for d in days[:-1] if not d.get("hotel")]
    return not missing, "缺住宿的天：" + (", ".join(str(x) for x in missing) or "无")


def _max_day_span(state, spec) -> tuple[bool, str]:
    limit = int(spec.get("value") or 720)
    over = [(d.get("day"), day_span_minutes(d)) for d in _days(state) if day_span_minutes(d) > limit]
    detail = "、".join(f"第{d}天{a // 60}h" for d, a in over) or "无"
    return not over, f"超过 {limit // 60}h 的天：{detail}"


def _budget_within_pct(state, spec) -> tuple[bool, str]:
    draft = state.get("draft") or {}
    fit = draft.get("budget_fit") or {}
    if not fit:
        return False, "没有 budget_fit，无法判断预算"
    limit = float(spec.get("value") or 5)
    user_budget = float(fit.get("user_budget") or 0)
    if not user_budget:
        return True, "用户未设预算，跳过"
    gap = float(fit.get("gap") or 0)
    pct = gap / user_budget * 100
    return pct <= limit, f"超预算 {pct:.1f}%（上限 {limit:.0f}%）"


def _budget_ok_or_disclosed(state, spec) -> tuple[bool, str]:
    """预算合格有两种形态：压在预算内，或者超了但如实说清缺口与可选项。

    只卡"必须压进预算"是不现实的——北京三口之家三亚 5 天给 16000，谁也压不进去。
    真正不能接受的是：超 40% 还装作没事，交付一份用户到现场才发现钱不够的行程。
    """
    draft = state.get("draft") or {}
    fit = draft.get("budget_fit") or {}
    if not fit:
        return False, "没有 budget_fit，无法判断预算"
    budget = float(fit.get("user_budget") or 0)
    total = float(fit.get("total") or 0)
    if not budget:
        return True, "用户未设预算，跳过"
    limit = float(spec.get("value") or 5)
    gap = float(fit.get("gap") or (total - budget))
    pct = gap / budget * 100
    if pct <= limit:
        return True, f"超预算 {pct:.1f}%，在 {limit:.0f}% 以内"
    text = str(draft.get("summary") or "") + "｜" + "｜".join(str(x) for x in draft.get("assumptions") or [])
    disclosed = ("预算缺口" in text or "超出预算" in text) and ("可选" in text or "建议" in text)
    if disclosed:
        return True, f"超预算 {pct:.1f}%，已披露缺口与可选方案"
    return False, f"超预算 {pct:.1f}%，且没有向用户说明缺口"


def _day_city(state, spec) -> tuple[bool, str]:
    day = _day_at(state, int(spec["day"]))
    if not day:
        return False, f"第 {spec['day']} 天不存在"
    want = str(spec["city"])
    got = str(day.get("city") or "")
    return want in got or got in want, f"第 {spec['day']} 天城市 {got}，期望 {want}"


def _day_has(state, spec) -> tuple[bool, str]:
    day = _day_at(state, int(spec["day"]))
    if not day:
        return False, f"第 {spec['day']} 天不存在"
    hit = str(spec["text"]) in _titles(day)
    return hit, f"第 {spec['day']} 天{'含' if hit else '不含'}「{spec['text']}」：{_titles(day)[:80]}"


def _day_lacks(state, spec) -> tuple[bool, str]:
    day = _day_at(state, int(spec["day"]))
    if not day:
        return False, f"第 {spec['day']} 天不存在"
    hit = str(spec["text"]) in _titles(day)
    return not hit, f"第 {spec['day']} 天{'仍含' if hit else '已不含'}「{spec['text']}」"


def _no_text(state, spec) -> tuple[bool, str]:
    text = str(spec["text"])
    draft = state.get("draft") or {}
    haystack = "｜".join(
        [str(draft.get("title") or ""), str(draft.get("summary") or "")]
        + [_titles(d) for d in _days(state)]
        + ["｜".join(str(m.get("name") or "") for m in d.get("meals") or []) for d in _days(state)]
    )
    hit = text in haystack
    return not hit, f"整稿{'仍含' if hit else '不含'}「{text}」"


def _no_duplicate_poi(state, spec) -> tuple[bool, str]:
    seen: dict[str, int] = {}
    dups: list[str] = []
    for day in _days(state):
        for act in day.get("activities") or []:
            if act.get("kind") == "meal":
                continue  # 餐也进了时间轴，"就近解决"这种占位名几天重名是正常的
            name = str(act.get("title") or "").strip()
            if not name:
                continue
            if name in seen and seen[name] != day.get("day"):
                dups.append(f"「{name}」D{seen[name]}↔D{day.get('day')}")
            seen.setdefault(name, day.get("day"))
    return not dups, "重复景点：" + ("、".join(dups) or "无")


def _framework(state, spec) -> tuple[bool, str]:
    want = bool(spec.get("value", True))
    got = bool((state.get("draft") or {}).get("framework"))
    return got == want, f"framework={got}，期望 {want}"


def _has_long_transport(state, spec) -> tuple[bool, str]:
    legs = (state.get("draft") or {}).get("long_transport") or []
    return bool(legs), f"大交通 {len(legs)} 段"


def _answer_nonempty(state, spec) -> tuple[bool, str]:
    answer = str(state.get("answer") or "")
    return bool(answer.strip()), f"回答 {len(answer)} 字"


def _answer_contains(state, spec) -> tuple[bool, str]:
    answer = str(state.get("answer") or "")
    hit = str(spec["text"]) in answer
    return hit, f"回答{'含' if hit else '不含'}「{spec['text']}」"


def _intent_is(state, spec) -> tuple[bool, str]:
    got = str(state.get("intent") or "")
    want = str(spec["value"])
    return got == want, f"intent={got}，期望 {want}"


def _no_error(state, spec) -> tuple[bool, str]:
    error = str(state.get("error") or "")
    return not error, f"error={error or '无'}"


def _last_day_is_return(state, spec) -> tuple[bool, str]:
    """末日可以没有景点，但必须交代返程。

    `each_day_has_activity` 的 `except_last` 放宽了"末日有没有活动"，这里补上落点：
    最后一天的备注/主题/活动里得出现返程信号（机场、车站、退房、返程日…）。
    否则"返程日"就成了一句空话，用户看到的是一张没头没尾的空白日。
    """
    days = _days(state)
    if not days:
        return False, "没有行程"
    last = days[-1]
    text = " ".join(
        [str(last.get("theme") or ""), str(last.get("notes") or "")]
        + [str(act.get("title") or "") for act in last.get("activities") or []]
        + [str(leg.get("summary") or "") for leg in last.get("transport") or []]
    )
    hit = any(word in text for word in _RETURN_WORDS)
    return hit, f"末日返程提示：{'有' if hit else '无'}"


_CHECKS: dict[str, Callable[[dict[str, Any], dict[str, Any]], tuple[bool, str]]] = {
    "days_is": _days_is,
    "days_between": _days_between,
    "each_day_has_activity": _each_day_has_activity,
    "last_day_is_return": _last_day_is_return,
    "each_day_has_meals": _each_day_has_meals,
    "hotel_before_last_day": _hotel_before_last_day,
    "max_day_span": _max_day_span,
    "budget_within_pct": _budget_within_pct,
    "budget_ok_or_disclosed": _budget_ok_or_disclosed,
    "day_city": _day_city,
    "day_has": _day_has,
    "day_lacks": _day_lacks,
    "no_text": _no_text,
    "no_duplicate_poi": _no_duplicate_poi,
    "framework": _framework,
    "has_long_transport": _has_long_transport,
    "answer_nonempty": _answer_nonempty,
    "answer_contains": _answer_contains,
    "intent_is": _intent_is,
    "no_error": _no_error,
}


def run_assertions(case: dict[str, Any], state: dict[str, Any]) -> list[dict[str, Any]]:
    """跑一条 case 的全部断言，返回逐条结果（ok / detail）。"""
    results: list[dict[str, Any]] = []
    for spec in case.get("assert") or []:
        kind = str(spec.get("type") or "")
        check = _CHECKS.get(kind)
        if check is None:
            results.append({"type": kind, "ok": False, "detail": f"未知断言类型：{kind}"})
            continue
        try:
            ok, detail = check(state, spec)
        except Exception as exc:  # noqa: BLE001
            ok, detail = False, f"断言执行失败：{exc}"
        results.append({"type": kind, "ok": bool(ok), "detail": detail, "spec": spec})
    return results


def case_passed(results: list[dict[str, Any]]) -> bool:
    return bool(results) and all(item["ok"] for item in results)
