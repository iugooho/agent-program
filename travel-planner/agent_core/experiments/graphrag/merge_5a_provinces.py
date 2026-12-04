"""5A 数据入库后的收尾：省节点改名 + 合并重名实体。可重复执行。

1) prov:<省> 的 name 由简称改成全称（云南省 / 河南省 / 新疆维吾尔自治区 …），
   避免与 GraphRAG 抽出来的同名单字实体（ent:云南、ent:北京…）在图上撞名。
2) ent:<省简称> 这类省名实体，边全部并到 prov:<省>，然后删掉本体：
   它们本来就是"那个省"的概念，并进来还能让大理的图与省节点连通。
3) 大理已有的"崇圣寺三塔文化旅游区"（poi:B0368000BF，28 度）与 5A 名单里的同名胜景
   合并成一个，保留有边的那条，补上省份。
"""

from __future__ import annotations

import psycopg

DSN = "postgresql://postgres@127.0.0.1:5434/tripstar_kg"

FULL_NAME = {
    "北京": "北京市",
    "天津": "天津市",
    "河北": "河北省",
    "山西": "山西省",
    "内蒙古": "内蒙古自治区",
    "辽宁": "辽宁省",
    "吉林": "吉林省",
    "黑龙江": "黑龙江省",
    "上海": "上海市",
    "江苏": "江苏省",
    "浙江": "浙江省",
    "安徽": "安徽省",
    "福建": "福建省",
    "江西": "江西省",
    "山东": "山东省",
    "河南": "河南省",
    "湖北": "湖北省",
    "湖南": "湖南省",
    "广东": "广东省",
    "广西": "广西壮族自治区",
    "海南": "海南省",
    "重庆": "重庆市",
    "四川": "四川省",
    "贵州": "贵州省",
    "云南": "云南省",
    "西藏": "西藏自治区",
    "陕西": "陕西省",
    "甘肃": "甘肃省",
    "青海": "青海省",
    "宁夏": "宁夏回族自治区",
    "新疆": "新疆维吾尔自治区",
}


def merge_province(conn: psycopg.Connection, short: str, full: str) -> str:
    with conn.cursor() as cur:
        prov = f"prov:{short}"
        cur.execute("UPDATE kg_node SET name = %s, description = %s, updated_at = now() WHERE node_key = %s",
                    (full, f"{full}，该省 5A 级景区的归属中心点", prov))
        alias_from = f"ent:{short}"
        cur.execute("SELECT count(*) FROM kg_node WHERE node_key = %s", (alias_from,))
        if cur.fetchone()[0] == 0:
            cur.execute("SELECT count(*) FROM kg_node WHERE node_key = %s", (f"ent:{full}",))
            if cur.fetchone()[0] == 0:
                return ""
            alias_from = f"ent:{full}"
        moved = 0
        for col, other in (("source_key", "target_key"), ("target_key", "source_key")):
            cur.execute(f"SELECT edge_key, {other} FROM kg_edge WHERE {col} = %s", (alias_from,))
            for edge_key, other_key in cur.fetchall():
                # 已经有同一对端点的边就跳过，避免撞唯一键
                cur.execute(
                    "SELECT 1 FROM kg_edge WHERE (source_key = %s AND target_key = %s) OR (source_key = %s AND target_key = %s)",
                    (prov, other_key, other_key, prov),
                )
                if cur.fetchone():
                    cur.execute("DELETE FROM kg_edge WHERE edge_key = %s", (edge_key,))
                    continue
                new_key = f"{prov}|{other_key}" if col == "source_key" else f"{other_key}|{prov}"
                cur.execute(
                    f"UPDATE kg_edge SET {col} = %s, edge_key = %s, updated_at = now() WHERE edge_key = %s",
                    (prov, new_key, edge_key),
                )
                moved += 1
        cur.execute("DELETE FROM kg_node WHERE node_key = %s", (alias_from,))
        return f"{alias_from} → {prov}（迁移边 {moved}）"


def merge_chongsheng(conn: psycopg.Connection) -> str:
    keep, drop = "poi:B0368000BF", "sight:云南:崇圣寺三塔文化旅游区"
    with conn.cursor() as cur:
        cur.execute("SELECT count(*) FROM kg_node WHERE node_key = %s", (drop,))
        if cur.fetchone()[0] == 0:
            return ""
        cur.execute(
            "UPDATE kg_node SET province = COALESCE(province, '云南'), city = '大理' WHERE node_key = %s",
            (keep,),
        )
        cur.execute("SELECT edge_key, source_key, target_key FROM kg_edge WHERE source_key = %s OR target_key = %s",
                    (drop, drop))
        for edge_key, src, dst in cur.fetchall():
            new_src = keep if src == drop else src
            new_dst = keep if dst == drop else dst
            if new_src == new_dst:
                cur.execute("DELETE FROM kg_edge WHERE edge_key = %s", (edge_key,))
                continue
            new_key = f"{new_src}|{new_dst}"
            cur.execute("SELECT 1 FROM kg_edge WHERE edge_key = %s", (new_key,))
            if cur.fetchone():
                cur.execute("DELETE FROM kg_edge WHERE edge_key = %s", (edge_key,))
                continue
            cur.execute(
                "UPDATE kg_edge SET source_key = %s, target_key = %s, edge_key = %s, updated_at = now() WHERE edge_key = %s",
                (new_src, new_dst, new_key, edge_key),
            )
        cur.execute("DELETE FROM kg_node WHERE node_key = %s", (drop,))
        return f"{drop} → {keep}"


def main() -> None:
    with psycopg.connect(DSN, autocommit=False) as conn:
        notes = []
        for short, full in FULL_NAME.items():
            note = merge_province(conn, short, full)
            if note:
                notes.append(note)
        note = merge_chongsheng(conn)
        if note:
            notes.append(note)
        with conn.cursor() as cur:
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
        with conn.cursor() as cur:
            cur.execute("SELECT count(*) FROM kg_node")
            n = cur.fetchone()[0]
            cur.execute("SELECT count(*) FROM kg_edge")
            e = cur.fetchone()[0]
            cur.execute("""
                SELECT name, array_agg(node_key ORDER BY node_key) FROM kg_node
                GROUP BY name HAVING count(*) > 1 ORDER BY 1
            """)
            dup = cur.fetchall()
    for line in notes:
        print("合并", line)
    print(f"库内：节点 {n} / 边 {e}")
    print("同名节点：", dup if dup else "无")


if __name__ == "__main__":
    main()
