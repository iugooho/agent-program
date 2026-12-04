"""远点剪枝：整天的点都被剪掉时要留一个，不能吐出空白日。

背景（2026-12-02 评估）：敦煌 5 天里第 4 天主题是「玉门关」，但玉门关距市区约 70 km，
超过 55 km 的剪枝线，整天的点被剪光，最后交付一份「有主题、没活动」的空白日。
两次跑的空白日还不同（D4 / D5），说明这是剪枝与分配的交互问题，不是偶发。
"""

from __future__ import annotations

from app.agents.planner_agent import _prune_far_groups

CITY = {"name": "敦煌", "center": (94.66, 40.14)}


def _poi(pid: str, lng: float, lat: float) -> dict:
    # 候选池里的 location 已经过 parse_location，是 (lng, lat) 元组
    return {"id": pid, "name": pid, "location": (lng, lat)}


def test_all_far_keeps_one():
    far = [_poi("玉门关", 93.86, 40.36), _poi("悬泉置", 95.90, 40.14)]  # 均 >55 km
    pruned = _prune_far_groups({"上午": far, "下午": [], "晚上": []}, CITY, None, max_km=55.0)

    kept = pruned["上午"] + pruned["下午"] + pruned["晚上"]
    assert len(kept) == 1, "整天的点都被剪掉时至少留一个，否则这天就是空白日"
    assert kept[0]["name"] == "玉门关"


def test_near_points_survive_and_far_dropped():
    groups = {
        "上午": [_poi("莫高窟", 94.79, 40.04)],
        "下午": [_poi("玉门关", 93.86, 40.36)],
        "晚上": [],
    }
    pruned = _prune_far_groups(groups, CITY, None, max_km=55.0)

    names = [p["name"] for p in pruned["上午"] + pruned["下午"] + pruned["晚上"]]
    assert names == ["莫高窟"]


def test_single_point_is_untouched():
    groups = {"上午": [_poi("玉门关", 93.86, 40.36)], "下午": [], "晚上": []}
    pruned = _prune_far_groups(groups, CITY, None, max_km=55.0)
    assert pruned["上午"][0]["name"] == "玉门关"


def test_pinned_far_point_kept():
    far = _poi("玉门关", 93.86, 40.36)
    groups = {"上午": [far, _poi("悬泉置", 95.90, 40.14)], "下午": [], "晚上": []}
    pruned = _prune_far_groups(groups, CITY, None, max_km=55.0, pinned={far["id"]})
    names = [p["name"] for p in pruned["上午"] + pruned["下午"] + pruned["晚上"]]
    assert names == ["玉门关"]

