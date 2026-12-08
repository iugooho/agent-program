"""口味偏好这种短句不能当乱输入：有行程时说"我想吃辣"是在改饮食，不是跑题。

以前它会被范围守卫判成 off_topic，回一句"这句我没接住"，
用户明明在改自己的行程。
"""

from __future__ import annotations

import pytest

from app import scope_guard
from app.agents import adjust_agent


@pytest.mark.parametrize(
    "text",
    [
        "我想吃辣",
        "想吃点辣的",
        "我无辣不欢",
        "来点清淡的",
        "能不能安排重口的",
        "海鲜过敏",
        "想找苍蝇馆子",
    ],
)
def test_taste_is_travel_domain(text):
    assert scope_guard.has_domain(text) is True


def test_taste_not_off_topic_with_trip():
    """有行程时更不该拦：这句话是改稿指令。"""
    verdict = scope_guard.inspect("我想吃辣", topic=["济南"], has_context=True)
    assert verdict["kind"] == "ok"
    assert verdict["off_topic"] is False


def test_taste_not_off_topic_without_trip():
    assert scope_guard.off_topic("我想吃辣", has_context=False) is False


@pytest.mark.parametrize(
    ("text", "dietary"),
    [
        ("我想吃辣", "吃辣"),
        ("爱吃辣，推荐点重口的", "吃辣"),
        ("微辣就行", "微辣"),
        ("不吃辣", "不吃辣"),
        ("想吃清淡一点的", "清淡"),
    ],
)
def test_adjust_heuristic_reads_taste(text, dietary):
    ops = adjust_agent._heuristic_ops(text, {"title": "济南 2 天"})
    assert ops["requirements_patch"].get("dietary") == [dietary]


def test_taste_not_smalltalk():
    """四字偏好不能被闲聊兜底吃掉，否则回一句"想去哪儿"。"""
    from app.engine import looks_like_smalltalk

    assert looks_like_smalltalk("我想吃辣") is False
    assert looks_like_smalltalk("海鲜过敏") is False
    # 真闲聊还是闲聊
    assert looks_like_smalltalk("谢谢你") is True


def test_spicy_wins_ranking():
    """说了吃辣，评分就得偏向川湘火锅，不能还挑清淡馆子。"""
    from app.tools import food

    hot = {"name": "蜀香园川菜馆", "type": "餐饮服务", "rating": 4.2, "location": "117.0,36.6"}
    plain = {"name": "清心素食斋", "type": "餐饮服务", "rating": 4.2, "location": "117.0,36.6"}
    req = {"dietary": ["吃辣"]}
    assert food.score_food(dict(hot), None, req) > food.score_food(dict(plain), None, req)
    # 说"不吃辣"时反过来
    req2 = {"dietary": ["不吃辣"]}
    assert food.score_food(dict(plain), None, req2) > food.score_food(dict(hot), None, req2)


def test_plain_noise_still_blocked():
    """放宽口味词不能把真正的乱输入也放进来。"""
    assert scope_guard.off_topic("去厕所", has_context=False) is True
    assert scope_guard.off_topic("帮我改简历", has_context=True) is True