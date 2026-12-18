"""智能体业务记录持久化：用户行程、咨询记录、线路库，统一存 MySQL 的 tripstar_agent schema。"""

from __future__ import annotations

import json
from datetime import datetime
from typing import Any

from app.mysql import get_pool

SCHEMA_STATEMENTS = (
    """
    CREATE TABLE IF NOT EXISTS itineraries (
        id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
        created_at DATETIME(6) NOT NULL,
        title VARCHAR(500),
        thread_id VARCHAR(191),
        query LONGTEXT,
        destinations VARCHAR(1000),
        days INTEGER,
        total_cost DOUBLE,
        markdown_path VARCHAR(1000),
        requirements_json LONGTEXT,
        itinerary_json LONGTEXT,
        KEY idx_agent_itineraries_created (created_at)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
    """,
    """
    CREATE TABLE IF NOT EXISTS inquiries (
        id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
        created_at DATETIME(6) NOT NULL,
        thread_id VARCHAR(191),
        intent VARCHAR(64),
        text LONGTEXT,
        answered TINYINT DEFAULT 1,
        KEY idx_agent_inquiries_created (created_at)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
    """,
    """
    CREATE TABLE IF NOT EXISTS routes (
        id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
        created_at DATETIME(6) NOT NULL,
        name VARCHAR(255) NOT NULL,
        destinations VARCHAR(1000),
        days INTEGER,
        price DOUBLE,
        tags VARCHAR(1000),
        content_json LONGTEXT,
        published TINYINT DEFAULT 0
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
    """,
)


def _now() -> str:
    return datetime.now().strftime("%Y-%m-%d %H:%M:%S.%f")


class TripDB:
    """延迟建连并在首次访问时幂等建表。各方法只在被调用时访问 MySQL。"""

    def __init__(self) -> None:
        self._ready = False

    def ensure_ready(self) -> None:
        if self._ready:
            return
        self._run_many(SCHEMA_STATEMENTS)
        self._ready = True

    def init(self) -> None:
        """供服务启动阶段显式初始化业务表。"""
        self.ensure_ready()

    def _pool(self):
        pool = get_pool()
        if pool is None:
            raise RuntimeError(
                "MySQL 业务库未配置或驱动不可用：请设置 APP_AGENT_DB_URL、DB_USERNAME、DB_PASSWORD"
            )
        return pool

    def _run(self, sql: str, params: tuple[Any, ...] = ()) -> list[dict[str, Any]] | int:
        pool = self._pool()
        with pool.connection() as conn:
            with conn.cursor() as cur:
                cur.execute(sql, params or None)
                if cur.description:
                    columns = [column[0] for column in cur.description]
                    return [dict(zip(columns, row)) for row in cur.fetchall()]
                return int(cur.lastrowid or 0)

    def _run_many(self, statements: tuple[str, ...]) -> None:
        pool = self._pool()
        with pool.connection() as conn:
            with conn.cursor() as cur:
                for statement in statements:
                    cur.execute(statement)

    def _query(self, sql: str, params: tuple[Any, ...] = ()) -> list[dict[str, Any]]:
        rows = self._run(sql, params)
        return rows if isinstance(rows, list) else []

    # ---------- 行程 ----------
    def save_itinerary(
        self,
        itinerary: dict[str, Any],
        requirements: dict[str, Any],
        query: str,
        thread_id: str,
        markdown_path: str,
    ) -> int:
        self.ensure_ready()
        result = self._run(
            """INSERT INTO itineraries
               (created_at, title, thread_id, query, destinations, days, total_cost, markdown_path,
                requirements_json, itinerary_json)
               VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)""",
            (
                _now(),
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
        return int(result)

    def list_itineraries(self, limit: int = 20) -> list[dict[str, Any]]:
        self.ensure_ready()
        return self._query(
            "SELECT id, created_at, title, destinations, days, total_cost, markdown_path "
            "FROM itineraries ORDER BY id DESC LIMIT %s",
            (int(limit),),
        )

    def get_itinerary(self, itinerary_id: int) -> dict[str, Any] | None:
        self.ensure_ready()
        rows = self._query("SELECT * FROM itineraries WHERE id=%s", (int(itinerary_id),))
        if not rows:
            return None
        data = rows[0]
        data["itinerary"] = json.loads(data["itinerary_json"] or "{}")
        data["requirements"] = json.loads(data["requirements_json"] or "{}")
        return data

    # ---------- 咨询 ----------
    def log_inquiry(self, thread_id: str, intent: str, text: str) -> None:
        self.ensure_ready()
        self._run(
            "INSERT INTO inquiries (created_at, thread_id, intent, text) VALUES (%s,%s,%s,%s)",
            (_now(), thread_id, intent, text),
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
        self.ensure_ready()
        result = self._run(
            """INSERT INTO routes
               (created_at, name, destinations, days, price, tags, content_json, published)
               VALUES (%s,%s,%s,%s,%s,%s,%s,%s)""",
            (
                _now(),
                name,
                "、".join(destinations),
                int(days),
                float(price),
                ",".join(tags),
                json.dumps(content, ensure_ascii=False),
                1 if published else 0,
            ),
        )
        return int(result)

    def list_routes(self, limit: int = 30) -> list[dict[str, Any]]:
        self.ensure_ready()
        return self._query(
            "SELECT id, created_at, name, destinations, days, price, tags, published "
            "FROM routes ORDER BY id DESC LIMIT %s",
            (int(limit),),
        )

    def set_route_published(self, route_id: int, published: bool) -> None:
        self.ensure_ready()
        self._run(
            "UPDATE routes SET published=%s WHERE id=%s",
            (1 if published else 0, int(route_id)),
        )

    # ---------- 统计 ----------
    def stats(self) -> dict[str, Any]:
        self.ensure_ready()
        plans = self._query("SELECT COUNT(*) AS c FROM itineraries")[0]["c"]
        inquiries = self._query("SELECT COUNT(*) AS c FROM inquiries")[0]["c"]
        routes = self._query("SELECT COUNT(*) AS c FROM routes")[0]["c"]
        published = self._query("SELECT COUNT(*) AS c FROM routes WHERE published=1")[0]["c"]
        avg_cost = self._query("SELECT COALESCE(AVG(total_cost),0) AS a FROM itineraries")[0]["a"]
        last7 = self._query(
            "SELECT COUNT(*) AS c FROM itineraries WHERE created_at >= DATE_SUB(NOW(), INTERVAL 7 DAY)"
        )[0]["c"]
        top_dest = self._query(
            "SELECT destinations, COUNT(*) AS c FROM itineraries WHERE destinations IS NOT NULL "
            "GROUP BY destinations ORDER BY c DESC LIMIT 5"
        )
        conversion = round((plans / inquiries) * 100, 1) if inquiries else 0.0
        return {
            "行程总数": plans,
            "咨询总数": inquiries,
            "近7天行程": last7,
            "转化率(%)": conversion,
            "平均预算(元)": round(float(avg_cost), 0),
            "线路总数": routes,
            "已上架线路": published,
            "热门目的地": top_dest,
        }


db = TripDB()
