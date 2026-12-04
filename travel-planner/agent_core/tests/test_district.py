"""一天只在一个片区：跨湖/跨区的第二个点直接不排。

真实 case（大理）：模型排过「喜洲古镇（西岸北）→ 理想邦（东岸海东镇）」，
跨洱海单程 50 公里 1 小时以上，用户实际是拖着行李绕湖。
prompt 里写了"一天一个片区（20 公里内）"，模型基本不听，只能在代码里兜。
"""

from __future__ import annotations

from app.agents.planner_agent import DISTRICT_KM, _enforce_district

HOTEL = (100.167, 25.696)  # 大理古城


def _poi(name: str, lng: float, lat: float) -> dict:
    return {"name": name, "location": (lng, lat)}


def test_drops_point_across_the_lake():
    groups = {
        "上午": [_poi("喜洲古镇", 100.131, 25.853)],
        "下午": [_poi("理想邦", 100.270, 25.698)],  # 跨湖，50 km
        "晚上": [],
    }
    out, dropped = _enforce_district(groups, HOTEL)
    assert dropped == ["理想邦"]
    assert [p["name"] for p in out["上午"]] == ["喜洲古镇"]
    assert out["下午"] == []


def test_keeps_points_inside_the_same_district():
    groups = {
        "上午": [_poi("大理古城", 100.164, 25.695)],
        "下午": [_poi("崇圣寺三塔", 100.143, 25.704)],  # 距古城 2 km
        "晚上": [],
    }
    out, dropped = _enforce_district(groups, HOTEL)
    assert not dropped
    assert len(out["上午"]) + len(out["下午"]) == 2


def test_single_point_is_left_alone():
    groups = {"上午": [_poi("苍山门", 100.156, 25.694)], "下午": [], "晚上": []}
    out, dropped = _enforce_district(groups, HOTEL)
    assert not dropped
    assert len(out["上午"]) == 1


def test_threshold_is_twenty_km():
    assert DISTRICT_KM == 20.0


def test_drops_point_whose_real_drive_is_too_long(monkeypatch):
    """直线 16 km 看着不远，实际绕湖 50 分钟——只能靠实测车程挡（理想邦↔三塔就是这样）。"""
    from app.agents import planner_agent

    monkeypatch.setattr(planner_agent, "local_leg", lambda *a, **k: {"minutes": 50})
    groups = {
        "上午": [_poi("崇圣寺三塔", 100.143, 25.704)],
        "下午": [_poi("理想邦", 100.270, 25.698)],
        "晚上": [],
    }
    out, dropped = _enforce_district(groups, HOTEL)
    assert dropped == ["理想邦"]
    assert out["下午"] == []


def test_keeps_point_when_real_drive_is_short(monkeypatch):
    from app.agents import planner_agent

    monkeypatch.setattr(planner_agent, "local_leg", lambda *a, **k: {"minutes": 28})
    groups = {
        "上午": [_poi("大理古城", 100.164, 25.695)],
        "下午": [_poi("喜洲古镇", 100.131, 25.853)],
        "晚上": [],
    }
    out, dropped = _enforce_district(groups, HOTEL)
    assert not dropped


