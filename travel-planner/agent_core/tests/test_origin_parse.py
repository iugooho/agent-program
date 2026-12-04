"""出发地抽取：省略"从"的说法必须能认出来。

背景（2026-12-02 评估集暴露）：`_origin_from_text` 只认「从北京出发」，
不认「北京出发去三亚」「成都去西安」。后果有两个，都很严重——
一是把"说了出发地"判成"没说"，直接弹追问、整条流水线不跑；
二是把 origin 覆盖成出口 IP 定位的城市，用户从北京出发却按成都算大交通。
20 条评估里有 11 条折在这一个正则上。
"""

from __future__ import annotations

import pytest

from app.agents.intake_agent import (
    _heuristic_parse,
    _origin_from_text,
    _origin_stated,
    _people_stated,
)


@pytest.mark.parametrize(
    ("text", "want"),
    [
        ("从成都出发去西安，4天3晚", "成都"),
        ("北京出发去三亚，5天4晚，一家三口", "北京"),
        ("上海出发去杭州玩2天，1个人", "上海"),
        ("成都去西安4天3晚，2个人", "成都"),
        ("成都飞西安，3天", "成都"),
        ("广州去西安，6天5晚，人均5000", "广州"),
        ("深圳去厦门3天2晚，带父母", "深圳"),
        ("西安出发去敦煌，5天4晚", "西安"),
    ],
)
def test_origin_without_cong(text, want):
    assert _origin_from_text(text) == want


@pytest.mark.parametrize(
    "text",
    [
        "酒店到景区怎么走",
        "第三天几点出发？要带什么",
        "把第二天换成沙溪古镇",
    ],
)
def test_non_origin_sentences(text):
    assert _origin_from_text(text) == ""


def test_origin_stated_accepts_compact_forms():
    assert _origin_stated("北京出发去三亚，5天4晚")
    assert _origin_stated("成都去西安4天3晚")
    assert not _origin_stated("去三亚玩5天")


def test_heuristic_origin_matches_compact_form():
    assert _heuristic_parse("北京出发去三亚，5天4晚，3个人")["origin"] == "北京"


def test_people_stated_accepts_family_shorthand():
    """「2大1小」是带娃家庭最常说的写法，漏认会白白追问一轮人数。"""
    assert _people_stated("成都到西双版纳6天5晚，2大1小，预算15000")
    assert _people_stated("3个人一起去")
    assert _people_stated("我们俩")
    assert not _people_stated("成都去西安，6天5晚，人均5000")


def test_heuristic_people_counts_kids():
    assert _heuristic_parse("成都到西双版纳6天5晚，2大1小")["people"] == 3
