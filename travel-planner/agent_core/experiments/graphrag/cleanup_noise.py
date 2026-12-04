"""清理图谱里的英文残留。

两件事：
1) 删掉纯英文/数字名的噪声实体（DAY1~DAY7、FAQ、SINA TIDE、自媒体账号名）——
   这些不是地点，是行程模板与攻略标题被当成实体抽了出来；
2) 把描述里"中文（English）"这种括注里的英文去掉。

先跑 --dry-run 看清单，再执行。
"""

from __future__ import annotations

import argparse
import re

import psycopg

DSN = "postgresql://postgres@127.0.0.1:5434/tripstar_kg"

# 纯英文/数字名，外加两个明显的账号/标题噪声
PURE_LATIN = re.compile(r"^[A-Za-z0-9 ]+$")
EXTRA_NOISE = {"ent:WUKONG的筋斗云"}
# 中文后面的英文括注：床单厂（Chuangdanchang）、花海（Marguerite Flower Sea）、8路巴士（Bus Route 8）
EN_PAREN = re.compile(r"[（(]\s*[A-Za-z][A-Za-z0-9 '\-\.&/·]*\s*[）)]")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()

    with psycopg.connect(DSN) as conn, conn.cursor() as cur:
        cur.execute("SELECT node_key, name, degree FROM kg_node")
        targets = [
            (k, n, d)
            for k, n, d in cur.fetchall()
            if PURE_LATIN.match(n or "") or k in EXTRA_NOISE
        ]
        print(f"待删节点 {len(targets)} 个：")
        for k, n, d in targets:
            print(f"  {k} | {n} | 度 {d}")

        cur.execute("SELECT count(*) FROM kg_run_hit WHERE node_key = ANY(%s)", ([k for k, _, _ in targets],))
        print("被 run_hit 引用的条数:", cur.fetchone()[0])

        cur.execute("SELECT node_key, description FROM kg_node WHERE description ~ '[（(][A-Za-z]'")
        node_fix = [(k, EN_PAREN.sub("", d)) for k, d in cur.fetchall()]
        cur.execute("SELECT edge_key, description FROM kg_edge WHERE description ~ '[（(][A-Za-z]'")
        edge_fix = [(k, EN_PAREN.sub("", d)) for k, d in cur.fetchall()]
        print(f"待去英文括注：节点 {len(node_fix)}、边 {len(edge_fix)}")
        for k, d in node_fix[:5]:
            print("  node", k, "->", d[:80])
        for k, d in edge_fix[:5]:
            print("  edge", k, "->", d[:80])

        if args.dry_run:
            conn.rollback()
            print("dry-run，未写入")
            return

        keys = [k for k, _, _ in targets]
        cur.execute("DELETE FROM kg_edge WHERE source_key = ANY(%s) OR target_key = ANY(%s)", (keys, keys))
        deleted_edges = cur.rowcount
        cur.execute("DELETE FROM kg_node WHERE node_key = ANY(%s)", (keys,))
        deleted_nodes = cur.rowcount
        cur.executemany(
            "UPDATE kg_node SET description = %s, updated_at = now() WHERE node_key = %s",
            [(d, k) for k, d in node_fix],
        )
        cur.executemany(
            "UPDATE kg_edge SET description = %s, updated_at = now() WHERE edge_key = %s",
            [(d, k) for k, d in edge_fix],
        )
        # 度重算，与 import_5a 口径一致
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
        print(f"删除节点 {deleted_nodes}、边 {deleted_edges}；去英文括注 节点 {len(node_fix)}、边 {len(edge_fix)}")

        cur.execute("SELECT count(*) FROM kg_node")
        print("剩余节点:", cur.fetchone()[0])
        cur.execute("SELECT count(*) FROM kg_edge")
        print("剩余边:", cur.fetchone()[0])
        cur.execute("SELECT node_key, name, description FROM kg_node WHERE description ~ '[A-Za-z]{4,}'")
        left = cur.fetchall()
        print("仍含英文的描述:", len(left))
        for k, n, d in left:
            print("  ", k, "|", n, "|", d[:90])


if __name__ == "__main__":
    main()
