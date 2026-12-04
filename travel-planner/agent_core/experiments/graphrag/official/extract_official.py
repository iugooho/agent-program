"""把官方口径整理成可校验的约束层。

和 `extract_constraints.py` 的分工：那边从 17 篇攻略里抽"用户经验"，
这边只认 `official/sources.json` 里登记的官方页，并且**每条事实的引文必须
真的出现在抓下来的正文里**——对不上就丢，宁缺毋滥。这是"官方背书"的可执行定义：
不是标一个 tier 字段就算，而是引文能回原页查到。

用法：python official/extract_official.py
输出：official_constraints.json（同时复制一份到 agent_core/data/constraints/dali_official.json）
"""

from __future__ import annotations

import json
import re
import shutil
from datetime import datetime
from pathlib import Path

BASE = Path(__file__).parent
RAW = BASE / "raw"
OUT = BASE.parent / "official_constraints.json"
APP_DATA = BASE.parents[2] / "data" / "constraints" / "dali_official.json"

SOURCES = json.loads((BASE / "sources.json").read_text(encoding="utf-8"))
FACTS = json.loads((BASE / "manual_facts.json").read_text(encoding="utf-8"))["items"]

# 覆盖关系：旧口径被新口径取代后不再参与冲突提示
TIER_RANK = {"gov": 3, "operator": 2, "official_media": 1.5, "operator_archive": 1}


def norm(text: str) -> str:
    """去掉所有空白再比对，避免原文换行/全角空格导致引文匹配失败。"""
    return re.sub(r"\s+", "", text or "")


def load_text(sid: str) -> str:
    p = RAW / f"{sid}.txt"
    return p.read_text(encoding="utf-8") if p.exists() else ""


def main() -> None:
    items: list[dict] = []
    dropped: list[dict] = []
    for fact in FACTS:
        sid = fact["source_id"]
        meta = SOURCES.get(sid)
        if not meta:
            dropped.append({**fact, "reason": "source_not_registered"})
            continue
        text = load_text(sid)
        if not text:
            dropped.append({**fact, "reason": "source_not_fetched"})
            continue
        quote = fact.get("quote") or ""
        verified = fact.get("verified") or "auto"
        if verified == "auto":
            if not quote or norm(quote) not in norm(text):
                dropped.append({**fact, "reason": "quote_not_found"})
                continue
        # 图片表格/图片时刻表：数字是人工录的，保留但要人工复核
        items.append(
            {
                "target": fact["target"],
                "aliases": fact.get("aliases") or [],
                "field": fact["field"],
                "value": fact["value"],
                "hard": True,
                "source_id": sid,
                "source_url": meta["url"],
                "issuer": meta["issuer"],
                "site": meta["site"],
                "tier": meta["tier"],
                "doc_no": meta.get("doc_no", ""),
                "publish": meta.get("publish", ""),
                "quote": quote,
                "verified": verified,
                "stale": bool(fact.get("stale")),
                "superseded_by": fact.get("superseded_by", ""),
                "needs_review": verified in ("manual_table", "manual_image")
                or bool(fact.get("stale")),
            }
        )

    payload = {
        "generated_at": datetime.now().isoformat(timespec="seconds"),
        "sources": SOURCES,
        "items": items,
        "dropped": dropped,
        "stats": {
            "items": len(items),
            "dropped": len(dropped),
            "by_field": {},
            "by_tier": {},
            "needs_review": sum(1 for x in items if x["needs_review"]),
        },
    }
    for x in items:
        payload["stats"]["by_field"][x["field"]] = payload["stats"]["by_field"].get(x["field"], 0) + 1
        payload["stats"]["by_tier"][x["tier"]] = payload["stats"]["by_tier"].get(x["tier"], 0) + 1

    OUT.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
    APP_DATA.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(OUT, APP_DATA)

    print(f"官方条目 {len(items)} 条，丢弃 {len(dropped)} 条")
    for d in dropped:
        print("  丢弃:", d.get("target"), d.get("field"), "→", d["reason"])
    for x in items:
        flag = "  [待复核]" if x["needs_review"] else ""
        print(f"  {x['target']} / {x['field']} ← {x['issuer']}（{x['tier']}）{flag}")
    print(f"\n输出：{OUT}\n复制：{APP_DATA}")


if __name__ == "__main__":
    main()
