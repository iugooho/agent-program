"""景点采集必须挡住住宿 POI。

背景（真实案例）：高德把「大理云瑶·View设计师智能观景美宿(龙龛码头洱海生态廊道店)」
标成 typecode=110000（风景名胜／旅游景点），于是它通过了 types="风景名胜" 的过滤，
被当成景点排进行程——行程单上第 2 天 16:22-17:22 出现一家「民宿」，
而当天住宿又写的是另一家客栈，用户看到的是自相矛盾的两条信息。
"""

from __future__ import annotations

from app.tools.gather import _drop_lodging, _is_lodging


def test_lodging_names_are_recognized() -> None:
    assert _is_lodging("大理云瑶·View设计师智能观景美宿(龙龛码头洱海生态廊道店)")
    assert _is_lodging("大理古城解花隅精品客栈")
    assert _is_lodging("洱海海景酒店")
    assert _is_lodging("双廊青年旅舍")
    assert _is_lodging("才村民宿")


def test_attractions_are_not_mistaken_for_lodging() -> None:
    for name in ("大理古城", "崇圣寺三塔", "喜洲古镇", "理想邦", "洱海生态廊道", "苍山"):
        assert not _is_lodging(name), name


def test_drop_lodging_by_name_and_id() -> None:
    attrs = [
        {"id": "a1", "name": "崇圣寺三塔"},
        # 名字能看出来是住宿
        {"id": "a2", "name": "洱海边的民宿"},
        # 名字看不出来，只在住宿列表里出现过同名 id
        {"id": "a3", "name": "大理云瑶·View智能观景"},
    ]
    kept = _drop_lodging(attrs, {"a3"})
    assert [a["id"] for a in kept] == ["a1"]


def test_drop_lodging_is_noop_when_nothing_matches() -> None:
    attrs = [{"id": "a1", "name": "崇圣寺三塔"}, {"id": "a2", "name": "喜洲古镇"}]
    assert _drop_lodging(attrs, set()) == attrs
