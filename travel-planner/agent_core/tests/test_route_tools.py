"""路径规划 2.0 工具的离线测试：不联网、不耗高德配额，只验证解析与工具契约。

覆盖驾车 / 步行 / 骑行 / 电动车 / 公交五个工具，以及无路线时的兜底返回。
运行：python -m pytest tests -q
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

import app.tools.amap as amap_module  # noqa: E402
from app.tools.amap import AmapClient  # noqa: E402
from app.tools.registry import execute_tool  # noqa: E402

ORIGIN = "104.055600,30.663400"
DESTINATION = "104.081200,30.657800"

DRIVING_PAYLOAD = {
    "status": "1",
    "route": {
        "origin": ORIGIN,
        "destination": DESTINATION,
        "taxi_cost": "13",
        "paths": [
            {
                "distance": "5121",
                "cost": {"duration": "1322", "tolls": "6", "traffic_lights": "16"},
                "steps": [
                    {
                        "instruction": "向东北行驶11米左转",
                        "road_name": "",
                        "step_distance": "11",
                        "cost": {"duration": "11"},
                        "navi": {"action": "左转"},
                    }
                ],
            },
            {"distance": "5400", "cost": {"duration": "1400", "tolls": "6", "traffic_lights": "18"}},
        ],
    },
}

WALKING_PAYLOAD = {
    "status": "1",
    "route": {
        "paths": [
            {
                "distance": "3092",
                "cost": {"duration": "2474"},
                "steps": [
                    {
                        "instruction": "沿长顺上街向东步行137米右转",
                        "road_name": "长顺上街",
                        "step_distance": "137",
                        "cost": {"duration": "110"},
                        "navi": {"action": "右转"},
                    }
                ],
            }
        ]
    },
}

BICYCLING_PAYLOAD = {"status": "1", "route": {"paths": [{"distance": "3795", "duration": "1370"}]}}
ELECTROBIKE_PAYLOAD = {"status": "1", "route": {"paths": [{"distance": "3795", "duration": "974"}]}}

TRANSIT_PAYLOAD = {
    "status": "1",
    "route": {
        "distance": "3551",
        "transits": [
            {
                "distance": "3551",
                "walking_distance": "1188",
                "cost": {"duration": "1801", "transit_fee": "2.0"},
                "segments": [
                    {
                        "walking": {
                            "distance": "565",
                            "cost": {"duration": "633"},
                            "steps": [{"instruction": "沿长顺上街步行137米右转", "distance": "137"}],
                        }
                    },
                    {
                        "bus": {
                            "buslines": [
                                {
                                    "name": "地铁2号线(犀浦--龙泉驿)",
                                    "via_num": "3",
                                    "departure_stop": {"name": "人民公园"},
                                    "arrival_stop": {"name": "春熙路"},
                                }
                            ]
                        }
                    },
                ],
            }
        ],
    },
}

DISTRICT_PAYLOAD = {"status": "1", "districts": [{"name": "成都市", "citycode": "028"}]}

EMPTY_PAYLOAD = {"status": "1", "route": {"paths": []}}

PAYLOADS = {
    "/v5/direction/driving": DRIVING_PAYLOAD,
    "/v5/direction/walking": WALKING_PAYLOAD,
    "/v5/direction/bicycling": BICYCLING_PAYLOAD,
    "/v5/direction/electrobike": ELECTROBIKE_PAYLOAD,
    "/v5/direction/transit/integrated": TRANSIT_PAYLOAD,
    "/v3/config/district": DISTRICT_PAYLOAD,
}


@pytest.fixture()
def fake_amap(monkeypatch):
    """把高德客户端换成回放固定报文、绝不发网络请求的桩。"""
    client = AmapClient(key="test-key")

    def fake_get(path, params, namespace, ttl):  # noqa: ARG001
        if path not in PAYLOADS:
            raise AssertionError(f"未预期的接口：{path}")
        return PAYLOADS[path]

    monkeypatch.setattr(client, "_get", fake_get)
    monkeypatch.setattr(amap_module, "amap", client)
    return client


def test_driving_route_parses_cost_and_alternatives(fake_amap):
    route = fake_amap.driving_v5(ORIGIN, DESTINATION, alternative_route=2)
    assert route["mode"] == "驾车"
    assert route["taxi_cost"] == 13.0
    assert route["path_count"] == 2
    best = route["best"]
    assert best["distance_km"] == 5.1
    assert best["duration_min"] == 22
    assert best["tolls"] == 6.0
    assert best["traffic_lights"] == 16.0
    assert best["steps"][0]["action"] == "左转"


def test_walking_route_reads_duration_from_cost(fake_amap):
    route = fake_amap.walking_v5(ORIGIN, DESTINATION)
    assert route["mode"] == "步行"
    assert route["best"]["distance_km"] == 3.1
    assert route["best"]["duration_min"] == 41
    assert route["best"]["steps"][0]["road"] == "长顺上街"


def test_bicycling_and_electrobike_read_top_level_duration(fake_amap):
    bike = fake_amap.bicycling_v5(ORIGIN, DESTINATION)
    assert bike["mode"] == "骑行"
    assert bike["best"]["duration_min"] == 23

    ebike = fake_amap.electrobike_v5(ORIGIN, DESTINATION)
    assert ebike["mode"] == "电动车"
    assert ebike["best"]["duration_min"] == 16


def test_transit_route_builds_legs(fake_amap):
    route = fake_amap.transit_v5(ORIGIN, DESTINATION, "028")
    assert route["mode"] == "公交/地铁"
    best = route["best"]
    assert best["duration_min"] == 30
    assert best["fare_yuan"] == 2.0
    assert best["walking_m"] == 1188.0
    kinds = [leg["type"] for leg in best["legs"]]
    assert kinds == ["walk", "bus"]
    bus = best["legs"][1]
    assert bus["line"].startswith("地铁2号线")
    assert bus["departure_stop"] == "人民公园"
    assert bus["arrival_stop"] == "春熙路"


def test_tools_are_registered_and_return_json(fake_amap):
    for name in (
        "plan_driving_route",
        "plan_walking_route",
        "plan_bicycling_route",
        "plan_electrobike_route",
    ):
        payload = json.loads(execute_tool(name, {"origin_lnglat": ORIGIN, "destination_lnglat": DESTINATION}))
        assert "error" not in payload, f"{name} 报错：{payload}"
        assert payload["best"]["distance_km"] > 0


def test_transit_tool_resolves_citycode(fake_amap):
    payload = json.loads(
        execute_tool(
            "plan_transit_route",
            {"origin_lnglat": ORIGIN, "destination_lnglat": DESTINATION, "city": "成都"},
        )
    )
    assert payload["city1"] == "028"
    assert payload["best"]["fare_yuan"] == 2.0


def test_empty_path_returns_error(monkeypatch):
    client = AmapClient(key="test-key")
    monkeypatch.setattr(client, "_get", lambda *a, **k: EMPTY_PAYLOAD)
    monkeypatch.setattr(amap_module, "amap", client)
    assert client.driving_v5(ORIGIN, DESTINATION) is None
    payload = json.loads(execute_tool("plan_walking_route", {"origin_lnglat": ORIGIN, "destination_lnglat": DESTINATION}))
    assert "error" in payload
