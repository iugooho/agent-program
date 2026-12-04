"""「第 N 天换成 X」的按天点名：解析 → 锁定 → 排程不被优化掉。"""

from __future__ import annotations

from typing import Any

from app.agents import adjust_agent, planner_agent


# ------------------------------------------------------------------ 解析
def test_parse_replace_day() -> None:
    got = adjust_agent.parse_day_focus("把第二天改成沙溪古镇一日游，其他保持不变")
    assert got == {"day": 2, "keyword": "沙溪古镇", "mode": "replace"}


def test_parse_chinese_and_arabic_day() -> None:
    assert adjust_agent.parse_day_focus("第3天换成洱海生态廊道")["day"] == 3
    assert adjust_agent.parse_day_focus("第 4 天改为喜洲古镇")["day"] == 4


def test_parse_append_mode() -> None:
    got = adjust_agent.parse_day_focus("第2天再加上崇圣寺三塔")
    assert got is not None
    assert got["mode"] == "append"
    assert got["keyword"] == "崇圣寺三塔"


def test_parse_without_verb_uses_rest() -> None:
    got = adjust_agent.parse_day_focus("第二天 沙溪古镇")
    assert got is not None and got["keyword"] == "沙溪古镇"


def test_parse_rejects_non_day_instruction() -> None:
    assert adjust_agent.parse_day_focus("预算降到 6000") is None
    assert adjust_agent.parse_day_focus("加一天") is None


def test_city_of_day_reads_draft() -> None:
    draft = {"days": [{"day": 1, "city": "大理"}, {"day": 2, "city": "丽江"}]}
    assert adjust_agent._city_of_day(draft, 2) == "丽江"
    assert adjust_agent._city_of_day(draft, 9) == ""


# ------------------------------------------------------------------ 锁定排程
def _assign() -> list[dict[str, Any]]:
    return [
        {"day": 1, "city": "大理", "morning": ["a"], "afternoon": ["b"], "evening": ["c"]},
        {"day": 2, "city": "大理", "morning": ["d"], "afternoon": ["e"], "evening": []},
    ]


def test_apply_day_focus_replace_clears_that_day() -> None:
    req = {"_day_focus": {"2": ["shaxi"]}, "_day_focus_mode": "replace"}
    days = planner_agent.apply_day_focus(_assign(), req)
    assert days[1]["morning"] == ["shaxi"]
    assert days[1]["afternoon"] == []
    assert days[1]["evening"] == []
    # 别的天不动
    assert days[0]["morning"] == ["a"]


def test_apply_day_focus_append_keeps_existing() -> None:
    req = {"_day_focus": {"2": ["shaxi"]}, "_day_focus_mode": "append"}
    days = planner_agent.apply_day_focus(_assign(), req)
    assert days[1]["afternoon"] == ["e", "shaxi"]


def test_pinned_ids_flattens_all_days() -> None:
    assert planner_agent.pinned_ids({"_day_focus": {"1": ["x"], "3": ["y", "z"]}}) == {"x", "y", "z"}
    assert planner_agent.pinned_ids({}) == set()


# ------------------------------------------------------------------ 不被"过远"规则剪掉
def test_prune_far_groups_keeps_pinned_far_poi() -> None:
    near = {"id": "n1", "name": "近点", "location": (100.17, 25.61)}
    far = {"id": "far", "name": "沙溪古镇", "location": (99.85, 26.32)}  # 约 90 km
    city = {"name": "大理", "center": (100.16, 25.60)}
    groups = {"上午": [far], "下午": [near], "晚上": []}

    kept = planner_agent._prune_far_groups(groups, city, (100.16, 25.60))
    assert [p["id"] for p in kept["上午"]] == []  # 没点名 → 远点被剪

    kept = planner_agent._prune_far_groups(groups, city, (100.16, 25.60), pinned={"far"})
    assert [p["id"] for p in kept["上午"]] == ["far"]


def test_build_candidates_includes_far_pinned() -> None:
    research = {
        "cities": [
            {
                "name": "大理",
                "center": (100.16, 25.60),
                "attractions": [
                    {"id": "far", "name": "沙溪古镇", "location": (99.85, 26.32), "score": 10},
                    {"id": "near", "name": "大理古城", "location": (100.16, 25.69), "score": 90},
                ],
                "hotels": [],
                "foods": [],
            }
        ]
    }
    plain = planner_agent.build_candidates({"travel_type": "自由行"}, research)
    assert [a["id"] for a in plain["cities"]["大理"]["attractions"]] == ["near"]

    focused = planner_agent.build_candidates({"_day_focus": {"2": ["far"]}}, research)
    ids = [a["id"] for a in focused["cities"]["大理"]["attractions"]]
    assert "far" in ids and "near" in ids


def test_farthest_name_picks_the_long_leg() -> None:
    groups = {
        "上午": [{"name": "沙溪古镇", "location": (99.85, 26.32)}],
        "下午": [{"name": "大理古城", "location": (100.16, 25.69)}],
        "晚上": [],
    }
    assert planner_agent._farthest_name(groups, (100.16, 25.60)) == "沙溪古镇"


# ------------------------------------------------------------------ 摘要不许和住宿打架
def test_sanitize_summary_drops_impossible_stay_claim() -> None:
    days = [{"day": 1, "hotel": {"city": "大理", "name": "古城客栈"}}]
    summary = "以大理古城为住宿基地，第2天专程住沙溪一晚避免跨城赶路，其余天数围绕苍山展开。"
    cleaned = planner_agent._sanitize_summary(summary, days)
    assert "住沙溪" not in cleaned
    assert "大理古城为住宿基地" in cleaned


def test_sanitize_summary_keeps_legit_stay_claim() -> None:
    days = [{"day": 2, "hotel": {"city": "沙溪", "name": "沙溪客栈"}}]
    summary = "第2天住沙溪一晚，避开往返赶路。"
    assert "住沙溪" in planner_agent._sanitize_summary(summary, days)


def test_sanitize_summary_no_hotel_leaves_text_alone() -> None:
    summary = "住沙溪一晚。"
    assert planner_agent._sanitize_summary(summary, [{"day": 1, "hotel": None}]) == summary
