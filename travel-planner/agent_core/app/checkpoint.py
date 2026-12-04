"""checkpointer 装配：配了 PostgreSQL 就落库，没配就退回内存。

为什么要单独一层：LangGraph 的 saver 是"图状态存档"，同一 thread 换了 engine 实例就得
读到同一份存档，所以它必须是**进程级单例**，而不是每个 engine 各建一个（否则每个 thread
一份内存、一个连接池）。这里统一负责建池、建表、关闭，并把连接串变化当成重建信号。

失败策略是"响亮失败"：配了连接串却连不上，就直接抛错让服务起不来。
存档悄悄退回内存最危险——用户以为行程存着，重启后"再加一天"却从零开始，还没人报错。
"""

from __future__ import annotations

import logging
import os
from typing import Any

from langgraph.checkpoint.memory import InMemorySaver

# 只为副作用：config 模块在这里才 load_dotenv，早于本模块读 os.environ 时必须先跑
from app.config import settings  # noqa: F401

log = logging.getLogger(__name__)

_SAVER: Any | None = None
_POOL: Any | None = None
_URL_CACHE = ""


def database_url() -> str:
    """checkpoint 库连接串；空串表示不持久化。"""
    return (os.getenv("CHECKPOINT_DB_URL") or "").strip()


def describe() -> str:
    """给 /healthz 与启动日志的一句话，去掉口令只留可排查的部分。"""
    url = database_url()
    if not url:
        return "memory"
    tail = url.rsplit("@", 1)[-1]
    return f"postgres:{tail}"


def get_checkpointer() -> Any:
    """取进程级 checkpointer，首次调用时建连接池并建表。"""
    global _SAVER, _POOL, _URL_CACHE
    url = database_url()
    if _SAVER is not None and _URL_CACHE == url:
        return _SAVER
    # 连接串变了（或从未初始化）：先放掉旧的池，再按新串重建
    close_checkpointer()
    if not url:
        _SAVER = InMemorySaver()
        _URL_CACHE = ""
        log.warning(
            "CHECKPOINT_DB_URL 未配置：多轮状态只存内存，进程重启后同一 thread 的存档会丢"
        )
        return _SAVER

    from langgraph.checkpoint.postgres import PostgresSaver
    from psycopg_pool import ConnectionPool

    size = int(os.getenv("CHECKPOINT_POOL_SIZE", "4"))
    _POOL = ConnectionPool(
        conninfo=url,
        min_size=1,
        max_size=max(1, size),
        # saver 自己开事务，池里的连接必须 autocommit，否则会"事务里再开事务"
        kwargs={"autocommit": True},
        open=True,
        timeout=10,
    )
    saver = PostgresSaver(_POOL)
    # setup() 建 checkpoints / checkpoint_blobs / checkpoint_writes 三张表，幂等；
    # 但它会建表建索引，只能在启动时跑一次，不能塞进请求路径
    saver.setup()
    _SAVER = saver
    _URL_CACHE = url
    log.info("checkpointer 已切到 PostgreSQL：%s", describe())
    return _SAVER


def close_checkpointer() -> None:
    """释放连接池。进程退出或测试换配置时调用。"""
    global _SAVER, _POOL, _URL_CACHE
    pool = _POOL
    _SAVER = None
    _POOL = None
    _URL_CACHE = ""
    if pool is not None:
        try:
            pool.close()
        except Exception as exc:  # noqa: BLE001 - 关停阶段不抛
            log.debug("关闭 checkpoint 连接池失败：%s", exc)
