"""返程日重复排点：与前一天同点或 3 公里内的点，直接不排。"""

from app.agents.planner_agent import _drop_repeat_of_prev


def _act(title, location, kind="attraction"):
    return {"title": title, "location": location, "kind": kind}


PREV = {
    "activities": [
        _act("双廊古镇", "100.1950,25.9060"),
        _act("双廊古镇-本主庙", "100.1930,25.9040"),
        {"title": "午餐：某店", "location": "", "kind": "meal"},
    ]
}


def test_same_name_dropped():
    acts = [_act("双廊古镇", "100.1960,25.9050")]
    kept, dropped = _drop_repeat_of_prev(acts, PREV)
    assert not kept and dropped == ["双廊古镇"]


def test_nearby_point_dropped():
    # 名字不同（多了"打卡点"后缀）但只差 200 米，属于同一个地方
    acts = [_act("双廊古镇-古镇建筑和湖面(打卡点)", "100.1955,25.9065")]
    kept, dropped = _drop_repeat_of_prev(acts, PREV)
    assert not kept
    assert len(dropped) == 1


def test_far_new_point_kept():
    acts = [_act("小普陀", "100.2600,25.8200")]
    kept, _ = _drop_repeat_of_prev(acts, PREV)
    assert len(kept) == 1


def test_meals_never_dropped():
    acts = [{"title": "午餐：某店", "location": "", "kind": "meal"}]
    kept, _ = _drop_repeat_of_prev(acts, PREV)
    assert len(kept) == 1
