"""把图谱里英文的 description 翻成中文。

只有大理 GraphRAG 语料那一批（45 个节点、56 条边）的描述是英文原文，
详情侧栏直接展示，读起来很割裂。这里用 DeepSeek 逐条译成中文再写回。

用法：
    python experiments/graphrag/translate_descriptions.py --dry-run
    python experiments/graphrag/translate_descriptions.py
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
from concurrent.futures import ThreadPoolExecutor

import psycopg
from dotenv import load_dotenv
from openai import OpenAI

DSN = "postgresql://postgres@127.0.0.1:5434/tripstar_kg"
EN_RE = re.compile(r"[A-Za-z]{4,}")

SYSTEM = (
    "你是旅游知识库的译审。把用户给的一段景区/地点/交通介绍翻成简洁、通顺的中文。"
    "要求：1) 不留英文原句，括号里的中文名保留；2) 专有名词用通行中文译名（Erhai Lake→洱海，"
    "Cangshan Mountain→苍山）；3) 保留原文的信息量，不添加原文没有的内容；4) 只输出译文正文，不要解释。"
)


def needs(text: str | None) -> bool:
    return bool(text) and bool(EN_RE.search(text))


def translate(client: OpenAI, model: str, text: str) -> str:
    for _ in range(3):
        try:
            resp = client.chat.completions.create(
                model=model,
                temperature=0.2,
                messages=[
                    {"role": "system", "content": SYSTEM},
                    {"role": "user", "content": text},
                ],
            )
            out = (resp.choices[0].message.content or "").strip()
            if out and not EN_RE.search(out):
                return out
            if out:
                return out
        except Exception as exc:  # noqa: BLE001
            print("retry:", exc, file=sys.stderr)
    raise RuntimeError("翻译失败")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()

    load_dotenv()
    key = os.getenv("DEEPSEEK_API_KEY", "")
    if len(key) < 10:
        sys.exit("缺少 DEEPSEEK_API_KEY")
    client = OpenAI(api_key=key, base_url=os.getenv("DEEPSEEK_BASE_URL", "https://api.deepseek.com/v1"))
    model = os.getenv("DEEPSEEK_MODEL", "deepseek-chat")

    with psycopg.connect(DSN) as conn, conn.cursor() as cur:
        cur.execute("SELECT node_key, name, description FROM kg_node WHERE description ~ '[A-Za-z]{4,}'")
        nodes = cur.fetchall()
        cur.execute("SELECT edge_key, description FROM kg_edge WHERE description ~ '[A-Za-z]{4,}'")
        edges = cur.fetchall()

    print(f"待翻译：节点 {len(nodes)} 条，边 {len(edges)} 条")
    if args.dry_run:
        for key_, name, desc in nodes[:3]:
            print("---", key_, name, "\n", desc[:160])
        return

    def work(item):
        kind, key_, _, text = item
        return kind, key_, translate(client, model, text)

    jobs = [("node", k, n, d) for k, n, d in nodes] + [("edge", k, None, d) for k, d in edges]
    done = []
    with ThreadPoolExecutor(max_workers=5) as pool:
        for i, (kind, key_, zh) in enumerate(pool.map(work, jobs), 1):
            done.append((kind, key_, zh))
            if i % 10 == 0:
                print(f"  已译 {i}/{len(jobs)}")

    node_rows = [(zh, k) for kind, k, zh in done if kind == "node"]
    edge_rows = [(zh, k) for kind, k, zh in done if kind == "edge"]
    with psycopg.connect(DSN) as conn, conn.cursor() as cur:
        cur.executemany("UPDATE kg_node SET description = %s, updated_at = now() WHERE node_key = %s", node_rows)
        cur.executemany("UPDATE kg_edge SET description = %s, updated_at = now() WHERE edge_key = %s", edge_rows)
        conn.commit()
        cur.execute("SELECT count(*) FROM kg_node WHERE description ~ '[A-Za-z]{4,}'")
        left_n = cur.fetchone()[0]
        cur.execute("SELECT count(*) FROM kg_edge WHERE description ~ '[A-Za-z]{4,}'")
        left_e = cur.fetchone()[0]
    print(f"写回完成：节点 {len(node_rows)}、边 {len(edge_rows)}；仍含英文：节点 {left_n}、边 {left_e}")


if __name__ == "__main__":
    main()
