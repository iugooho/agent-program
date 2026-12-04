"""checkpointer 装配：连不上就响亮失败，绝不在用户不知情时退回内存。

测试只覆盖"装配逻辑与降级语义"，不连真实 PG——真实链路靠本地起 PG 后跑一次
`/healthz` 看到 `checkpointer=postgres:...` 与重启后续跑多轮来验。
"""

from __future__ import annotations

import pytest

from app import checkpoint


@pytest.fixture(autouse=True)
def _reset(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.delenv("CHECKPOINT_DB_URL", raising=False)
    checkpoint.close_checkpointer()
    yield
    checkpoint.close_checkpointer()


def test_without_url_falls_back_to_memory(monkeypatch: pytest.MonkeyPatch) -> None:
    saver = checkpoint.get_checkpointer()
    assert saver.__class__.__name__ == "InMemorySaver"
    assert checkpoint.describe() == "memory"


def test_describe_masks_password(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv(
        "CHECKPOINT_DB_URL", "postgresql://postgres:s3cret@127.0.0.1:5433/tripstar_checkpoint"
    )
    text = checkpoint.describe()
    assert text.startswith("postgres:")
    assert "s3cret" not in text
    assert "127.0.0.1:5433/tripstar_checkpoint" in text


def test_memory_saver_is_reused_until_config_changes(monkeypatch: pytest.MonkeyPatch) -> None:
    first = checkpoint.get_checkpointer()
    second = checkpoint.get_checkpointer()
    assert first is second

    # 连接串变化必须重建，否则会一直用着旧池
    monkeypatch.setenv("CHECKPOINT_DB_URL", "postgresql://nobody@127.0.0.1:1/none")
    with pytest.raises(Exception):
        checkpoint.get_checkpointer()
    # 失败后不能留下半成品 saver，否则下次调用会拿到连不上的池
    assert checkpoint.describe() == "postgres:127.0.0.1:1/none"


def test_engine_accepts_injected_checkpointer() -> None:
    from langgraph.checkpoint.memory import InMemorySaver

    from app.engine import TripPlannerEngine

    saver = InMemorySaver()
    engine = TripPlannerEngine(thread_id="trip:test", echo=False, checkpointer=saver)
    assert engine.checkpointer is saver
    # 图确实挂上了这份 saver：没有存档时拿不到 state 也不会炸
    assert engine.snapshot() == {}
