"""18:00 后才开始的景点不排：高德常缺 open_time，会排出"19:03 游本主庙"。"""

from app.agents.planner_agent import _drop_late_pois


def _act(title, time, kind="attraction"):
    return {"title": title, "time": time, "kind": kind}


def test_late_attraction_dropped():
    kept, dropped = _drop_late_pois([_act("双廊古镇-本主庙", "19:03-20:03")])
    assert not kept
    assert dropped == ["双廊古镇-本主庙"]


def test_afternoon_attraction_kept():
    kept, _ = _drop_late_pois([_act("喜洲古镇", "17:18-18:48")])
    assert len(kept) == 1


def test_night_venue_kept():
    kept, _ = _drop_late_pois([_act("大理古城夜市", "19:30-21:00")])
    assert len(kept) == 1


def test_meal_kept():
    kept, _ = _drop_late_pois([_act("晚餐：某店", "18:30-19:30", kind="meal")])
    assert len(kept) == 1


def test_bad_time_format_kept():
    # 解析不出时间的不能误删
    kept, _ = _drop_late_pois([_act("按返程班次时间", "按返程班次时间")])
    assert len(kept) == 1
