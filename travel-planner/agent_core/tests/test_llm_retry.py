"""模型重试策略：该快失败的时候必须快失败。

背景事故：DeepSeek 余额耗尽（402）时，SDK 自己重试 2 次、外层再试 3 次，
一次节点调用要撞 9 次请求还带退避——一次规划从 40s 拖到 86s，
最后拿到的仍然是"降级结果"。重试在这个场景里只买到延迟。
"""

from __future__ import annotations

import sys
from pathlib import Path
from types import SimpleNamespace

import pytest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from app import llm as llm_module  # noqa: E402
from app.llm import LLMError, chat_text, retryable  # noqa: E402


class Boom(Exception):
    def __init__(self, message: str = "boom", status_code: int | None = None) -> None:
        super().__init__(message)
        if status_code is not None:
            self.status_code = status_code


class FakeLLM:
    """按脚本依次返回结果或抛异常，并记录调用次数。"""

    def __init__(self, script: list) -> None:
        self._script = list(script)
        self.calls = 0

    def invoke(self, _messages):  # noqa: ANN001
        self.calls += 1
        item = self._script[min(self.calls - 1, len(self._script) - 1)]
        if isinstance(item, Exception):
            raise item
        return SimpleNamespace(content=item)


@pytest.fixture(autouse=True)
def _no_sleep(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setattr(llm_module.time, "sleep", lambda *_a: None)


def _patch(monkeypatch: pytest.MonkeyPatch, script: list) -> FakeLLM:
    fake = FakeLLM(script)
    monkeypatch.setattr(llm_module, "get_llm", lambda **_kw: fake)
    return fake


def test_insufficient_balance_fails_fast(monkeypatch: pytest.MonkeyPatch):
    fake = _patch(monkeypatch, [Boom("Error code: 402 - Insufficient Balance", 402)])

    with pytest.raises(LLMError) as info:
        chat_text("sys", "user")

    assert "不可重试" in str(info.value)
    # 一次就够：余额不足重试三次只是把 3 秒变成 9 秒
    assert fake.calls == 1


def test_auth_error_is_not_retried(monkeypatch: pytest.MonkeyPatch):
    fake = _patch(monkeypatch, [Boom("invalid_api_key", 401)])

    with pytest.raises(LLMError):
        chat_text("sys", "user")

    assert fake.calls == 1


def test_server_error_is_retried_three_times(monkeypatch: pytest.MonkeyPatch):
    fake = _patch(monkeypatch, [Boom("upstream 500", 500)])

    with pytest.raises(LLMError) as info:
        chat_text("sys", "user")

    assert fake.calls == 3
    assert "已重试 3 次" in str(info.value)


def test_recovers_after_one_transient_failure(monkeypatch: pytest.MonkeyPatch):
    fake = _patch(monkeypatch, [Boom("timeout", 504), "好的"])

    assert chat_text("sys", "user") == "好的"
    assert fake.calls == 2


def test_empty_content_is_retried(monkeypatch: pytest.MonkeyPatch):
    fake = _patch(monkeypatch, ["   ", "答案"])

    assert chat_text("sys", "user") == "答案"
    assert fake.calls == 2


@pytest.mark.parametrize(
    "exc",
    [
        Boom("Insufficient Balance"),
        Boom("request failed: no credit"),
        Boom("Incorrect API key provided"),
    ],
)
def test_hint_based_classification_without_status_code(exc: Exception):
    assert retryable(exc) is False


def test_unknown_error_defaults_to_retry():
    # 拿不到状态码时宁可多试一次，也不要因一次抖动就把用户打到规则兜底
    assert retryable(Boom("connection reset")) is True
