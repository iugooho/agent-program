"""给「景区 ↔ 周边餐饮/住宿」补真实交通：步行 / 驾车的最短距离与耗时。

数据来自高德路径规划 v3：
  近距离（直线 ≤0.8km）走 walking 接口，其余（≤3km）走 driving 接口。
结果写成 relation='步行' / '驾车' 的边，weight=分钟数、km=米/1000，
description 里带「步行约8分钟 · 620米」这种可直接进行程的文案。

用法：
  python enrich_transport.py --dry-run --limit 5
  python enrich_transport.py                 # 全量
  python enrich_transport.py --max-km 5      # 放宽到 5km
"""

from __future__ import annotations

import argparse
import json
import os
import sys
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import httpx
import psycopg

HERE = Path(__file__).resolve().parent
CACHE_PATH = HERE / "route_cache.json"
DEFAULT_DSN = os.getenv("TRIPSTAR_PG_DSN", "postgresql://postgres@127.0.0.1:5434/tripstar_kg")
AMAP_WALK = "https://restapi.amap.com/v3/direction/walking"
AMAP_DRIVE = "https://restapi.amap.com/v3/direction/driving"

WALK_STRAIGHT_MAX_KM = 0.8  # 直线 800 米以内走路
MIN_INTERVAL = 0.34  # 个人 key 约 3 QPS

CACHE_LOCK = threading.Lock()
RATE_LOCK = threading.Lock()
_last_call = [0.0]

client = httpx.Client(timeout=12.0)


def load_key() -> str:
    env = HERE.parent.parent / ".env"
    if env.exists():
        for line in env.read_text(encoding="utf-8").splitlines():
            if line.startswith("AMAP_API_KEY="):
                return line.split("=", 1)[1].strip()
    key = os.getenv("AMAP_API_KEY", "")
    if not key:
        raise SystemExit("没找到 AMAP_API_KEY")
    return key


def load_cache() -> dict:
    if CACHE_PATH.exists():
        with CACHE_PATH.open(encoding="utf-8") as fp:
            return json.load(fp)
    return {}


def save_cache(cache: dict) -> None:
    with CACHE_LOCK:
        snapshot = dict(cache)
    tmp = CACHE_PATH.with_suffix(".tmp")
    with tmp.open("w", encoding="utf-8") as fp:
        json.dump(snapshot, fp, ensure_ascii=False)
    tmp.replace(CACHE_PATH)


def throttle() -> None:
    with RATE_LOCK:
        wait = _last_call[0] + MIN_INTERVAL - time.monotonic()
        if wait > 0:
            time.sleep(wait)
        _last_call[0] = time.monotonic()


def fetch_route(key: str, cache: dict, mode: str, origin: tuple, dest: tuple) -> dict | None:
    """返回 {'distance': 米, 'duration': 秒}；失败返回 None（不落缓存，方便重跑）。"""
    ck = f"route|{mode}|{origin[0]:.6f},{origin[1]:.6f}|{dest[0]:.6f},{dest[1]:.6f}"
    if ck in cache:
        return cache[ck]
    params = {
        "key": key,
        "origin": f"{origin[0]:.6f},{origin[1]:.6f}",
        "destination": f"{dest[0]:.6f},{dest[1]:.6f}",
        "output": "json",
    }
    url = AMAP_WALK if mode == "walking" else AMAP_DRIVE
    if mode != "walking":
        params["strategy"] = "0"  # 速度优先
    for attempt in range(4):
        throttle()
        try:
            data = client.get(url, params=params).json()
        except Exception as exc:  # noqa: BLE001
            print(f"    ! route {mode} 异常：{exc}")
            time.sleep(1.2)
            continue
        info = str(data.get("info") or "")
        if str(data.get("status")) == "1":
            paths = (data.get("route") or {}).get("paths") or []
            if not paths:
                return None
            path = min(paths, key=lambda p: float(p.get("duration") or 1e9))
            result = {
                "distance": float(path.get("distance") or 0),
                "duration": float(path.get("duration") or 0),
            }
            if result["distance"] <= 0:
                return None
            with CACHE_LOCK:
                cache[ck] = result
            return result
        if ("QPS" in info.upper() or "LIMIT" in info.upper()) and attempt < 3:
            time.sleep(1.0 + attempt)
            continue
        print(f"    ! route {mode} 返回错误：{info}")
        break
    return None


def human(minutes: float) -> str:
    if minutes < 1:
        return "约1分钟"
    if minutes < 60:
        return f"约{int(round(minutes))}分钟"
    left = int(round(minutes))
    return f"约{left // 60}小时{left % 60}分钟" if left % 60 else f"约{left // 60}小时"


def fmt_km(meters: float, mode: str) -> str:
    if meters < 1000:
        return f"{int(round(meters))}米"
    return f"{meters / 1000:.1f}公里"


def main() -> None:
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except Exception:  # noqa: BLE001
        pass

    parser = argparse.ArgumentParser()
    parser.add_argument("--dsn", default=DEFAULT_DSN)
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--limit", type=int, default=0, help="只跑前 N 对，调试用")
    parser.add_argument("--max-km", type=float, default=3.0, help="只看直线距离不超过该值的配对")
    parser.add_argument("--workers", type=int, default=6)
    args = parser.parse_args()

    key = load_key()
    cache = load_cache()
    print(f"路线缓存：{len(cache)} 条")

    conn = psycopg.connect(args.dsn)
    with conn.cursor() as cur:
        cur.execute(
            """
            SELECT e.source_key, e.target_key, e.km,
                   a.name, a.lat, a.lng, a.type,
                   b.name, b.lat, b.lng
            FROM kg_edge e
            JOIN kg_node a ON a.node_key = e.source_key
            JOIN kg_node b ON b.node_key = e.target_key
            WHERE e.relation = 'NEAR'
              AND a.type IN ('餐饮', '住宿') AND b.type = '景点'
              AND a.lat IS NOT NULL AND a.lng IS NOT NULL
              AND b.lat IS NOT NULL AND b.lng IS NOT NULL
              AND e.km IS NOT NULL AND e.km <= %s
            ORDER BY e.km ASC
            """,
            (args.max_km,),
        )
        pairs = cur.fetchall()
    if args.limit:
        pairs = pairs[: args.limit]
    print(f"待补交通的配对：{len(pairs)} 对")

    edges: list[dict] = []
    ok = fail = skipped = 0

    def work(row):
        src, dst, km, a_name, a_lat, a_lng, a_type, b_name, b_lat, b_lng = row
        mode = "walking" if km <= WALK_STRAIGHT_MAX_KM else "driving"
        res = fetch_route(key, cache, mode, (a_lng, a_lat), (b_lng, b_lat))
        return row, mode, res

    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        for idx, (row, mode, res) in enumerate(pool.map(work, pairs), 1):
            src, dst, km, a_name, a_lat, a_lng, a_type, b_name, b_lat, b_lng = row
            if not res:
                fail += 1
                continue
            meters = res["distance"]
            minutes = res["duration"] / 60.0
            # 走路的实际路径可能绕得很远（隔条河/一片公园），改按驾车估
            if mode == "walking" and meters > 1200:
                drive = fetch_route(key, cache, "driving", (a_lng, a_lat), (b_lng, b_lat))
                if not drive:
                    skipped += 1
                    continue
                mode = "driving"
                res = drive
                meters = res["distance"]
                minutes = res["duration"] / 60.0
            rel = "步行" if mode == "walking" else "驾车"
            verb = "步行" if mode == "walking" else "驾车"
            # 直线很近却要绕几十公里：山里/岛上没 Roads，这种「驾车」会在行程里误导人，直接不建
            if mode == "driving" and km and meters / 1000.0 > 3 * km and meters > 5000:
                skipped += 1
                continue
            edges.append(
                {
                    "edge_key": f"{src}|{rel}|{dst}",
                    "source_key": src,
                    "target_key": dst,
                    "relation": rel,
                    "weight": max(0.5, round(minutes, 1)),
                    "km": round(meters / 1000.0, 3),
                    "description": f"{verb}{human(minutes)} · {fmt_km(meters, mode)}（{a_name} → {b_name}）",
                    "source": "amap-route",
                }
            )
            ok += 1
            if idx % 200 == 0:
                save_cache(cache)
                print(f"    …已请求 {idx}/{len(pairs)}，成功 {ok}，失败 {fail}")
            if args.dry_run and idx >= 12:
                break

    save_cache(cache)
    print(f"取到交通：{ok}，失败 {fail}，走路绕太远跳过 {skipped}")

    if args.dry_run:
        for e in edges:
            print(f"  [{e['relation']}] {e['description']}")
        conn.close()
        return

    with conn.cursor() as cur:
        cur.executemany(
            """
            INSERT INTO kg_edge (edge_key, source_key, target_key, relation, weight, km,
                                 description, source)
            VALUES (%(edge_key)s, %(source_key)s, %(target_key)s, %(relation)s, %(weight)s,
                    %(km)s, %(description)s, %(source)s)
            ON CONFLICT (edge_key) DO UPDATE SET
                weight = EXCLUDED.weight,
                km = EXCLUDED.km,
                description = EXCLUDED.description,
                source = EXCLUDED.source,
                updated_at = now()
            """,
            edges,
        )
    conn.commit()
    print("已写入交通边")

    with conn.cursor() as cur:
        cur.execute(
            """
            UPDATE kg_node n SET degree = d.cnt FROM (
                SELECT node_key, count(*) AS cnt FROM (
                    SELECT source_key AS node_key FROM kg_edge
                    UNION ALL SELECT target_key FROM kg_edge
                ) t GROUP BY node_key
            ) d WHERE n.node_key = d.node_key
            """
        )
    conn.commit()
    conn.close()
    print("度数已重算")


if __name__ == "__main__":
    main()
