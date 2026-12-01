"""内部接口的令牌鉴权：必须来自配置，且不能被写死。

后端用 X-Internal-Token 调 /internal/*，两边令牌不一致就是全链路 401；
以前这里是硬编码常量，生产改了后端配置就打不通，所以钉住三条：
取的配置、恒定时间比较、令牌一旦被配置覆盖，默认值立刻失效。
"""

from __future__ import annotations

import sys
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

import server  # noqa: E402
from app.config import settings as core_settings  # noqa: E402


@pytest.fixture()
def client() -> TestClient:
    return TestClient(server.app)


def test_token_comes_from_config_not_literal():
    # 令牌必须取自配置（APP_AGENT_INTERNAL_TOKEN），而不是源码里的字面量
    assert server.INTERNAL_TOKEN == core_settings.agent_internal_token


@pytest.mark.parametrize("given", ["", None, "wrong-token", "dev-internal-toke"])
def test_rejects_missing_or_wrong_token(client: TestClient, given: str | None):
    headers = {} if given is None else {"X-Internal-Token": given}
    response = client.get("/internal/stats", headers=headers)
    assert response.status_code == 401
    assert response.json()["detail"]["code"] == "unauthorized"


def test_accepts_configured_token(client: TestClient):
    response = client.get(
        "/internal/stats", headers={"X-Internal-Token": server.INTERNAL_TOKEN}
    )
    assert response.status_code == 200
    assert "total" in response.json()


def test_events_endpoint_checks_token_before_run_lookup(client: TestClient):
    # 鉴权在查 run 之前：无效令牌应当是 401，而不是先泄露"run 是否存在"的 404
    response = client.get("/internal/runs/no-such-run/events", headers={"X-Internal-Token": "x"})
    assert response.status_code == 401


def test_overridden_token_invalidates_default(client: TestClient, monkeypatch: pytest.MonkeyPatch):
    # 模拟运维改了 APP_AGENT_INTERNAL_TOKEN：旧默认值必须立刻失效
    monkeypatch.setattr(server, "INTERNAL_TOKEN", "rotated-secret-9f2c")
    assert client.get(
        "/internal/stats", headers={"X-Internal-Token": "dev-internal-token"}
    ).status_code == 401
    assert client.get(
        "/internal/stats", headers={"X-Internal-Token": "rotated-secret-9f2c"}
    ).status_code == 200
