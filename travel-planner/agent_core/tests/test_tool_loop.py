"""工具调用循环与市内交通实测的离线测试。

不联网、不调大模型：用假 LLM 与假高德客户端验证「谁在什么时候被调用」以及回退行为。
运行：python -m pytest tests -q
"""

from __future__ import annotations

import json
import sys
from pathlib import Path
from types import SimpleNamespace

import pytest
from langchain_core.messages import AIMessage

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

import app.agents.tool_loop as tool_loop_module  # noqa: E402
import app.tools.amap as amap_module  # noqa: E402
import app.tools.local_route as local_route  # noqa: E402
from app.llm import LLMError  # noqa: E402
from app.tools.route import local_leg  # noqa: E402


class FakeLLM:
    """按顺序吐出预设响应，记录收到的消息数。"""

    def __init__(self, responses):
        self._responses = list(responses)
        self.calls = 0

    def bind_tools(self, tools):  # noqa: ARG002
        return self

    def invoke(self, messages):  # noqa: ARG002
        self.calls += 1
        return self._responses.pop(0)


def _patch_llm(monkeypatch, responses):
    fake = FakeLLM(responses)
    monkeypatch.setattr(tool_loop_module, "get_llm", lambda **_: fake)
    return fake


def test_tool_loop_executes_tool_then_answers(monkeypatch):
    _patch_llm(
        monkeypatch,
        [
            AIMessage(
                content="",
                tool_calls=[
                    {
                        "name": "plan_walking_route",
                        "args": {"origin_lnglat": "104.05,30.66", "destination_lnglat": "104.08,30.65"},
                        "id": "call-1",
                    }
                ],
            ),
            AIMessage(content="步行约 41 分钟，1.5 km 内建议走路。"),
        ],
    )
    seen: list[tuple[str, dict]] = []
    monkeypatch.setattr(
        tool_loop_module,
        "execute_tool",
        lambda name, args, budget=None: seen.append((name, args)) or json.dumps({"best": {"duration_min": 41}}),
    )

    answer, trace, _calls = tool_loop_module.run_tool_loop("sys", "从宽窄巷子怎么去春熙路")
    assert "步行" in answer
    assert seen and seen[0][0] == "plan_walking_route"
    assert any(line.startswith("[tool] plan_walking_route") for line in trace)


def test_tool_loop_returns_direct_answer_without_tools(monkeypatch):
    _patch_llm(monkeypatch, [AIMessage(content="直接回答，不需要工具。")])
    answer, trace, _calls = tool_loop_module.run_tool_loop("sys", "成都有什么好吃的")
    assert answer == "直接回答，不需要工具。"
    assert trace == []


def test_tool_loop_stops_at_round_limit(monkeypatch):
    loop_call = AIMessage(
        content="",
        tool_calls=[{"name": "geocode_place", "args": {"name": "春熙路"}, "id": "c"}],
    )
    _patch_llm(monkeypatch, [loop_call, loop_call, loop_call])
    monkeypatch.setattr(tool_loop_module, "execute_tool", lambda name, args, budget=None: "{}")
    monkeypatch.setattr(
        tool_loop_module, "chat_text", lambda system, user, **_: "已按已有数据作答。"
    )

    answer, trace, _calls = tool_loop_module.run_tool_loop("sys", "怎么走", max_rounds=2)
    assert answer == "已按已有数据作答。"
    assert any("达上限" in line for line in trace)


def test_tool_loop_raises_on_empty_content(monkeypatch):
    _patch_llm(monkeypatch, [AIMessage(content="   ")])
    with pytest.raises(LLMError):
        tool_loop_module.run_tool_loop("sys", "怎么走")


class FakeAmap:
    def __init__(self, transit=None, walking=None):
        self._transit = transit
        self._walking = walking
        self.transit_calls = 0

    def citycode(self, city):  # noqa: ARG002
        return "028"

    def transit_v5(self, origin, destination, city1, city2=None, strategy=0):  # noqa: ARG002
        self.transit_calls += 1
        return self._transit

    def walking_v5(self, origin, destination):  # noqa: ARG002
        return self._walking


TRANSIT = {
    "mode": "公交/地铁",
    "best": {
        "duration_min": 28,
        "fare_yuan": 2.0,
        "walking_m": 420,
        "legs": [
            {"type": "walk", "distance_m": 420, "duration_min": 8},
            {"type": "bus", "line": "地铁2号线(犀浦--龙泉驿)", "departure_stop": "人民公园", "arrival_stop": "春熙路"},
        ],
    },
}


@pytest.fixture()
def fake_amap_ready(monkeypatch):
    client = FakeAmap(transit=TRANSIT)
    monkeypatch.setattr(amap_module, "amap", client)
    monkeypatch.setattr(local_route, "settings", SimpleNamespace(precise_route_enabled=True, has_amap=True))
    local_route._CACHE.clear()
    local_route.reset_budget()
    return client


def test_prime_writes_measured_leg_and_local_leg_uses_it(fake_amap_ready):
    hotel = (104.0556, 30.6634)
    first = {"location": (104.0812, 30.6578)}
    traces = local_route.prime_local_legs(
        [hotel, first["location"]], "成都", people=2, travel_type="公共交通"
    )

    assert traces and "地铁2号线" in traces[0]
    leg = local_leg(hotel, first, 2, "公共交通")
    assert leg["minutes"] == 28
    assert leg["cost"] == 4.0  # 票价 2 元 × 2 人
    assert "高德实测" in leg["text"]


def test_prime_skips_when_disabled(monkeypatch):
    client = FakeAmap(transit=TRANSIT)
    monkeypatch.setattr(amap_module, "amap", client)
    monkeypatch.setattr(local_route, "settings", SimpleNamespace(precise_route_enabled=False, has_amap=True))
    local_route._CACHE.clear()

    traces = local_route.prime_local_legs(
        [(104.0556, 30.6634), (104.0812, 30.6578)], "成都", travel_type="公共交通"
    )
    assert traces == []
    assert client.transit_calls == 0


def test_prime_skips_short_distance(fake_amap_ready):
    a, b = (104.0556, 30.6634), (104.0558, 30.6636)  # 约 30 m，走路就到
    assert local_route.prime_local_legs([a, b], "成都", travel_type="公共交通") == []
    assert fake_amap_ready.transit_calls == 0


def test_local_leg_falls_back_to_estimate():
    a, b = (104.0, 30.60), (104.03, 30.63)
    leg = local_leg(a, {"location": b}, 2, "自由行")
    assert "高德实测" not in leg["text"]
    assert leg["minutes"] > 0


def test_lookup_ignores_measured_leg_of_another_mode():
    """公交实测不能套到自驾上——不然 10 公里自驾会被写成「步行 136 分钟」。"""
    local_route._CACHE.clear()
    a, b = (104.0, 30.6), (104.05, 30.65)
    local_route._CACHE[("104.0000,30.6000", "104.0500,30.6500")] = {
        "km": 7.0,
        "minutes": 136,
        "cost": 0.0,
        "mode": "transit",
        "text": "地铁/公交，约 136 分钟（高德实测）",
    }
    assert local_route.lookup(a, b, "自驾") is None
    assert local_route.lookup(a, b, "包车") is None
    assert local_route.lookup(a, b, "公共交通")["minutes"] == 136
    # 出行方式未知时也别乱用，交给几何估算
    assert local_route.lookup(a, b, "")["minutes"] == 136
