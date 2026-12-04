"""对 results.json 打分：数字断言可溯源率 + 图谱实体覆盖度。

指标设计（小样本工程验证，不是学术评测）：
  numeric_claims    回答里出现的"数字+单位"断言数（元/分钟/公里/点…）
  traceable         其中能在语料原文里找到"同单位同数值"的比例 —— 可溯源率
  entities          回答提到的、且在图谱实体表里的专名数量 —— 覆盖度
  novel_names       回答里像专名、但图谱里没有的 4 字以上连续中文 —— 疑似编造（仅参考）
"""

from __future__ import annotations

import json
import re
import unicodedata
from collections import defaultdict
from pathlib import Path

import pandas as pd

ROOT = Path(__file__).parent
CORPUS = "\n".join(p.read_text(encoding="utf-8") for p in sorted((ROOT / "corpus").glob("*.txt")))

UNITS = r"(?:元|块|分钟|小时|公里|千米|km|米|天|人|次|点|元/人)"
NUM_RE = re.compile(r"(\d+(?:\.\d+)?)\s*" + "(" + UNITS + ")")
# 专名候选：连续中文 4 字以上（用来做"图谱外新词"的粗筛）
NAME_RE = re.compile(r"[\u4e00-\u9fa5]{4,}")

STOP = {"大理古城", "洱海", "苍山", "喜洲古镇", "双廊古镇", "沙溪古镇"}  # 高频地名不算区分度，仍计入


def norm(s: str) -> str:
    return unicodedata.normalize("NFKC", s)


def numeric_claims(text: str) -> list[tuple[str, str]]:
    return [(norm(n), u) for n, u in NUM_RE.findall(norm(text))]


def traceable(num: str, unit: str) -> bool:
    """语料里是否有"该数值 + 该单位"的近距离共现。"""
    flat = norm(CORPUS).replace(" ", "")
    for m in re.finditer(re.escape(num) + r"\s{0,3}" + re.escape(unit), flat):
        return True
    return False


def main() -> None:
    results = json.loads((ROOT / "results.json").read_text(encoding="utf-8"))
    ents = pd.read_parquet(ROOT / "rag" / "output" / "entities.parquet")
    ent_titles = {t for t in ents["title"].tolist() if isinstance(t, str) and len(t) >= 2}

    rows = []
    for key, r in sorted(results.items()):
        ans = r["answer"]
        if ans.startswith("__ERROR__"):
            rows.append({"key": key, "err": ans[:120]})
            continue
        claims = numeric_claims(ans)
        ok = sum(1 for n, u in claims if traceable(n, u))
        hit_ents = sorted({t for t in ent_titles if t in ans})
        novelty = sorted({w for w in NAME_RE.findall(ans) if w not in CORPUS and w not in ent_titles})
        rows.append({
            "key": key,
            "qid": r["qid"],
            "method": r["method"],
            "kind": r["kind"],
            "latency_s": r["latency_s"],
            "len": len(ans),
            "numeric_claims": len(claims),
            "traceable": ok,
            "trace_rate": round(ok / len(claims), 3) if claims else None,
            "entities": len(hit_ents),
            "novel_names": len(novelty),
            "novel_sample": novelty[:6],
        })

    df = pd.DataFrame([r for r in rows if "err" not in r])
    df.to_csv(ROOT / "scores.csv", index=False, encoding="utf-8-sig")

    agg = df.groupby("method").agg(
        n=("key", "count"),
        latency=("latency_s", "mean"),
        chars=("len", "mean"),
        claims=("numeric_claims", "mean"),
        trace_rate=("trace_rate", "mean"),
        ents=("entities", "mean"),
        novel=("novel_names", "mean"),
    ).round(2)
    print(agg.to_string())
    print()
    print(df[["key", "numeric_claims", "traceable", "trace_rate", "entities", "novel_names"]].to_string(index=False))

    errs = [r for r in rows if "err" in r]
    if errs:
        print("\nERRORS:")
        for e in errs:
            print(" ", e["key"], e["err"])


if __name__ == "__main__":
    main()
