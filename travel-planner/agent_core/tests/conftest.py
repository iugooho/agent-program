"""测试全局约束：**不许连业务库**。

run 台账和用户记忆默认会连 CHECKPOINT_DB_URL 指向的 PostgreSQL。测试一旦连上，
就会出现两种事故：跑一遍测试把开发库写脏（假 run、假偏好），以及断言依赖库里
已有数据导致时过时不过。所以这里统一把它们按回内存分支，业务表一律不碰。
"""

from __future__ import annotations

import pytest

from app import memory, run_store


@pytest.fixture(autouse=True)
def _no_business_db(monkeypatch):
    monkeypatch.setattr(run_store, "get_pool", lambda: None)
    # load/list_recent 走的是 execute()（内部再取池），只 patch get_pool 拦不住它们
    monkeypatch.setattr(run_store, "execute", lambda *args, **kwargs: None)
    monkeypatch.setattr(memory, "get_pool", lambda: None)
    monkeypatch.setattr(memory, "execute", lambda *args, **kwargs: None)
