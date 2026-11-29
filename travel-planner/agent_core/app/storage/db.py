"""SQLite 持久化：用户行程记录、咨询记录、线路库（后台管理）。"""

from __future__ import annotations

import json
import sqlite3
from datetime import datetime
from pathlib import Path
from typing import Any

from app.config import settings

SCHEMA = """
CREATE TABLE IF NOT EXISTS itineraries (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    created_at TEXT NOT NULL,
    title TEXT,
    thread_id TEXT,
    query TEXT,
    destinations TEXT,
    days INTEGER,
    total_cost REAL,
    markdown_path TEXT,
    requirements_json TEXT,
    itinerary_json TEXT
);
CREATE TABLE IF NOT EXISTS inquiries (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    created_at TEXT NOT NULL,
    thread_id TEXT,
    intent TEXT,
    text TEXT,
    answered INTEGER DEFAULT 1
);
CREATE TABLE IF NOT EXISTS routes (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    created_at TEXT NOT NULL,
    name TEXT NOT NULL,
    destinations TEXT,
    days INTEGER,
    price REAL,
    tags TEXT,
    content_json TEXT,
    published INTEGER DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_inq_created ON inquiries(created_at);
"""


class TripDB:
    def __init__(self, path: Path | None = None) -> None:
        self.path = path or settings.db_path
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self._init()

    def _conn(self) -> sqlite3.Connection:
        conn = sqlite3.connect(self.path)
        conn.row_factory = sqlite3.Row
        return conn

    def _init(self) -> None:
        with self._conn() as conn:
            conn.executescript(SCHEMA)

    # ---------- 行程 ----------
    def save_itinerary(
        self,
        itinerary: dict[str, Any],
        requirements: dict[str, Any],
        query: str,
        thread_id: str,
        markdown_path: str,
    ) -> int:
        with self._conn() as conn:
            cur = conn.execute(
                """INSERT INTO itineraries
                (created_at, title, thread_id, query, destinations, days, total_cost, markdown_path,
                 requirements_json, itinerary_json)
                VALUES (?,?,?,?,?,?,?,?,?,?)""",
                (
                    datetime.now().isoformat(timespec="seconds"),
                    itinerary.get("title", ""),
                    thread_id,
                    query,
                    "、".join(requirements.get("destinations", [])),
                    int(requirements.get("days") or len(itinerary.get("days", [])) or 0),
                    float(itinerary.get("total_cost") or 0),
                    markdown_path,
                    json.dumps(requirements, ensure_ascii=False),
                    json.dumps(itinerary, ensure_ascii=False),
                ),
            )
            return int(cur.lastrowid)

    def list_itineraries(self, limit: int = 20) -> list[dict[str, Any]]:
        with self._conn() as conn:
            rows = conn.execute(
                "SELECT id, created_at, title, destinations, days, total_cost, markdown_path "
                "FROM itineraries ORDER BY id DESC LIMIT ?",
                (limit,),
            ).fetchall()
            return [dict(r) for r in rows]

    def get_itinerary(self, itinerary_id: int) -> dict[str, Any] | None:
        with self._conn() as conn:
            row = conn.execute(
                "SELECT * FROM itineraries WHERE id=?", (itinerary_id,)
            ).fetchone()
            if not row:
                return None
            data = dict(row)
            data["itinerary"] = json.loads(data["itinerary_json"] or "{}")
            data["requirements"] = json.loads(data["requirements_json"] or "{}")
            return data

    # ---------- 咨询 ----------
    def log_inquiry(self, thread_id: str, intent: str, text: str) -> None:
        with self._conn() as conn:
            conn.execute(
                "INSERT INTO inquiries (created_at, thread_id, intent, text) VALUES (?,?,?,?)",
                (datetime.now().isoformat(timespec="seconds"), thread_id, intent, text),
            )

    # ---------- 线路库 ----------
    def add_route(
        self,
        name: str,
        destinations: list[str],
        days: int,
        price: float,
        tags: list[str],
        content: dict[str, Any],
        published: bool = False,
    ) -> int:
        with self._conn() as conn:
            cur = conn.execute(
                """INSERT INTO routes (created_at, name, destinations, days, price, tags, content_json, published)
                   VALUES (?,?,?,?,?,?,?,?)""",
                (
                    datetime.now().isoformat(timespec="seconds"),
                    name,
                    "、".join(destinations),
                    days,
                    price,
                    ",".join(tags),
                    json.dumps(content, ensure_ascii=False),
                    1 if published else 0,
                ),
            )
            return int(cur.lastrowid)

    def list_routes(self, limit: int = 30) -> list[dict[str, Any]]:
        with self._conn() as conn:
            rows = conn.execute(
                "SELECT id, created_at, name, destinations, days, price, tags, published "
                "FROM routes ORDER BY id DESC LIMIT ?",
                (limit,),
            ).fetchall()
            return [dict(r) for r in rows]

    def set_route_published(self, route_id: int, published: bool) -> None:
        with self._conn() as conn:
            conn.execute("UPDATE routes SET published=? WHERE id=?", (1 if published else 0, route_id))

    # ---------- 统计 ----------
    def stats(self) -> dict[str, Any]:
        with self._conn() as conn:
            plans = conn.execute("SELECT COUNT(*) c FROM itineraries").fetchone()["c"]
            inquiries = conn.execute("SELECT COUNT(*) c FROM inquiries").fetchone()["c"]
            routes = conn.execute("SELECT COUNT(*) c FROM routes").fetchone()["c"]
            published = conn.execute("SELECT COUNT(*) c FROM routes WHERE published=1").fetchone()["c"]
            avg_cost = conn.execute("SELECT COALESCE(AVG(total_cost),0) a FROM itineraries").fetchone()["a"]
            last7 = conn.execute(
                "SELECT COUNT(*) c FROM itineraries WHERE created_at >= datetime('now','-7 day')"
            ).fetchone()["c"]
            top_dest = conn.execute(
                "SELECT destinations, COUNT(*) c FROM itineraries WHERE destinations IS NOT NULL "
                "GROUP BY destinations ORDER BY c DESC LIMIT 5"
            ).fetchall()
        conversion = round((plans / inquiries) * 100, 1) if inquiries else 0.0
        return {
            "行程总数": plans,
            "咨询总数": inquiries,
            "近7天行程": last7,
            "转化率(%)": conversion,
            "平均预算(元)": round(float(avg_cost), 0),
            "线路总数": routes,
            "已上架线路": published,
            "热门目的地": [dict(r) for r in top_dest],
        }


db = TripDB()
