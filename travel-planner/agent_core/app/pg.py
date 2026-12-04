"""业务持久化的共用 PostgreSQL 连接池。

为什么不复用 checkpointer 那个池：LangGraph 的 saver 自己管事务与建表，业务表
（run 台账、用户记忆）跟它混在一个池里，出问题时分不清是谁占的连接。这里单独
开一个小池，只做业务读写。

没有 `CHECKPOINT_DB_URL` 时返回 None，调用方各自退回内存实现——**但都不静默**：
`describe()` 会写进 /healthz，前端和运维能一眼看到"这台机器没落库"。
"""

from __future__ import annotations

import logging
import os
from typing import Any

log = logging.getLogger(__name__)

_POOL: Any | None = None
_URL_CACHE = ""


def database_url() -> str:
    # app.config 的导入负责 load_dotenv，早于本模块读环境变量时必须先来一下
    from app.checkpoint import database_url as checkpoint_url

    return checkpoint_url()


def get_pool() -> Any | None:
    """业务表连接池；未配置 DB 或建池失败时返回 None（退回内存）。"""
    global _POOL, _URL_CACHE
    url = database_url()
    if _POOL is not None and _URL_CACHE == url:
        return _POOL
    close_pool()
    if not url:
        return None
    try:
        from psycopg_pool import ConnectionPool

        size = int(os.getenv("BUSINESS_POOL_SIZE", "3"))
        _POOL = ConnectionPool(
            conninfo=url,
            min_size=1,
            max_size=max(1, size),
            kwargs={"autocommit": True},
            open=True,
            timeout=10,
        )
        _URL_CACHE = url
        return _POOL
    except Exception as exc:  # noqa: BLE001 - 业务库不可用时退回内存，不拖垮服务
        log.error("业务库连接池建立失败，转入内存模式：%s", exc)
        _POOL = None
        _URL_CACHE = ""
        return None


def execute(sql: str, params: tuple = ()) -> list[tuple] | None:
    """执行一条语句；不可用时返回 None，让调用方走内存分支。"""
    pool = get_pool()
    if pool is None:
        return None
    with pool.connection() as conn:
        with conn.cursor() as cur:
            cur.execute(sql, params)
            if cur.description:
                return cur.fetchall()
            return []


def close_pool() -> None:
    global _POOL, _URL_CACHE
    pool = _POOL
    _POOL = None
    _URL_CACHE = ""
    if pool is not None:
        try:
            pool.close()
        except Exception as exc:  # noqa: BLE001
            log.debug("关闭业务库连接池失败：%s", exc)
