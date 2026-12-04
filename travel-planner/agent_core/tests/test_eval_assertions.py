"""评估断言自测：断言本身必须是确定性的，改错了要能被这组用例接住。

不调模型、不联网：直接给一份手搓 draft，逐条验证 ok/detail。
"""

from __future__ import annotations

import json
from pathlib import Path

from app.eval_assertions import case_passed, run_assertions

CASES = Path(__file__).resolve().parents[1] / "eval" / "cases.json"


def _activity(title: str, time: str = "09:00-11:00") -> dict:
    return {"title": title, "time": time, "period": "上午"}


def _state(**over):
    draft = {
        "title": "西安 2 日",
        "summary": "休闲两日",
        "total_cost": 3200,
        "budget_fit": {"over": False, "total": 3200, "user_budget": 4000, "gap": 0},
        "long_transport": [{"leg": "去程", "mode": "高铁", "price": 263}],
        "days": [
            {
                "day": 1,
                "city": "西安",
                "activities": [_activity("兵马俑"), _activity("回民街", "15:00-17:00")],
                "meals": [{"slot": "午餐", "name": "biangbiang 面"}, {"slot": "晚餐", "name": "泡馍"}],
                "hotel": {"name": "钟楼附近酒店"},
            },
            {
                "day": 2,
                "city": "西安",
                "activities": [_activity("城墙")],
                "meals": [{"slot": "午餐", "name": "肉夹馍"}, {"slot": "晚餐", "name": "葫芦头"}],
                "hotel": None,
            },
        ],
    }
    state = {"intent": "plan", "error": "", "answer": "", "draft": draft}
    state.update(over)
    return state


def _run(case_asserts, state):
    return run_assertions({"assert": case_asserts}, state)


def test_happy_path_passes_all():
    results = _run(
        [
            {"type": "days_is", "value": 2},
            {"type": "each_day_has_activity"},
            {"type": "each_day_has_meals", "value": 2},
            {"type": "hotel_before_last_day"},
            {"type": "budget_within_pct", "value": 5},
            {"type": "day_has", "day": 1, "text": "兵马俑"},
            {"type": "no_duplicate_poi"},
            {"type": "has_long_transport"},
        ],
        _state(),
    )
    assert case_passed(results), [r for r in results if not r["ok"]]


def test_days_mismatch_is_reported():
    results = _run([{"type": "days_is", "value": 5}], _state())
    assert not results[0]["ok"]
    assert "天数 2" in results[0]["detail"]


def test_missing_hotel_before_last_day_fails():
    state = _state()
    state["draft"]["days"][0]["hotel"] = None
    results = _run([{"type": "hotel_before_last_day"}], state)
    assert not results[0]["ok"]
    assert "1" in results[0]["detail"]


def test_overlong_day_fails():
    state = _state()
    state["draft"]["days"][0]["activities"][0]["time"] = "07:30-21:30"
    results = _run([{"type": "max_day_span", "value": 720}], state)
    assert not results[0]["ok"]
    assert "第1天" in results[0]["detail"]


def test_budget_gap_uses_user_budget():
    state = _state()
    state["draft"]["budget_fit"] = {"over": True, "total": 4600, "user_budget": 4000, "gap": 600}
    results = _run([{"type": "budget_within_pct", "value": 5}], state)
    assert not results[0]["ok"]
    assert "15.0%" in results[0]["detail"]


def test_no_budget_fit_is_failure_not_silent_pass():
    state = _state()
    state["draft"]["budget_fit"] = {}
    results = _run([{"type": "budget_within_pct", "value": 5}], state)
    assert not results[0]["ok"]


def test_missing_day_is_failure():
    results = _run([{"type": "day_has", "day": 9, "text": "沙溪"}], _state())
    assert not results[0]["ok"]
    assert "不存在" in results[0]["detail"]


def test_duplicate_poi_detected():
    state = _state()
    state["draft"]["days"][1]["activities"].append(_activity("兵马俑", "15:00-17:00"))
    results = _run([{"type": "no_duplicate_poi"}], state)
    assert not results[0]["ok"]
    assert "兵马俑" in results[0]["detail"]


def test_day_lacks():
    ok = _run([{"type": "day_lacks", "day": 2, "text": "兵马俑"}], _state())
    bad = _run([{"type": "day_lacks", "day": 1, "text": "兵马俑"}], _state())
    assert ok[0]["ok"] and not bad[0]["ok"]


def test_intent_and_answer_checks():
    state = _state(intent="ask", answer="第三天 08:30 出发，带身份证和充电宝。")
    results = _run(
        [
            {"type": "intent_is", "value": "ask"},
            {"type": "answer_nonempty"},
            {"type": "answer_contains", "text": "08:30"},
        ],
        state,
    )
    assert case_passed(results)


def test_error_check():
    assert not _run([{"type": "no_error"}], _state(error="planner 执行失败：boom"))[0]["ok"]
    assert _run([{"type": "no_error"}], _state())[0]["ok"]


def test_unknown_type_fails_loudly():
    results = _run([{"type": "looks_nice"}], _state())
    assert not results[0]["ok"]
    assert "未知断言类型" in results[0]["detail"]


def test_empty_asserts_is_not_pass():
    assert not case_passed(_run([], _state()))


def test_budget_ok_or_disclosed():
    gap_state = _state()
    gap_state["draft"]["budget_fit"] = {"over": True, "total": 22356, "user_budget": 16000, "gap": 6356}

    silent = _run([{"type": "budget_ok_or_disclosed", "value": 5}], gap_state)
    assert not silent[0]["ok"]
    assert "没有向用户说明缺口" in silent[0]["detail"]

    gap_state["draft"]["summary"] = (
        "预算缺口 ¥6356（预计 ¥22356，超出预算 40%），当前方案压不到 ¥16000 以内。"
        "可选：加预算 / 砍掉 1 天 / 换目的地。"
    )
    disclosed = _run([{"type": "budget_ok_or_disclosed", "value": 5}], gap_state)
    assert disclosed[0]["ok"]
    assert "已披露" in disclosed[0]["detail"]

    inside = _run([{"type": "budget_ok_or_disclosed", "value": 5}], _state())
    assert inside[0]["ok"]


def test_each_day_activity_except_last():
    state = _state()
    state["draft"]["days"].append(
        {"day": 3, "city": "西安", "activities": [], "meals": [], "hotel": None, "notes": "返程日"}
    )
    strict = _run([{"type": "each_day_has_activity"}], state)
    assert not strict[0]["ok"]
    lenient = _run([{"type": "each_day_has_activity", "except_last": True}], state)
    assert lenient[0]["ok"]


def test_last_day_is_return_accepts_return_note():
    state = _state()
    state["draft"]["days"][-1]["activities"] = []
    state["draft"]["days"][-1]["notes"] = "当天返程，中午退房后前往机场，不再安排景点"
    out = run_assertions({"assert": [{"type": "last_day_is_return"}]}, state)
    assert out[0]["ok"]


def test_last_day_is_return_rejects_empty_day_without_note():
    state = _state()
    state["draft"]["days"][-1]["activities"] = []
    state["draft"]["days"][-1]["notes"] = ""
    out = run_assertions({"assert": [{"type": "last_day_is_return"}]}, state)
    assert not out[0]["ok"]
    assert "无" in out[0]["detail"]


def test_cases_file_has_only_known_types():
    """cases.json 里的 type 必须都能被断言表接住，写错一个字母就等于这条在混失败。"""
    data = json.loads(CASES.read_text(encoding="utf-8"))
    known = {
        "days_is", "days_between", "each_day_has_activity", "last_day_is_return",
        "each_day_has_meals",
        "hotel_before_last_day", "max_day_span", "budget_within_pct", "budget_ok_or_disclosed",
        "day_city", "day_has", "day_lacks", "no_text", "no_duplicate_poi", "framework",
        "has_long_transport", "answer_nonempty", "answer_contains", "intent_is", "no_error",
    }
    used = {spec["type"] for case in data["cases"] for spec in case["assert"]}
    assert used <= known, f"未知断言类型：{used - known}"
    ids = [case["id"] for case in data["cases"]]
    assert len(ids) == len(set(ids)), "case id 重复"
