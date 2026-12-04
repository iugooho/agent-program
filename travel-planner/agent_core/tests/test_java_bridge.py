"""Java 工具层桥：可用时走代理，不可用时必须无声降级回本地直连。

这里不打真实网络：HTTP 全部替换成假对象。真正要证明的是三件事——
没令牌时不启用、开关能强制关闭、代理失败时本地直连照旧能出数据。
"""

from __future__ import annotations

import pytest

from app.tools import amap as amap_module
from app.tools import java_bridge
from app.tools.amap import AmapClient


class _FakeResponse:
    def __init__(self, data: dict) -> None:
        self._data = data

    def raise_for_status(self) -> None:
        return None

    def json(self) -> dict:
        return self._data


class _FakeHttp:
    def __init__(self, data: dict) -> None:
        self.data = data
        self.calls: list[dict] = []

    def get(self, url: str, params: dict | None = None) -> _FakeResponse:
        self.calls.append(params or {})
        return _FakeResponse(self.data)


def test_disabled_without_token(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("APP_AGENT_INTERNAL_TOKEN", raising=False)
    assert java_bridge.enabled() is False
    assert java_bridge.amap_proxy("/v3/place/text", {}) is None


def test_switch_off_disables_bridge(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("APP_AGENT_INTERNAL_TOKEN", "dev-internal-token")
    monkeypatch.setenv("APP_AGENT_TOOL_BRIDGE", "off")
    assert java_bridge.enabled() is False


def test_enabled_with_token(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("APP_AGENT_INTERNAL_TOKEN", "dev-internal-token")
    monkeypatch.delenv("APP_AGENT_TOOL_BRIDGE", raising=False)
    assert java_bridge.enabled() is True


def test_falls_back_to_direct_when_bridge_fails(monkeypatch: pytest.MonkeyPatch) -> None:
    client = AmapClient(key="fake-key")
    fake_http = _FakeHttp({"status": "1", "pois": [{"name": "宽窄巷子"}]})
    client._http = fake_http  # noqa: SLF001 - 测试里直接替换传输层

    # 缓存是跨用例共享的，这里强制未命中，否则断言会被上一次的结果蒙住
    monkeypatch.setattr(amap_module.cache, "get", lambda namespace, key, ttl: None)
    monkeypatch.setattr(amap_module.cache, "set", lambda namespace, key, value: None)
    monkeypatch.setattr(amap_module.java_bridge, "enabled", lambda: True)
    monkeypatch.setattr(amap_module.java_bridge, "amap_proxy", lambda path, params: None)

    data = client._get("/v3/place/text", {"keywords": "景点", "city": "成都"}, "test_fallback", 60)
    assert data["pois"][0]["name"] == "宽窄巷子"
    assert fake_http.calls and fake_http.calls[0]["key"] == "fake-key"


def test_uses_bridge_result_and_skips_direct_call(monkeypatch: pytest.MonkeyPatch) -> None:
    client = AmapClient(key="fake-key")
    fake_http = _FakeHttp({"status": "1", "pois": [{"name": "不该被调用"}]})
    client._http = fake_http  # noqa: SLF001

    monkeypatch.setattr(amap_module.cache, "get", lambda namespace, key, ttl: None)
    monkeypatch.setattr(amap_module.cache, "set", lambda namespace, key, value: None)
    monkeypatch.setattr(amap_module.java_bridge, "enabled", lambda: True)
    monkeypatch.setattr(
        amap_module.java_bridge,
        "amap_proxy",
        lambda path, params: {"status": "1", "pois": [{"name": "武侯祠"}]},
    )

    data = client._get("/v3/place/text", {"keywords": "景点", "city": "成都"}, "test_bridge", 60)
    assert data["pois"][0]["name"] == "武侯祠"
    assert fake_http.calls == []
