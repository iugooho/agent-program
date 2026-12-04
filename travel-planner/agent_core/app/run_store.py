"""run 台账：一次运行的状态、行程、追问和草稿，落 PostgreSQL。

改之前这些东西只在 server 的 `_RUNS` 字典里，进程一重启就全没了：前端刷新拿到
404，用户已经付过时间的那次规划凭空消失。这里做一层"先写库、内存当缓存"的台账。

几条刻意的取舍：
- **JSON 存成 TEXT 而不是 JSONB**：state 里带 draft 全文与 markdown，本轮只要
  "原样取回"，不需要按字段查询；TEXT 少一层类型转换，也避免 psycopg 的 Jsonb 适配问题。
- **写失败不打断业务**：落库挂了用户仍要看到行程，只记错误并计数，healthz 里暴露。
- **重启清理**：进程起来时把库里还挂着 `running` 的记录改成 failed，否则前端会永远转圈。
"""

from __future__ import annotations

import json
import logging
from datetime import datetime
from typing import Any

from app.pg import execute, get_pool

log = logging.getLogger(__name__)

SCHEMA = """
CREATE TABLE IF NOT EXISTS agent_run (
    run_id       TEXT PRIMARY KEY,
    thread_id    TEXT NOT NULL,
    trip_id      TEXT DEFAULT '',
    user_id      TEXT DEFAULT '',
    intent       TEXT,
    query        TEXT,
    status       TEXT NOT NULL,
    answer       TEXT DEFAULT '',
    error        TEXT DEFAULT '',
    error_code   TEXT DEFAULT '',
    questions    TEXT DEFAULT '[]',
    itinerary    TEXT DEFAULT '{}',
    state        TEXT DEFAULT '{}',
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_agent_run_thread ON agent_run(thread_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_agent_run_created ON agent_run(created_at DESC);
"""

_FIELDS = ("thread_id", "trip_id", "user_id", "intent", "query", "status", "answer", "error",
           "error_code", "questions", "itinerary", "state")
_JSON_FIELDS = ("questions", "itinerary", "state")

_MEM: dict[str, dict[str, Any]] = {}
_WRITE_ERRORS = 0
_LOGGED = False


def init() -> None:
    """建表 + 清理上次进程遗留的 running。启动时调一次。"""
    pool = get_pool()
    if pool is None:
        log.warning("未配置业务库：run 台账只存内存，重启后 run_id 将全部失效")
        return
    with pool.connection() as conn:
        with conn.cursor() as cur:
            cur.execute(SCHEMA)
            # 老库是先建过表的：CREATE TABLE IF NOT EXISTS 不会补列，必须显式 ALTER
            cur.execute("ALTER TABLE agent_run ADD COLUMN IF NOT EXISTS trip_id TEXT DEFAULT ''")
            cur.execute("ALTER TABLE agent_run ADD COLUMN IF NOT EXISTS user_id TEXT DEFAULT ''")
            cur.execute(
                """UPDATE agent_run SET status='failed', error='服务重启，本次运行已中断',
                   error_code='interrupted', updated_at=now() WHERE status='running'"""
            )


def backend() -> str:
    pool = get_pool()
    if pool is None:
        return "memory"
    from app.checkpoint import describe

    return describe()


def _dump(record: dict[str, Any], field: str) -> str:
    value = record.get(field)
    if value is None:
        return "{}" if field != "questions" else "[]"
    try:
        return json.dumps(value, ensure_ascii=False, default=str)
    except (TypeError, ValueError):
        return "{}"


def upsert(record: dict[str, Any]) -> bool:
    """按 run_id 写入/更新；返回是否落到库里（内存模式返回 False）。"""
    global _WRITE_ERRORS, _LOGGED
    run_id = str(record.get("run_id") or "")
    if not run_id:
        return False
    row = {f: record.get(f) for f in _FIELDS}
    for field in _JSON_FIELDS:
        row[field] = _dump(record, field)
    _MEM[run_id] = {**record, "updated_at": datetime.now().isoformat(timespec="seconds")}

    pool = get_pool()
    if pool is None:
        return False
    try:
        with pool.connection() as conn:
            with conn.cursor() as cur:
                cur.execute(
                    """INSERT INTO agent_run
                       (run_id, thread_id, trip_id, user_id, intent, query, status, answer, error,
                        error_code, questions, itinerary, state, created_at, updated_at)
                       VALUES (%(run_id)s, %(thread_id)s, %(trip_id)s, %(user_id)s, %(intent)s,
                               %(query)s, %(status)s, %(answer)s, %(error)s, %(error_code)s,
                               %(questions)s, %(itinerary)s, %(state)s, now(), now())
                       ON CONFLICT (run_id) DO UPDATE SET
                         status=EXCLUDED.status, answer=EXCLUDED.answer, error=EXCLUDED.error,
                         error_code=EXCLUDED.error_code, questions=EXCLUDED.questions,
                         itinerary=EXCLUDED.itinerary, state=EXCLUDED.state, updated_at=now()""",
                    {"run_id": run_id, **row},
                )
        return True
    except Exception as exc:  # noqa: BLE001 - 台账写失败不影响用户拿到行程
        _WRITE_ERRORS += 1
        if not _LOGGED:
            _LOGGED = True
            log.error("run 台账写入失败（后续同类错误只计数）：%s", exc)
        return False


def _row_to_record(row: dict[str, Any]) -> dict[str, Any]:
    out = dict(row)
    for field in _JSON_FIELDS:
        raw = out.get(field)
        if isinstance(raw, str):
            try:
                out[field] = json.loads(raw)
            except ValueError:
                out[field] = {} if field != "questions" else []
    return out


def load(run_id: str) -> dict[str, Any] | None:
    """先查库（重启后内存是空的），没有再退回进程内缓存。"""
    try:
        rows = execute(
            """SELECT run_id, thread_id, trip_id, user_id, intent, query, status, answer, error,
                      error_code, questions, itinerary, state, created_at, updated_at
               FROM agent_run WHERE run_id=%s""",
            (run_id,),
        )
    except Exception as exc:  # noqa: BLE001
        log.warning("读取 run 台账失败：%s", exc)
        rows = None
    if rows:
        cols = ("run_id", "thread_id", "trip_id", "user_id", "intent", "query", "status", "answer",
                "error", "error_code", "questions", "itinerary", "state", "created_at", "updated_at")
        return _row_to_record(dict(zip(cols, rows[0])))
    return _MEM.get(run_id)


def list_recent(limit: int = 20) -> list[dict[str, Any]]:
    try:
        rows = execute(
            """SELECT run_id, thread_id, intent, status, query, created_at, updated_at
               FROM agent_run ORDER BY created_at DESC LIMIT %s""",
            (limit,),
        )
    except Exception as exc:  # noqa: BLE001
        log.warning("列出 run 台账失败：%s", exc)
        rows = None
    if rows:
        cols = ("run_id", "thread_id", "intent", "status", "query", "created_at", "updated_at")
        return [dict(zip(cols, r)) for r in rows]
    return sorted(_MEM.values(), key=lambda r: str(r.get("updated_at") or ""), reverse=True)[:limit]


def health() -> dict[str, Any]:
    return {"backend": backend(), "write_errors": _WRITE_ERRORS, "cached": len(_MEM)}
