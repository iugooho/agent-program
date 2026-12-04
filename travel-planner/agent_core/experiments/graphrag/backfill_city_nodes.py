"""给知识图谱补"景区 → 所在城市"的节点与边。

现状：景区节点的 city 只是一列文本，图上没有城市实体，
"这个景区在哪个城市"只能读字段、不能顺着图走，也没法从城市展开看它有哪些景区。

做法（幂等，可重复执行）：
- 城市节点  city:<省|无>:<城市>   type=城市  province=<省>  city=NULL（不参与城市过滤，避免污染按城查景点）
- 景区 → 城市  LOCATED_IN          "XX位于YY"
- 省 → 城市    CONTAINS            省节点存在时才建
- 重算 degree（与 import_5a 同一口径）

用法：
    python experiments/graphrag/backfill_city_nodes.py --dry-run
    python experiments/graphrag/backfill_city_nodes.py
"""

from __future__ import annotations

import argparse

import psycopg

DEFAULT_DSN = "postgresql://postgres@127.0.0.1:5434/tripstar_kg"

UPSERT_NODE = """
INSERT INTO kg_node (node_key, name, type, province, city, district, lat, lng, degree, description, aliases, source)
VALUES (%(node_key)s, %(name)s, %(type)s, %(province)s, %(city)s, %(district)s, %(lat)s, %(lng)s,
        %(degree)s, %(description)s, %(aliases)s::jsonb, %(source)s)
ON CONFLICT (node_key) DO UPDATE SET
    name = EXCLUDED.name,
    type = EXCLUDED.type,
    province = COALESCE(EXCLUDED.province, kg_node.province),
    description = EXCLUDED.description,
    aliases = EXCLUDED.aliases,
    updated_at = now()
"""

UPSERT_EDGE = """
INSERT INTO kg_edge (edge_key, source_key, target_key, relation, weight, km, description, source)
VALUES (%(edge_key)s, %(source_key)s, %(target_key)s, %(relation)s, %(weight)s, %(km)s,
        %(description)s, %(source)s)
ON CONFLICT (edge_key) DO UPDATE SET
    relation = EXCLUDED.relation, description = EXCLUDED.description, updated_at = now()
"""

DEGREE_SQL = """
UPDATE kg_node n SET degree = COALESCE(d.cnt, 0)
FROM (
    SELECT k.node_key, COUNT(g.id) AS cnt
    FROM kg_node k
    LEFT JOIN kg_edge g ON g.source_key = k.node_key OR g.target_key = k.node_key
    GROUP BY k.node_key
) d
WHERE d.node_key = n.node_key AND n.degree <> COALESCE(d.cnt, 0)
"""


def city_key(province: str, city: str) -> str:
    return f"city:{province or '-'}:{city}"


def short_name(city: str) -> str:
    for suffix in ("地区", "自治州", "州", "市", "盟"):
        if city.endswith(suffix) and len(city) > len(suffix) + 1:
            return city[: -len(suffix)]
    return city


def build(cur) -> tuple[list[dict], list[dict], dict]:
    cur.execute(
        """
        SELECT node_key, name, province, city
        FROM kg_node
        WHERE type = '景点' AND city IS NOT NULL AND city <> ''
        """
    )
    sights = cur.fetchall()

    cur.execute("SELECT node_key FROM kg_node WHERE node_key LIKE 'prov:%'")
    provinces = {row[0] for row in cur.fetchall()}

    # 同名城市可能既有"有省"的（5A）也有"无省"的（大理语料），先归并成一个城市节点：
    # 选有省份的那个键，避免图上出现两个"大理"
    city_province: dict[str, str] = {}
    for _node_key, _name, province, city in sights:
        current = city_province.get(city, "")
        if not current and province:
            city_province[city] = province

    nodes: dict[str, dict] = {}
    edges: dict[str, dict] = {}
    stat = {"sights": len(sights), "cities": 0, "located_in": 0, "contains": 0, "no_prov_edge": 0}

    def add_edge(src: str, dst: str, relation: str, desc: str) -> None:
        edges.setdefault(
            f"{src}|{dst}",
            {
                "edge_key": f"{src}|{dst}",
                "source_key": src,
                "target_key": dst,
                "relation": relation,
                "weight": 1.0,
                "km": None,
                "description": desc,
                "source": "city-backfill",
            },
        )

    for node_key, name, province, city in sights:
        prov = city_province.get(city, "")
        ck = city_key(prov, city)
        if ck not in nodes:
            alias = short_name(city)
            aliases = [city] if alias == city else [city, alias]
            nodes[ck] = {
                "node_key": ck,
                "name": city,
                "type": "城市",
                "province": prov or None,
                # city 留空：城市节点不参与"按城市查景点"，否则会挤进景点结果
                "city": None,
                "district": None,
                "lat": None,
                "lng": None,
                "degree": 0,
                "description": f"{prov or ''}{city}".strip() + "，下辖景区可在图上展开",
                "aliases": __import__("json").dumps(aliases, ensure_ascii=False),
                "source": "city-backfill",
            }
        add_edge(node_key, ck, "LOCATED_IN", f"{name}位于{city}")
        stat["located_in"] += 1

        if prov:
            pk = f"prov:{prov}"
            if pk in provinces:
                add_edge(pk, ck, "CONTAINS", f"{city}属{prov}")
                stat["contains"] += 1
            else:
                stat["no_prov_edge"] += 1

    stat["cities"] = len(nodes)
    return list(nodes.values()), list(edges.values()), stat


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--dsn", default=DEFAULT_DSN)
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()

    with psycopg.connect(args.dsn, autocommit=False) as conn:
        with conn.cursor() as cur:
            nodes, edges, stat = build(cur)
            print("统计:", stat)
            print("城市样例:", [(n["name"], n["province"]) for n in nodes[:8]])
            if args.dry_run:
                conn.rollback()
                print("dry-run：未写入")
                return
            cur.executemany(UPSERT_NODE, nodes)
            cur.execute("SELECT node_key FROM kg_node")
            alive = {r[0] for r in cur.fetchall()}
            cur.executemany(UPSERT_EDGE, [e for e in edges if e["source_key"] in alive and e["target_key"] in alive])
            cur.execute(DEGREE_SQL)
        conn.commit()

        with conn.cursor() as cur:
            cur.execute("SELECT count(*) FROM kg_node")
            print("节点:", cur.fetchone()[0])
            cur.execute("SELECT count(*) FROM kg_edge")
            print("边:", cur.fetchone()[0])
            cur.execute("SELECT count(*) FROM kg_node WHERE type = '城市'")
            print("城市节点:", cur.fetchone()[0])
            cur.execute("SELECT count(*) FROM kg_edge WHERE relation = 'LOCATED_IN'")
            print("LOCATED_IN 边:", cur.fetchone()[0])


if __name__ == "__main__":
    main()
