"""排期精度：开放时间、日落与节假日缓冲必须真的影响时间轴和质检结果。

背景：过去 `open_time` 只是抄进行程单，排程按"到达即游览"算，会出现
"17:40 到博物馆、还写建议游玩 2 小时"这种去不了的行程。这组用例把三件事钉死：
1. 早到要顺延到开门，临闭馆要压缩时长，已闭馆要报警告；
2. 晚上排户外要带日落参考，周末要多留排队余量；
3. 质检要把这些警告升级成 P0/P1，修复逻辑要能把闭馆点剔掉。
"""

from __future__ import annotations

from datetime import date

from app.agents.critic_agent import rule_issues
from app.agents.planner_agent import repair_assignment
from app.tools.route import (
    build_day_activities,
    closed_weekdays,
    is_peak_day,
    parse_open_window,
    schedule_period,
)
from app.utils.sun import sun_times


def _poi(name: str, open_time: str = "", **extra) -> dict:
    poi = {
        "id": name,
        "name": name,
        "city": "成都",
        "location": (30.6595, 104.0658),
        "open_time": open_time,
        "ticket": 0,
        "duration_min": 120,
    }
    poi.update(extra)
    return poi


def test_parse_open_window_handles_common_formats() -> None:
    assert parse_open_window("09:00-17:00") == (540, 1020)
    assert parse_open_window("8:30 - 18:00（17:30 停止入场）") == (510, 1080)
    assert parse_open_window("周二至周日 09:00-17:00，周一闭馆") == (540, 1020)
    assert parse_open_window("全天开放") == (0, 24 * 60)
    assert parse_open_window("需预约") is None
    assert parse_open_window("09:00 起") is None


def test_closed_weekdays_only_matches_closure_phrases() -> None:
    assert closed_weekdays("周一闭馆") == {0}
    assert closed_weekdays("周一至周日 09:00-17:00") == set()
    assert closed_weekdays("每月第一个周一闭馆") == {0}


def test_peak_day_covers_weekend_and_statutory_holidays() -> None:
    assert is_peak_day(date(2026, 12, 5)) is True      # 周六
    assert is_peak_day(date(2026, 12, 1)) is False     # 周二
    assert is_peak_day(date(2026, 10, 2)) is True      # 国庆
    assert is_peak_day(None) is False


def test_sun_times_sane_for_chengdu() -> None:
    summer = sun_times(30.66, 104.07, date(2026, 7, 1))
    winter = sun_times(30.66, 104.07, date(2026, 12, 1))
    assert summer and winter
    # 成都夏至前后日落约 19:5x，冬至前后约 18:0x，允许 ±40 分钟近似误差
    assert abs(summer[1] - (19 * 60 + 55)) <= 40
    assert abs(winter[1] - (18 * 60 + 5)) <= 40
    assert summer[1] > winter[1]


def test_schedule_waits_for_opening_and_trims_before_closing() -> None:
    # 09:00 出发，09:10 到；博物馆 09:30 开门 → 应顺延到 09:30
    poi = _poi("四川博物院", open_time="09:30-17:00", duration_min=120)
    acts, _end, _prev = schedule_period(
        [poi], None, "上午", 9 * 60 + 10, "适中", 2, "自由行", date(2026, 12, 1)
    )
    assert acts[0]["time"].startswith("09:30")
    assert any("开门" in w for w in acts[0]["schedule_warnings"])

    # 16:40 才到、闭馆 17:00 → 时长压到 20 分钟不够，至少留 30 分钟并提示
    late, _end, _prev = schedule_period(
        [_poi("杜甫草堂", open_time="09:00-17:00", duration_min=120)],
        None,
        "下午",
        16 * 60 + 40,
        "适中",
        2,
        "自由行",
        date(2026, 12, 1),
    )
    assert late[0]["duration_min"] == 30
    assert any("压缩" in w for w in late[0]["schedule_warnings"])


def test_schedule_flags_closed_day_and_after_hours() -> None:
    # 2026-12-07 是周一，标注「周一闭馆」的馆当天不能排
    monday = schedule_period(
        [_poi("成都博物馆", open_time="周二至周日 09:00-17:00，周一闭馆")],
        None,
        "上午",
        10 * 60,
        "适中",
        2,
        "自由行",
        date(2026, 12, 7),
    )[0]
    assert any("固定闭馆日" in w for w in monday[0]["schedule_warnings"])

    # 18:30 才到、17:00 闭馆 → 明确的"已过开放结束"
    night = schedule_period(
        [_poi("武侯祠", open_time="09:00-17:00")],
        None,
        "晚上",
        18 * 60 + 30,
        "适中",
        2,
        "自由行",
        date(2026, 12, 1),
    )[0]
    assert any("已过开放结束" in w for w in night[0]["schedule_warnings"])


def test_evening_outdoor_gets_sunset_warning() -> None:
    groups = {"morning": [], "afternoon": [], "evening": [_poi("锦里", duration_min=90)]}
    acts, _cost = build_day_activities(groups, None, "适中", 2, "自由行", "2026-12-01")
    assert acts and acts[0]["sunset"]
    assert any("日落" in w for w in acts[0]["schedule_warnings"])


def test_weekend_gets_more_buffer_than_weekday() -> None:
    def end_time(day: str) -> int:
        acts, end, _ = schedule_period(
            [_poi("人民公园", duration_min=60)],
            None,
            "上午",
            9 * 60,
            "适中",
            2,
            "自由行",
            date.fromisoformat(day),
        )
        return end

    weekday = end_time("2026-12-01")   # 周二
    weekend = end_time("2026-12-05")   # 周六，多留 15 分钟排队
    assert weekend - weekday == 15


def _draft_with_warning(warning: str) -> dict:
    return {
        "requirements": {"people": 2, "budget": 5000, "taboos": []},
        "budget_fit": {"over": False},
        "days": [
            {
                "day": 1,
                "activities": [
                    {
                        "title": "成都博物馆",
                        "poi_id": "m1",
                        "location": (30.65, 104.06),
                        "cost": 0,
                        "duration_min": 90,
                        "schedule_warnings": [warning],
                    }
                ],
                "meals": [{"slot": "午餐"}, {"slot": "晚餐"}],
                "hotel": {"name": "某酒店"},
            }
        ],
    }


def test_critic_escalates_schedule_warnings() -> None:
    p1 = rule_issues(_draft_with_warning("约 19:55 日落，夜间户外注意开放与安全"))
    assert any(i["field"] == "schedule" and i["level"] == "P1" for i in p1)

    p0 = rule_issues(_draft_with_warning("当天疑似固定闭馆日，出发前核实公告"))
    assert any(i["field"] == "schedule" and i["level"] == "P0" for i in p0)


def test_repair_drops_closed_poi() -> None:
    assignment = {"days": [{"day": 1, "morning": ["m1"], "afternoon": [], "evening": []}]}
    draft = _draft_with_warning("抵达 18:30 已过开放结束 17:00，需改次日或换点")
    repaired = repair_assignment(assignment, draft, [{"level": "P0", "field": "schedule", "msg": "x"}])
    assert repaired["days"][0]["morning"] == []


def test_repair_drops_closed_poi_when_poi_id_missing() -> None:
    """约束层补出来的点（语料侧地点）可能没有 poi_id，只能按标题剔。

    剔不掉的后果很具体：质检每轮报同一条 P0，planner 每轮都"修不好"，
    一路撞到 max_revisions 上限，行程单上还留着那个去不了的景点。
    """
    assignment = {"days": [{"day": 1, "morning": ["海舌生态公园"], "afternoon": [], "evening": []}]}
    draft = {
        "requirements": {"people": 2, "budget": 5000, "taboos": []},
        "budget_fit": {"over": False},
        "days": [
            {
                "day": 1,
                "activities": [
                    {
                        "title": "海舌生态公园",
                        "poi_id": "",
                        "location": (100.15, 25.81),
                        "cost": 0,
                        "duration_min": 90,
                        "schedule_warnings": ["抵达 19:33 已过开放结束 18:00，需改次日或换点"],
                    }
                ],
                "meals": [{"slot": "午餐"}, {"slot": "晚餐"}],
                "hotel": {"name": "某酒店"},
            }
        ],
    }
    repaired = repair_assignment(assignment, draft, [{"level": "P0", "field": "schedule", "msg": "x"}])
    assert repaired["days"][0]["morning"] == []


def test_repair_keeps_unwarned_poi() -> None:
    """没报闭馆的点不能被误删——这条防的是"按标题剔"误伤同名点。"""
    assignment = {"days": [{"day": 1, "morning": ["m1", "m2"], "afternoon": [], "evening": []}]}
    draft = _draft_with_warning("抵达 11:00 已过开放结束 10:30，需改次日或换点")
    draft["days"][0]["activities"].append(
        {
            "title": "人民公园",
            "poi_id": "m2",
            "location": (30.66, 104.07),
            "cost": 0,
            "duration_min": 60,
            "schedule_warnings": [],
        }
    )
    repaired = repair_assignment(assignment, draft, [{"level": "P0", "field": "schedule", "msg": "x"}])
    assert repaired["days"][0]["morning"] == ["m2"]


def test_swap_overdue_replaces_closed_poi() -> None:
    """排程阶段就把"已过闭馆"的点换掉，而不是等质检打回再让模型自觉重排。"""
    from app.agents.planner_agent import _swap_overdue

    groups = {
        "上午": [],
        "下午": [],
        "晚上": [
            {
                "id": "s1",
                "name": "海舌生态公园",
                "location": (100.15, 25.81),
                "open_time": "08:00-18:00",
                "duration_min": 90,
                "ticket": 0,
            }
        ],
    }
    city = {
        "attractions": [
            {
                "id": "s2",
                "name": "龙龛码头",
                "location": (100.16, 25.70),
                "open_time": "全天",
                "duration_min": 60,
                "ticket": 0,
                "score": 9.0,
            }
        ]
    }
    before, _cost = build_day_activities(
        {"morning": [], "afternoon": [], "evening": groups["晚上"]},
        (100.16, 25.69),
        "适中",
        2,
        "打车",
        "2026-12-10",
    )
    assert any("已过开放结束" in w for w in before[0]["schedule_warnings"])

    acts, cost, swapped = _swap_overdue(
        before, groups, city, set(), (100.16, 25.69), "适中", 2, "打车", "2026-12-10"
    )
    assert swapped == "「海舌生态公园」"
    assert [a["title"] for a in acts] == ["龙龛码头"]
    assert cost is not None
    assert not any("已过开放结束" in w for a in acts for w in a["schedule_warnings"])


def test_swap_overdue_gives_up_without_candidates() -> None:
    """没有同城候补就别硬换——换不掉就留给质检，不要凭空塞一个远处的点。"""
    from app.agents.planner_agent import _swap_overdue

    groups = {
        "上午": [],
        "下午": [],
        "晚上": [
            {"id": "s1", "name": "海舌生态公园", "location": (100.15, 25.81), "open_time": "08:00-18:00"}
        ],
    }
    before, _cost = build_day_activities(
        {"morning": [], "afternoon": [], "evening": groups["晚上"]},
        (100.16, 25.69),
        "适中",
        2,
        "打车",
        "2026-12-10",
    )
    acts, cost, swapped = _swap_overdue(
        before, groups, {"attractions": []}, set(), (100.16, 25.69), "适中", 2, "打车", "2026-12-10"
    )
    assert swapped == ""
    assert cost is None
    assert acts is before
