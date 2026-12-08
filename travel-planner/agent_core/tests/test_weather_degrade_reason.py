"""天气工具降级原因必须结构化透传。

背景：以前 get_city_weather 捕获 AmapError 后把异常对象丢掉，_record 也不传 reason，
后台运行日志只能看到 degraded，分不清是超时、限流还是空结果。这里锁定：
异常与空结果两种降级都要带 reason/reason_code/error_code/source/fallback_action/city/adcode。
"""

from __future__ import annotations

import pytest

from app.tools import gather
from app.tools.amap import AmapError


class _FakeAmap:
    """只实现 collect_city_bundle 会用到的高德方法，全部返回空/固定值。"""

    def __init__(self, weather_result=None, weather_error: Exception | None = None) -> None:
        self._weather_result = weather_result
        self._weather_error = weather_error

    def city_center(self, city_name: str) -> dict:
        return {
            "city": "成都市",
            "adcode": "510100",
            "location": "104.06,30.67",
            "raw_location": "104.06,30.67",
        }

    def text_search(self, *args, **kwargs):
        return []

    def around_search(self, *args, **kwargs):
        return []

    def weather(self, adcode: str):
        if self._weather_error is not None:
            raise self._weather_error
        return self._weather_result


def _weather_call(bundle: dict) -> dict:
    calls = [c for c in bundle.get("tool_calls", []) if c.get("name") == "get_city_weather"]
    assert len(calls) == 1, bundle.get("tool_calls")
    return calls[0]


def test_weather_exception_carries_structured_reason(monkeypatch: pytest.MonkeyPatch) -> None:
    fake = _FakeAmap(weather_error=AmapError("高德天气请求超时"))
    monkeypatch.setattr(gather, "get_amap", lambda: fake)

    bundle = gather.collect_city_bundle("成都")
    call = _weather_call(bundle)

    assert call["status"] == "degraded"
    assert "超时" in call["reason"]
    assert call["reason_code"] == "AMAP_ERROR"
    assert call["error_code"] == "AMAP_ERROR"
    assert call["source"] == "amap"
    assert call["fallback_action"] == "empty_casts"
    assert call["city"] == "成都市"
    assert call["adcode"] == "510100"


def test_weather_empty_casts_marked_empty_result(monkeypatch: pytest.MonkeyPatch) -> None:
    fake = _FakeAmap(weather_result={"casts": []})
    monkeypatch.setattr(gather, "get_amap", lambda: fake)

    bundle = gather.collect_city_bundle("成都")
    call = _weather_call(bundle)

    assert call["status"] == "degraded"
    assert call["reason_code"] == "EMPTY_RESULT"
    assert call["source"] == "amap"
    assert call["fallback_action"] == "empty_casts"


def test_weather_success_has_no_reason_code(monkeypatch: pytest.MonkeyPatch) -> None:
    fake = _FakeAmap(weather_result={"casts": [{"date": "2026-12-08", "dayweather": "晴"}]})
    monkeypatch.setattr(gather, "get_amap", lambda: fake)

    bundle = gather.collect_city_bundle("成都")
    call = _weather_call(bundle)

    assert call["status"] == "ok"
    assert call.get("reason_code") in (None, "")
