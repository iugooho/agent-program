"""把「交通方式」「季节时段」这两类虚节点实体化，消掉图上的小透明点。

- 交通方式：不再作为节点，改写为实体之间的边。relation 就是交通方式名
  （如 8路巴士 / 共享单车 / 中和索道），description 带上原始解释：
  多个地点 → 两两相连（一条巴士线路就是一串站点）；只有一个地点 → 从它所在城市连过去。
- 季节时段：写进对应景点/地点/村落的 description（「季节时段：3-5月看油菜花｜…」），
  然后删掉节点本身。

用法：
  python normalize_entities.py --dry-run
  python normalize_entities.py
"""

from __future__ import annotations

import argparse
import os
import sys

import psycopg

DEFAULT_DSN = os.getenv("TRIPSTAR_PG_DSN", "postgresql://postgres@127.0.0.1:5434/tripstar_kg")
ENTITY_TYPES = ("景点", "地点", "村落", "城市", "餐饮", "住宿")
SEASON_TARGETS = ("景点", "地点", "村落", "城市", "餐饮", "住宿")
REL_MAX = 24


def clean_rel(name: str) -> str:
    name = " ".join((name or "").split())
    return name[:REL_MAX] or "交通"


def short(text: str | None, limit: int = 160) -> str:
    text = " ".join((text or "").split())
    return text if len(text) <= limit else text[:limit] + "…"


def neighbors(cur, node_key: str, types: tuple[str, ...]):
    cur.execute(
        """
        SELECT DISTINCT o.node_key, o.name, o.type, o.city, o.province, o.degree,
               e.description, e.relation, (e.source_key = %s) AS outgoing
        FROM kg_node m
        JOIN kg_edge e ON (e.source_key = m.node_key OR e.target_key = m.node_key)
        JOIN kg_node o ON o.node_key = CASE WHEN e.source_key = m.node_key
                                            THEN e.target_key ELSE e.source_key END
        WHERE m.node_key = %s AND o.type = ANY(%s)
        """,
        (node_key, node_key, list(types)),
    )
    return cur.fetchall()


def city_hub(cur, city: str | None, province: str | None):
    if city:
        cur.execute(
            "SELECT node_key FROM kg_node WHERE type = '城市' AND name = %s LIMIT 1", (city,)
        )
        row = cur.fetchone()
        if row:
            return row[0]
    return None


def main() -> None:
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except Exception:  # noqa: BLE001
        pass

    parser = argparse.ArgumentParser()
    parser.add_argument("--dsn", default=DEFAULT_DSN)
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()

    conn = psycopg.connect(args.dsn)
    cur = conn.cursor()

    # ---------- 1. 季节时段 → 写进实体描述 ----------
    cur.execute("SELECT node_key, name, description FROM kg_node WHERE type = '季节时段'")
    seasons = cur.fetchall()
    season_updates: dict[str, list[str]] = {}
    season_dropped = 0
    for key, name, desc in seasons:
        targets = [n for n in neighbors(cur, key, SEASON_TARGETS)]
        if not targets:
            season_dropped += 1
            continue
        for nkey, nname, ntype, ncity, nprov, ndeg, edesc, rel, outgoing in targets:
            snippet = short(edesc) if edesc and len(edesc) > 12 else short(desc)
            line = f"季节时段：{name}｜{snippet}"
            season_updates.setdefault(nkey, []).append(line)

    # ---------- 2. 交通方式 → 边 ----------
    cur.execute("SELECT node_key, name, description FROM kg_node WHERE type = '交通方式'")
    modes = cur.fetchall()
    new_edges: list[dict] = []
    mode_no_target = 0
    seen: set[str] = set()
    for key, name, desc in modes:
        targets = [n for n in neighbors(cur, key, ENTITY_TYPES)]
        rel = clean_rel(name)
        body = short(desc, 200)
        if not targets:
            mode_no_target += 1
            continue
        if len(targets) == 1:
            nkey, nname, ntype, ncity, nprov, ndeg, edesc, erel, outgoing = targets[0]
            if ntype == "城市":
                mode_no_target += 1
                continue
            hub = city_hub(cur, ncity, nprov)
            if not hub:
                mode_no_target += 1
                continue
            pairs = [(hub, nkey, nname)]
        else:
            ordered = sorted(targets, key=lambda r: -(r[5] or 0))
            pairs = [
                (ordered[i][0], ordered[j][0], ordered[j][1])
                for i in range(len(ordered))
                for j in range(i + 1, len(ordered))
            ]
        for src, dst, dst_name in pairs:
            ekey = f"{src}|{rel}|{dst}"
            if ekey in seen or src == dst:
                continue
            seen.add(ekey)
            new_edges.append(
                {
                    "edge_key": ekey,
                    "source_key": src,
                    "target_key": dst,
                    "relation": rel,
                    "weight": 1.0,
                    "km": None,
                    "description": f"{rel}：{body}" if body else rel,
                    "source": "graphrag-norm",
                }
            )

    print(f"季节时段：{len(seasons)} 个，将写入 {len(season_updates)} 个实体，"
          f"{season_dropped} 个无实体邻居直接丢弃")
    print(f"交通方式：{len(modes)} 个，生成 {len(new_edges)} 条边，"
          f"{mode_no_target} 个无从落边直接丢弃")

    if args.dry_run:
        for nkey, lines in list(season_updates.items())[:4]:
            cur.execute("SELECT name, left(coalesce(description,''),60) FROM kg_node WHERE node_key=%s", (nkey,))
            print("  季节→", cur.fetchone(), lines[:2])
        for e in new_edges[:10]:
            cur.execute("SELECT name FROM kg_node WHERE node_key IN (%s,%s)", (e["source_key"], e["target_key"]))
            print("  边→", [r[0] for r in cur.fetchall()], e["relation"], short(e["description"], 60))
        conn.close()
        return

    # ---------- 3. 落库 ----------
    with conn.cursor() as c2:
        c2.execute("DROP TABLE IF EXISTS kg_node_bak4_20261206")
        c2.execute("DROP TABLE IF EXISTS kg_edge_bak4_20261206")
        c2.execute("CREATE TABLE kg_node_bak4_20261206 AS SELECT * FROM kg_node")
        c2.execute("CREATE TABLE kg_edge_bak4_20261206 AS SELECT * FROM kg_edge")
    conn.commit()
    print("已备份到 kg_node_bak4_20261206 / kg_edge_bak4_20261206")

    with conn.cursor() as c2:
        for nkey, lines in season_updates.items():
            c2.execute("SELECT description FROM kg_node WHERE node_key = %s", (nkey,))
            row = c2.fetchone()
            if not row:
                continue
            old = row[0] or ""
            add = [ln for ln in lines if ln not in old]
            if not add:
                continue
            new = (old + "\n" if old else "") + "\n".join(add)
            c2.execute(
                "UPDATE kg_node SET description = %s, updated_at = now() WHERE node_key = %s",
                (new, nkey),
            )
        if new_edges:
            c2.executemany(
                """
                INSERT INTO kg_edge (edge_key, source_key, target_key, relation, weight, km,
                                     description, source)
                VALUES (%(edge_key)s, %(source_key)s, %(target_key)s, %(relation)s, %(weight)s,
                        %(km)s, %(description)s, %(source)s)
                ON CONFLICT (edge_key) DO UPDATE SET
                    description = EXCLUDED.description,
                    source = EXCLUDED.source,
                    updated_at = now()
                """,
                new_edges,
            )
        # 删掉虚节点及其边
        c2.execute(
            """
            DELETE FROM kg_edge
            WHERE source_key IN (SELECT node_key FROM kg_node WHERE type IN ('交通方式', '季节时段'))
               OR target_key IN (SELECT node_key FROM kg_node WHERE type IN ('交通方式', '季节时段'))
            """
        )
        removed_edges = c2.rowcount
        c2.execute("DELETE FROM kg_node WHERE type IN ('交通方式', '季节时段')")
        removed_nodes = c2.rowcount
    conn.commit()
    print(f"删除虚边 {removed_edges} 条、虚节点 {removed_nodes} 个")

    with conn.cursor() as c2:
        c2.execute(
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
