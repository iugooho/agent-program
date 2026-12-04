"""把 GraphRAG 实验产物灌进 PG 知识图谱（tripstar_kg.kg_node / kg_edge）。

数据来源（都在这一个目录里）：
- places.json        节点：key → {name, type, description, aliases, degree}
- edges_merged.csv   边：source_key/target_key/weight/km/description（列名带 BOM）
- poi_raw_cache.json 坐标：name → [{id, lng, lat, adname, address}, ...]，按 poi id 对得上

用法（PG 起在 5434，用户态集群见 README「知识图谱」一节）：
    python experiments/graphrag/import_to_pg.py
    python experiments/graphrag/import_to_pg.py --dsn "postgresql://postgres@127.0.0.1:5434/tripstar_kg"
"""

from __future__ import annotations

import argparse
import csv
import json
import re
from pathlib import Path

import psycopg

BASE = Path(__file__).resolve().parent
DEFAULT_DSN = "postgresql://postgres@127.0.0.1:5434/tripstar_kg"
CITY = "大理"

# 电话、时段、纯数字：GraphRAG 从攻略文本里抽出来的噪声实体，进图只会糊成一团
JUNK = re.compile(r"^[\d\-:+：、\s]+$|^第?[一二三四五六七八九十\d]+天$")


def load_coords() -> dict[str, tuple[float, float, str]]:
    """poi id → (lng, lat, adname)。地址写"大理市"，取后两个字当片区线索。"""
    cache_path = BASE / "poi_raw_cache.json"
    if not cache_path.exists():
        return {}
    cache = json.loads(cache_path.read_text(encoding="utf-8"))
    out: dict[str, tuple[float, float, str]] = {}
    for items in cache.values():
        for item in items or []:
            pid = str(item.get("id") or "")
            lng, lat = item.get("lng"), item.get("lat")
            if pid and lng and lat:
                try:
                    out[pid] = (float(lng), float(lat), str(item.get("adname") or ""))
                except (TypeError, ValueError):
                    continue
    return out


def build_nodes(coords: dict[str, tuple[float, float, str]]) -> tuple[list[dict], dict[str, int]]:
    places = json.loads((BASE / "places.json").read_text(encoding="utf-8"))
    nodes: list[dict] = []
    skipped = {"junk": 0, "short": 0}
    for key, item in places.items():
        name = str(item.get("name") or "").strip()
        if not name:
            skipped["junk"] += 1
            continue
        if JUNK.match(name):
            skipped["junk"] += 1
            continue
        if len(name) < 2:
            skipped["short"] += 1
            continue

        lng = lat = None
        district = ""
        pid = key.split(":", 1)[1] if key.startswith("poi:") else ""
        if pid and pid in coords:
            lng, lat, adname = coords[pid]
            district = adname

        nodes.append(
            {
                "node_key": key,
                "name": name,
                "type": str(item.get("type") or "未归类"),
                "city": CITY,
                "district": district or None,
                "lat": lat,
                "lng": lng,
                "degree": int(item.get("degree") or 0),
                "description": str(item.get("description") or "")[:500],
                "aliases": json.dumps(item.get("aliases") or [], ensure_ascii=False),
                "source": "graphrag",
            }
        )
    return nodes, skipped


def build_edges(nodes: list[dict]) -> tuple[list[dict], int]:
    by_key = {n["node_key"]: n for n in nodes}
    rows = list(csv.DictReader((BASE / "edges_merged.csv").open(encoding="utf-8")))
    edges: list[dict] = []
    skipped = 0
    seen: set[str] = set()
    for row in rows:
        # 列名带 BOM，统一按去 BOM 的键取
        clean = {(k or "").lstrip("\ufeff"): v for k, v in row.items()}
        src = (clean.get("source_key") or "").strip()
        dst = (clean.get("target_key") or "").strip()
        if not src or not dst or src == dst:
            skipped += 1
            continue
        # 端点只出现在边表里：补一个占位节点，否则这条边在图上悬空
        for key, name in ((src, clean.get("source")), (dst, clean.get("target"))):
            if key not in by_key and name and not JUNK.match(str(name)):
                by_key[key] = {
                    "node_key": key,
                    "name": str(name),
                    "type": "未归类",
                    "city": CITY,
                    "district": None,
                    "lat": None,
                    "lng": None,
                    "degree": 0,
                    "description": "",
                    "aliases": "[]",
                    "source": "graphrag",
                }
                nodes.append(by_key[key])

        edge_key = f"{src}|{dst}"
        if edge_key in seen:
            skipped += 1
            continue
        seen.add(edge_key)
        try:
            km = float(clean.get("km")) if clean.get("km") not in (None, "") else None
        except ValueError:
            km = None
        try:
            weight = float(clean.get("weight") or 1.0)
        except ValueError:
            weight = 1.0
        edges.append(
            {
                "edge_key": edge_key,
                "source_key": src,
                "target_key": dst,
                "relation": "NEAR" if (km is not None and km <= 30) else "RELATED",
                "weight": weight,
                "km": km,
                "description": str(clean.get("description") or "")[:500],
                "source": "graphrag",
            }
        )
    return edges, skipped


def upsert(conn: psycopg.Connection, nodes: list[dict], edges: list[dict]) -> None:
    with conn.cursor() as cur:
        cur.executemany(
            """
            INSERT INTO kg_node (node_key, name, type, city, district, lat, lng, degree, description, aliases, source)
            VALUES (%(node_key)s, %(name)s, %(type)s, %(city)s, %(district)s, %(lat)s, %(lng)s,
                    %(degree)s, %(description)s, %(aliases)s::jsonb, %(source)s)
            ON CONFLICT (node_key) DO UPDATE SET
                name = EXCLUDED.name, type = EXCLUDED.type, district = EXCLUDED.district,
                lat = COALESCE(EXCLUDED.lat, kg_node.lat), lng = COALESCE(EXCLUDED.lng, kg_node.lng),
                degree = EXCLUDED.degree, description = EXCLUDED.description,
                aliases = EXCLUDED.aliases, source = EXCLUDED.source, updated_at = now()
            """,
            nodes,
        )
        # 端点可能刚补进来，过滤掉两端都不存在的边（防御性，正常不会命中）
        cur.execute("SELECT node_key FROM kg_node")
        alive = {r[0] for r in cur.fetchall()}
        valid = [e for e in edges if e["source_key"] in alive and e["target_key"] in alive]
        cur.executemany(
            """
            INSERT INTO kg_edge (edge_key, source_key, target_key, relation, weight, km, description, source)
            VALUES (%(edge_key)s, %(source_key)s, %(target_key)s, %(relation)s, %(weight)s, %(km)s,
                    %(description)s, %(source)s)
            ON CONFLICT (edge_key) DO UPDATE SET
                relation = EXCLUDED.relation, weight = EXCLUDED.weight, km = EXCLUDED.km,
                description = EXCLUDED.description, updated_at = now()
            """,
            valid,
        )
        cur.execute(
            """
            UPDATE kg_node n SET degree = COALESCE(d.cnt, 0)
            FROM (
                SELECT k.node_key, COUNT(g.id) AS cnt
                FROM kg_node k
                LEFT JOIN kg_edge g ON g.source_key = k.node_key OR g.target_key = k.node_key
                GROUP BY k.node_key
            ) d
            WHERE d.node_key = n.node_key AND n.degree <> COALESCE(d.cnt, 0)
            """
        )
    conn.commit()


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--dsn", default=DEFAULT_DSN)
    args = parser.parse_args()

    coords = load_coords()
    nodes, skipped = build_nodes(coords)
    edges, edge_skipped = build_edges(nodes)

    with psycopg.connect(args.dsn, autocommit=False) as conn:
        upsert(conn, nodes, edges)
        with conn.cursor() as cur:
            cur.execute("SELECT count(*) FROM kg_node")
            n = cur.fetchone()[0]
            cur.execute("SELECT count(*) FROM kg_edge")
            e = cur.fetchone()[0]
            cur.execute("SELECT count(*) FROM kg_node WHERE lat IS NOT NULL")
            with_coord = cur.fetchone()[0]
            cur.execute("SELECT count(*) FROM kg_node WHERE degree > 0")
            linked = cur.fetchone()[0]

    print(f"导入节点 {len(nodes)} 条（跳过噪声 {skipped}），边 {len(edges)} 条（跳过 {edge_skipped}）")
    print(f"库内现有：节点 {n} / 边 {e}；有坐标 {with_coord}，有连边 {linked}")


if __name__ == "__main__":
    main()
