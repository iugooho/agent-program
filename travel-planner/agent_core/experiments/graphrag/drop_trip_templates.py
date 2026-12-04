"""从图谱里移除"行程方案"类节点。

这些不是地点也不是活动，是旅行攻略里的行程标题（3 日游、7 天 6 晚、东线行程…）
被当成实体抽进了图，图上点开只能看到一段行程介绍，对规划没有取数价值。

先 --dry-run 看清单与影响，再执行。
"""

from __future__ import annotations

import argparse

import psycopg

DSN = "postgresql://postgres@127.0.0.1:5434/tripstar_kg"

KEYS = [
    "ent:大理环洱海3日游",
    "ent:环海东线行程",
    "ent:环海西线行程",
    "ent:大理躺平7天",
    "ent:七日慢游",
    "ent:大理3天2夜",
    "ent:沙溪古镇行程",
    "ent:补漏行程",
    "ent:98元环海一日游",
    "ent:环海一日游",
    "ent:两日自驾游览",
    "ent:7天行程",
    "ent:3天2夜",
    "ent:7天6晚",
]


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()

    with psycopg.connect(DSN) as conn, conn.cursor() as cur:
        cur.execute("SELECT node_key, name, type, degree FROM kg_node WHERE node_key = ANY(%s)", (KEYS,))
        found = cur.fetchall()
        print(f"命中节点 {len(found)}/14：")
        for k, n, t, d in found:
            cur.execute("SELECT count(*) FROM kg_edge WHERE source_key=%s OR target_key=%s", (k, k))
            e = cur.fetchone()[0]
            cur.execute("SELECT count(*) FROM kg_run_hit WHERE node_key=%s", (k,))
            h = cur.fetchone()[0]
            print(f"  {n:16} 类型 {t:6} 度 {d:2} 边 {e:2} 命中 {h}")
        missing = set(KEYS) - {k for k, _, _, _ in found}
        if missing:
            print("未找到:", missing)

        if args.dry_run:
            conn.rollback()
            print("dry-run，未写入")
            return

        keys = [k for k, _, _, _ in found]
        cur.execute("DELETE FROM kg_edge WHERE source_key = ANY(%s) OR target_key = ANY(%s)", (keys, keys))
        de = cur.rowcount
        cur.execute("DELETE FROM kg_node WHERE node_key = ANY(%s)", (keys,))
        dn = cur.rowcount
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
        print(f"删除节点 {dn}、边 {de}")
        cur.execute("SELECT count(*) FROM kg_node")
        print("剩余节点:", cur.fetchone()[0])
        cur.execute("SELECT count(*) FROM kg_edge")
        print("剩余边:", cur.fetchone()[0])
        cur.execute("SELECT count(*) FROM kg_node WHERE type='活动'")
        print("剩余活动节点:", cur.fetchone()[0])


if __name__ == "__main__":
    main()
