"""run 台账：内存兜底、写入/读回、重启清理。"""

from __future__ import annotations

import pytest

from app import run_store


@pytest.fixture(autouse=True)
def _memory_mode(monkeypatch):
    """测试不连数据库：把池子打成 None，只验证内存分支与序列化。"""
    monkeypatch.setattr(run_store, "get_pool", lambda: None)
    run_store._MEM.clear()
    yield
    run_store._MEM.clear()


def _record(run_id: str = "r1", status: str = "running") -> dict:
    return {
        "run_id": run_id,
        "thread_id": "t1",
        "intent": "plan",
        "query": "成都去西安 3 天",
        "status": status,
        "answer": "",
        "error": "",
        "error_code": "",
        "questions": [{"field": "people", "question": "几个人？"}],
        "itinerary": {"title": "西安 3 天", "days": [{"day": 1}]},
        "state": {"draft": {"title": "西安 3 天"}},
    }


def test_backend_is_memory_without_db():
    assert run_store.backend() == "memory"


def test_upsert_then_load_roundtrip():
    assert run_store.upsert(_record()) is False  # 内存模式不落库
    got = run_store.load("r1")
    assert got is not None
    assert got["status"] == "running"
    # 内存分支存的是原对象，嵌套结构要能原样取回
    assert got["itinerary"]["days"][0]["day"] == 1
    assert got["questions"][0]["field"] == "people"


def test_upsert_updates_status():
    run_store.upsert(_record(status="running"))
    run_store.upsert(_record(status="completed"))
    got = run_store.load("r1")
    assert got and got["status"] == "completed"


def test_load_missing_returns_none():
    assert run_store.load("nope") is None


def test_list_recent_sorted_and_limited():
    for i in range(3):
        run_store.upsert(_record(f"r{i}"))
        run_store._MEM[f"r{i}"]["updated_at"] = f"2026-12-0{i + 1}T00:00:00"
    rows = [r for r in run_store.list_recent(limit=2) if str(r["run_id"]).startswith("r")]
    assert [r["run_id"] for r in rows] == ["r2", "r1"]


def test_json_fields_dumped_as_text_for_db():
    """落库时 JSON 字段必须是字符串，否则 psycopg 会把 dict 当数组写进去。"""
    assert run_store._dump(_record(), "questions").startswith("[")
    assert run_store._dump(_record(), "itinerary").startswith("{")
    assert run_store._dump({"run_id": "x"}, "state") == "{}"


def test_health_reports_backend_and_cache():
    run_store.upsert(_record())
    health = run_store.health()
    assert health["backend"] == "memory"
    assert health["cached"] == 1
