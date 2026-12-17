"""成稿回调：推什么、什么时候不推、失败了要不要重试。

这里不打真实网络。要证明的是四件事——只推 completed、载荷字段与 Java 契约一致、
4xx 不重试、5xx 重试一次。载荷一旦和 Java 的 CompleteRunRequest 对不上，
表现是"点了生成、聊天气泡有、历史里没有"，很难从界面反推原因。
"""

from __future__ import annotations

from types import SimpleNamespace

import pytest

from app import java_callback
from app.config import settings


class _FakeResponse:
    def __init__(self, status_code: int, text: str = "") -> None:
        self.status_code = status_code
        self.text = text


class _FakePost:
    """按顺序吐出预设响应，并记下每次调用的入参。"""

    def __init__(self, responses: list[_FakeResponse]) -> None:
        self._responses = responses
        self.calls: list[dict] = []

    def __call__(self, url, json=None, headers=None, timeout=None):
        self.calls.append({"url": url, "json": json, "headers": headers, "timeout": timeout})
        index = min(len(self.calls) - 1, len(self._responses) - 1)
        return self._responses[index]


@pytest.fixture(autouse=True)
def _fast_retry(monkeypatch: pytest.MonkeyPatch) -> None:
    # 重试间隔在测试里没有意义，别让用例白等
    monkeypatch.setattr(java_callback.time, "sleep", lambda _seconds: None)


def _stub_settings(monkeypatch: pytest.MonkeyPatch, enabled: bool) -> None:
    """settings 是 frozen dataclass，改不了字段；换个只含本模块用到的三个属性的替身。"""
    monkeypatch.setattr(
        java_callback,
        "settings",
        SimpleNamespace(
            backend_base_url=settings.backend_base_url,
            agent_internal_token=settings.agent_internal_token,
            itinerary_callback_enabled=enabled,
        ),
    )


def _itinerary() -> dict:
    return {"title": "厦门 3 天 2 晚", "days": [{"day": 1, "date": "2026-10-01", "segments": []}]}


def test_posts_contract_payload(monkeypatch: pytest.MonkeyPatch) -> None:
    post = _FakePost([_FakeResponse(200)])
    monkeypatch.setattr(java_callback.requests, "post", post)

    java_callback._post("run-1", "trip-1", "completed", _itinerary(), "")

    assert len(post.calls) == 1
    call = post.calls[0]
    assert call["url"].endswith("/internal/v1/agent/runs/run-1/complete")
    assert call["headers"]["X-Internal-Token"] == settings.agent_internal_token
    assert call["json"]["run_id"] == "run-1"
    assert call["json"]["trip_id"] == "trip-1"
    assert call["json"]["status"] == "completed"
    assert call["json"]["itinerary"]["title"] == "厦门 3 天 2 晚"
    # Java 侧 error_code 是 Integer 契约，成稿路径必须显式给 null 而不是 ""
    assert call["json"]["error_code"] is None


def test_escapes_run_id_in_path(monkeypatch: pytest.MonkeyPatch) -> None:
    post = _FakePost([_FakeResponse(200)])
    monkeypatch.setattr(java_callback.requests, "post", post)

    java_callback._post("run/../1", "", "completed", _itinerary(), "")

    assert "run%2F..%2F1" in post.calls[0]["url"]


def test_no_retry_on_client_error(monkeypatch: pytest.MonkeyPatch) -> None:
    post = _FakePost([_FakeResponse(400, "runId 与请求体不一致")])
    monkeypatch.setattr(java_callback.requests, "post", post)

    java_callback._post("run-2", "trip-2", "completed", _itinerary(), "")

    # 报文错了再发一次也一样，只该打一次
    assert len(post.calls) == 1


def test_retries_once_on_server_error(monkeypatch: pytest.MonkeyPatch) -> None:
    post = _FakePost([_FakeResponse(503), _FakeResponse(200)])
    monkeypatch.setattr(java_callback.requests, "post", post)

    java_callback._post("run-3", "trip-3", "completed", _itinerary(), "")

    assert len(post.calls) == 2


def test_gives_up_after_two_attempts(monkeypatch: pytest.MonkeyPatch) -> None:
    post = _FakePost([_FakeResponse(500)])
    monkeypatch.setattr(java_callback.requests, "post", post)

    java_callback._post("run-4", "trip-4", "completed", _itinerary(), "")

    assert len(post.calls) == java_callback._MAX_ATTEMPTS


def test_swallows_network_errors(monkeypatch: pytest.MonkeyPatch) -> None:
    def boom(*_args, **_kwargs):
        raise java_callback.requests.RequestException("connection refused")

    monkeypatch.setattr(java_callback.requests, "post", boom)

    # 推送失败不能往上抛：这一轮已经出稿了，不能因为落库通道挂了就判失败
    java_callback._post("run-5", "trip-5", "completed", _itinerary(), "")


def test_skips_when_switch_off(monkeypatch: pytest.MonkeyPatch) -> None:
    sent: list[str] = []
    _stub_settings(monkeypatch, False)
    monkeypatch.setattr(java_callback, "_post", lambda *args: sent.append(args[0]))

    java_callback.notify_completion("run-6", "trip-6", "completed", _itinerary(), "")

    assert sent == []


def test_skips_non_completed(monkeypatch: pytest.MonkeyPatch) -> None:
    sent: list[str] = []
    _stub_settings(monkeypatch, True)
    monkeypatch.setattr(java_callback, "_post", lambda *args: sent.append(args[0]))

    java_callback.notify_completion("run-7", "trip-7", "clarify", {}, "")
    java_callback.notify_completion("run-8", "trip-8", "failed", None, "boom")

    assert sent == []


def test_skips_empty_itinerary(monkeypatch: pytest.MonkeyPatch) -> None:
    sent: list[str] = []
    _stub_settings(monkeypatch, True)
    monkeypatch.setattr(java_callback, "_post", lambda *args: sent.append(args[0]))

    java_callback.notify_completion("run-9", "trip-9", "completed", {}, "")

    assert sent == []


def test_enqueues_completed_run(monkeypatch: pytest.MonkeyPatch) -> None:
    sent: list[tuple] = []
    _stub_settings(monkeypatch, True)
    monkeypatch.setattr(java_callback, "_post", lambda *args: sent.append(args))
    # 用同步替身换掉线程：断言不必等调度
    monkeypatch.setattr(
        java_callback.threading,
        "Thread",
        lambda target=None, args=(), **_kwargs: _Inline(target, args),
    )

    java_callback.notify_completion("run-10", "trip-10", "completed", _itinerary(), "")

    assert [call[0] for call in sent] == ["run-10"]
    assert sent[0][1] == "trip-10"
    assert sent[0][2] == "completed"


class _Inline:
    """同步执行 target 的 Thread 替身：start() 当场跑完。"""

    def __init__(self, target, args) -> None:
        self._target = target
        self._args = args

    def start(self) -> None:
        self._target(*self._args)

