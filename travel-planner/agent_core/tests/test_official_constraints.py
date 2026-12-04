"""官方口径层：政府批复/景区官网/机场公告的价格与时刻，必须带得出出处。

这一层的规矩和攻略语料不同——攻略可以"多来源打架、给个区间"，
官方层只认一个能回到原页查到的价：每条带 source_url、issuer、quote，
`extract_official.py` 会用 quote 在抓下来的正文里比对，对不上直接丢弃。
"""

from __future__ import annotations

import json
from pathlib import Path

from app.tools import constraints

DATA = Path(__file__).resolve().parents[1] / "data" / "constraints" / "dali_official.json"


def test_official_layer_is_present_and_every_item_is_traceable():
    payload = json.loads(DATA.read_text(encoding="utf-8"))
    items = payload["items"]
    assert len(items) >= 7
    for it in items:
        assert it["source_url"].startswith("http")
        assert it["issuer"]
        assert it["tier"] in {"gov", "operator", "operator_media", "official_media", "operator_archive"}
        assert it["quote"], f"{it['target']} 没有引文"
        # 政府批复的条目必须能自动定位引文，不允许靠人工录入
        if it["tier"] == "gov":
            assert it["verified"] == "auto"
            assert not it["needs_review"]


def test_proved_cable_price_wins_over_third_party_range():
    """感通索道有市发改局批复，就该直接说"单程 65 / 往返 100"，不能再写"各来源不一"。"""
    poi = {"name": "苍山感通索道", "id": ""}
    notes = constraints.notes_for(poi)
    joined = " ".join(notes)
    assert "单程 65 元" in joined
    assert "往返 100 元" in joined
    assert "各来源不一" not in joined


def test_cangshan_ticket_does_not_include_the_cableway():
    """苍山门票不含索道，这是预算最常漏的一块，必须挂在苍山类景点上。"""
    poi = {"name": "大理苍山世界地质公园", "id": ""}
    joined = " ".join(constraints.notes_for(poi))
    assert "索道" in joined
    assert "另计" in joined


def test_stale_official_price_is_marked_not_asserted():
    """三塔 75 元来自 2019 年官网价格表，可以给，但必须标"以最新公示为准"。"""
    poi = {"name": "崇圣寺三塔文化旅游区", "id": ""}
    joined = " ".join(constraints.notes_for(poi))
    assert "75" in joined
    assert "最新公示" in joined
