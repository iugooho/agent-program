"""测试全局约束：**不许连业务库**。

run 台账和用户记忆会连 MySQL（APP_AGENT_DB_URL）。测试一旦连上，
就会出现两种事故：跑一遍测试把开发库写脏（假 run、假偏好），以及断言依赖库里
已有数据导致时过时不过。所以这里统一把它们按回内存分支，业务表一律不碰。
"""

from __future__ import annotations

from types import SimpleNamespace

import pytest

from app import java_callback, memory, run_store
from app.config import settings as core_settings


@pytest.fixture(autouse=True)
def _no_business_db(monkeypatch):
    monkeypatch.delenv("APP_AGENT_DB_URL", raising=False)
    monkeypatch.setattr(run_store, "get_pool", lambda: None)
    # load/list_recent 走的是 execute()（内部再取池），只 patch get_pool 拦不住它们
    monkeypatch.setattr(run_store, "execute", lambda *args, **kwargs: None)
    monkeypatch.setattr(memory, "get_pool", lambda: None)
    monkeypatch.setattr(memory, "execute", lambda *args, **kwargs: None)


@pytest.fixture(autouse=True)
def _no_java_callback(monkeypatch):
    """跑 _finish 的用例会走到成稿回调：测试绝不能真发 HTTP。

    否则本机 Java 正在跑时，跑一遍测试就会往业务库写一堆假行程。
    回调本身的行为由 tests/test_java_callback.py 用假传输层单独验证，
    那里会自己把开关打开（settings 是 frozen dataclass，这里换替身）。
    """
    monkeypatch.setattr(
        java_callback,
        "settings",
        SimpleNamespace(
            backend_base_url=core_settings.backend_base_url,
            agent_internal_token=core_settings.agent_internal_token,
            itinerary_callback_enabled=False,
        ),
    )
