"""同一个景区的子节点不能占满景点名额。

真实数据（大理，111 个候选）：前 24 名里有 11 个是「大理古城-XX」——
南门楼 77.2、玉洱园 77.2、红龙井门 77.2、人民英雄纪念碑 74.8、基督教堂 73.6……
父节点「大理古城」才 79.6，只高 2~4 分，于是 14 个名额里 9 个给了同一个古城。
排出来的行程看起来景点很多，实际没走出几百米，就是「节奏空 / 动线折返」的来源。
"""

from __future__ import annotations

from app.tools.gather import SUB_POI_CAP, _collapse_sub_pois, _parent_name


def test_parent_is_longest_prefix_with_separator() -> None:
    names = {"大理古城", "大理古城-南门楼", "大理"}
    assert _parent_name("大理古城-南门楼", names) == "大理古城"


def test_dot_separator_also_works() -> None:
    assert _parent_name("双廊·玉几岛", {"双廊"}) == "双廊"


def test_no_separator_means_no_parent() -> None:
    # 2 字的「洱海」不归组，否则会把独立的「洱海生态廊道」吃掉
    names = {"洱海", "洱海生态廊道"}
    assert _parent_name("洱海生态廊道", names) == ""


def test_long_parent_swallows_concatenated_children() -> None:
    # 父名 ≥4 字时，直接拼接的子节点也归组——「大理古城国家级旅游度假区」
    # 「大理古城红龙井」和「大理古城」是同一处，不该在行程里出现三次
    names = {"大理古城", "大理古城国家级旅游度假区", "大理古城红龙井"}
    assert _parent_name("大理古城国家级旅游度假区", names) == "大理古城"
    assert _parent_name("大理古城红龙井", names) == "大理古城"


def test_collapse_keeps_parent_plus_best_child() -> None:
    attrs = [
        {"name": "大理古城", "score": 79.6},
        {"name": "大理古城-南门楼", "score": 77.2},
        {"name": "大理古城-玉洱园", "score": 77.0},
        {"name": "大理古城-诚心井", "score": 73.6},
        {"name": "崇圣寺三塔文化旅游区", "score": 72.4},
    ]
    kept = [p["name"] for p in _collapse_sub_pois(attrs)]
    assert kept == ["大理古城", "大理古城-南门楼", "崇圣寺三塔文化旅游区"]
    assert len([n for n in kept if n.startswith("大理古城")]) == SUB_POI_CAP


def test_collapse_is_stable_when_no_sub_pois() -> None:
    attrs = [{"name": "崇圣寺三塔文化旅游区", "score": 72.4}, {"name": "喜洲古镇", "score": 71.6}]
    assert [p["name"] for p in _collapse_sub_pois(attrs)] == ["崇圣寺三塔文化旅游区", "喜洲古镇"]


def test_unparented_child_keeps_itself() -> None:
    # 父节点没被采到，子节点自己就是一个组，不该消失
    attrs = [{"name": "某某景区-观景台", "score": 60.0}]
    assert [p["name"] for p in _collapse_sub_pois(attrs)] == ["某某景区-观景台"]
