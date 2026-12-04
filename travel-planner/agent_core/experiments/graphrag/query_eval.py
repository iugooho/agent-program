"""GraphRAG 最小验证：三路问答对比。

对照三条链路回答同一批问题：
  baseline   —— 直接问 DeepSeek，不给任何检索（模拟"模型自有常识"）
  local      —— GraphRAG local search（实体+关系+text unit 局部检索）
  global     —— GraphRAG global search（社区摘要 map-reduce）

输出 results.json，交给 score.py 打分。
"""

from __future__ import annotations

import base64
import json
import os
import subprocess
import sys
import time
from pathlib import Path

import requests

ROOT = Path(__file__).parent
RAG = ROOT / "rag"
PY = ROOT / ".venv" / "Scripts" / "python.exe"
GRAPHRAG = ROOT / ".venv" / "Scripts" / "graphrag.exe"

DEEPSEEK_KEY = os.environ.get("DEEPSEEK_API_KEY", "")
DEEPSEEK_URL = "https://api.deepseek.com/v1/chat/completions"

QUESTIONS = [
    # 全局/覆盖型：需要把散在多篇里的点凑成一个方案
    ("q1", "global", "大理三天，想覆盖大理古城、洱海和一个安静点的古镇，怎么组合不重复？"),
    ("q2", "global", "带老人和小孩去大理玩五天，哪些点要避开、哪些点适合？"),
    ("q3", "global", "大理哪些景点需要提前预约或购票？各要提前多久？"),
    ("q4", "global", "环洱海，海西和海东各有什么特点？住哪边更合适？"),
    ("q5", "global", "大理冬天有什么值得专门去看的？各自什么时间最合适？"),
    # 多跳/关系型：需要"从 A 到 B 多久""A 和 B 挨着吗"这种边
    ("q6", "local", "从龙龛码头出发沿洱海骑行到喜洲，沿途会经过哪些地方？各段大概要多久？"),
    ("q7", "local", "崇圣寺三塔和苍山挨着吗？一天能不能都去，怎么安排？"),
    ("q8", "local", "双廊古镇附近还有什么值得去的？安排一个下午怎么走？"),
    ("q9", "local", "沙溪古镇离大理古城多远？值得单独安排一天吗？"),
    ("q10", "local", "喜洲古镇除了古镇本身，周边还有什么？"),
]

SYS = "你是云南大理本地的行程规划师。回答要具体，涉及距离、时长、票价、开放时间请给出明确数字。"


def ask_baseline(question: str) -> str:
    r = requests.post(
        DEEPSEEK_URL,
        headers={"Authorization": f"Bearer {DEEPSEEK_KEY}"},
        json={
            "model": "deepseek-chat",
            "messages": [
                {"role": "system", "content": SYS},
                {"role": "user", "content": question},
            ],
            "temperature": 0,
        },
        timeout=180,
    )
    r.raise_for_status()
    return r.json()["choices"][0]["message"]["content"]


def ask_graphrag(question: str, method: str) -> str:
    """走 graphrag 自带 API（进程内调用会带上一堆状态，改用 CLI 子进程最干净）。"""
    cmd = [
        str(GRAPHRAG),
        "query",
        "--root", str(RAG),
        "--method", method,
        "--response-type", "text",
        question,  # 3.3 是位置参数
    ]
    p = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", timeout=900)
    if p.returncode != 0:
        return f"__ERROR__ {p.stderr[-800:]}"
    return p.stdout


def main() -> None:
    methods = sys.argv[1:] or ["baseline", "local", "global"]
    out_path = ROOT / "results.json"
    results = json.loads(out_path.read_text(encoding="utf-8")) if out_path.exists() else {}

    for qid, kind, q in QUESTIONS:
        # global 方法只对 global 类问题有意义，local 方法两个都跑
        for m in methods:
            if m == "baseline":
                pass
            elif m == "global" and kind != "global":
                continue
            elif m == "local" and kind != "local":
                continue
            key = f"{qid}|{m}"
            if key in results and not results[key]["answer"].startswith("__ERROR__"):
                print(f"skip {key}")
                continue
            t0 = time.time()
            try:
                ans = ask_baseline(q) if m == "baseline" else ask_graphrag(q, m)
            except Exception as e:  # noqa: BLE001
                ans = f"__ERROR__ {e}"
            results[key] = {
                "qid": qid,
                "method": m,
                "kind": kind,
                "question": q,
                "answer": ans,
                "latency_s": round(time.time() - t0, 1),
            }
            out_path.write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")
            print(f"{key} {results[key]['latency_s']}s len={len(ans)}")

    print("done", len(results))


if __name__ == "__main__":
    if not DEEPSEEK_KEY:
        sys.exit("DEEPSEEK_API_KEY 未设置")
    main()
