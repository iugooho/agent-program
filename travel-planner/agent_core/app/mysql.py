"""智能体业务持久化的 MySQL 连接入口。

数据库名默认 tripstar_agent，与 Java 主库同一台 MySQL 8 实例。连接地址从
APP_AGENT_DB_URL（JDBC 风格或 mysql:// 均可）读取，账号密码复用 DB_USERNAME / DB_PASSWORD。
配置缺失或驱动缺失时直接报错，不再提供第二套 SQLite/内存持久化实现。
"""

from __future__ import annotations

import logging
import os
from contextlib import contextmanager
from typing import Any, Iterator
from urllib.parse import unquote, urlsplit

log = logging.getLogger(__name__)

_POOL: "MySQLPool | None" = None
_URL_CACHE = ""


def database_url() -> str:
    return (os.getenv("APP_AGENT_DB_URL") or "").strip()


def _parse_url(raw: str) -> dict[str, Any] | None:
    value = raw[5:] if raw.lower().startswith("jdbc:") else raw
    value = value.replace("mysql+pymysql://", "mysql://", 1)
    if not value.startswith("mysql://"):
        log.error("APP_AGENT_DB_URL 只支持 MySQL，当前配置已忽略")
        return None
    parsed = urlsplit(value)
    database = parsed.path.lstrip("/")
    if not database:
        log.error("APP_AGENT_DB_URL 缺少数据库名")
        return None
    user = os.getenv("DB_USERNAME")
    password = os.getenv("DB_PASSWORD")
    return {
        "host": parsed.hostname or os.getenv("DB_HOST", "127.0.0.1"),
        "port": parsed.port or int(os.getenv("DB_PORT", "3306")),
        "user": user if user is not None else unquote(parsed.username or "root"),
        "password": password if password is not None else unquote(parsed.password or ""),
        "database": database,
        "charset": "utf8mb4",
        "autocommit": True,
        "connect_timeout": 5,
    }


class MySQLPool:
    """轻量连接配置；每次操作从 PyMySQL 获取一条自动提交连接。"""

    def __init__(self, params: dict[str, Any]) -> None:
        self.params = params

    @contextmanager
    def connection(self) -> Iterator[Any]:
        import pymysql

        conn = pymysql.connect(**self.params)
        try:
            yield conn
        finally:
            conn.close()


def get_pool() -> MySQLPool | None:
    global _POOL, _URL_CACHE
    raw = database_url()
    if _POOL is not None and _URL_CACHE == raw:
        return _POOL
    close_pool()
    if not raw:
        raise RuntimeError("APP_AGENT_DB_URL 未配置：智能体业务记录统一要求 MySQL 8")
    params = _parse_url(raw)
    if params is None:
        raise RuntimeError("APP_AGENT_DB_URL 不是有效的 MySQL 连接串")
    try:
        import pymysql  # noqa: F401

        _POOL = MySQLPool(params)
        _URL_CACHE = raw
        return _POOL
    except ImportError as exc:
        raise RuntimeError("缺少 PyMySQL 驱动，请安装 requirements.txt") from exc


def execute(sql: str, params: tuple = ()) -> list[tuple] | None:
    """执行一条 MySQL 语句；未配置时返回 None 让调用方走内存分支。"""
    pool = get_pool()
    if pool is None:
        return None
    with pool.connection() as conn:
        with conn.cursor() as cur:
            cur.execute(sql, params or None)
            if cur.description:
                return list(cur.fetchall())
            return []


def close_pool() -> None:
    global _POOL, _URL_CACHE
    _POOL = None
    _URL_CACHE = ""
