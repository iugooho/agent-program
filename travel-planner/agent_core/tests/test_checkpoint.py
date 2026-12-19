"""LangGraph 会话存档：按约定固定使用进程内 InMemorySaver。"""

from __future__ import annotations

import pytest

from app import checkpoint


@pytest.fixture(autouse=True)
def _reset():
    checkpoint.close_checkpointer()
    yield
    checkpoint.close_checkpointer()


def test_checkpointer_is_process_memory(monkeypatch: pytest.MonkeyPatch) -> None:
    # 即使旧部署环境残留 PostgreSQL 连接串，也不应再尝试连接外部 PG。
    monkeypatch.setenv("CHECKPOINT_DB_URL", "postgresql://ignored@127.0.0.1:1/none")
    saver = checkpoint.get_checkpointer()
    assert saver.__class__.__name__ == "InMemorySaver"
    assert checkpoint.describe() == "memory"


def test_memory_saver_is_reused_until_closed() -> None:
    first = checkpoint.get_checkpointer()
    second = checkpoint.get_checkpointer()
    assert first is second
    checkpoint.close_checkpointer()
    assert checkpoint.get_checkpointer() is not first


def test_engine_accepts_injected_checkpointer() -> None:
    from langgraph.checkpoint.memory import InMemorySaver

    from app.engine import TripPlannerEngine

    saver = InMemorySaver()
    engine = TripPlannerEngine(thread_id="trip:test", echo=False, checkpointer=saver)
    assert engine.checkpointer is saver
    assert engine.snapshot() == {}
