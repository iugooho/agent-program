"""把共享同一 poi_id 的多个实体合并成一条地点台账，并把关系表一起去重。

前面的对齐只是让五个"双廊"共享一个 poi_id，但它们各自还带着半段描述，
关系表里也还是五份互相指的边。这一步做真正的合并：

  实体层  37 组 → 1 条地点（别名合并、描述去重、度数相加）
  关系层  把 source/target 映射到合并后的地点，丢自环，同一对合并

产出 places.json + edges_merged.csv，是给 planner 直接吃的那一层。
"""

from __future__ import annotations

import json
import math
import re
from collections import defaultdict
from pathlib import Path

import pandas as pd

ROOT = Path(__file__).parent
OUT = ROOT / "rag" / "output"

SENT_SPLIT = re.compile(r"[。；;!?！？\n]+")


def hav(lng1: float, lat1: float, lng2: float, lat2: float) -> float:
    lon1, la1, lon2, la2 = map(math.radians, [lng1, lat1, lng2, lat2])
    h = (math.sin((la2 - la1) / 2) ** 2
         + math.cos(la1) * math.cos(la2) * math.sin((lon2 - lon1) / 2) ** 2)
    return 2 * 6371 * math.asin(math.sqrt(h))


def merge_descriptions(descs: list[str], limit: int = 8) -> str:
    """按句去重合并，长句优先，避免同一句话在五个别名里重复五遍。"""
    seen: set[str] = set()
    sents: list[str] = []
    for d in descs:
        for s in SENT_SPLIT.split(d or ""):
            s = s.strip(" ，,、")
            if len(s) < 6:
                continue
            key = s[:20]
            if key in seen:
                continue
            seen.add(key)
            sents.append(s)
    sents.sort(key=len, reverse=True)
    return "。".join(sents[:limit]) + ("。" if sents else "")


def main() -> None:
    ents = pd.read_parquet(OUT / "entities.parquet")
    rels = pd.read_parquet(OUT / "relationships.parquet")
    aliases = pd.read_csv(ROOT / "poi_aliases.csv")
    ok = aliases[aliases["status"] == "ok"]

    # entity -> 规范化 key
    canon: dict[str, str] = {}
    meta: dict[str, dict] = {}
    for _, r in ok.iterrows():
        k = f"poi:{r['poi_id']}"
        canon[r["entity"]] = k
        meta.setdefault(k, {
            "name": r["poi_name"], "type": r["type"], "aliases": [],
            "lng": float(r["lng"]), "lat": float(r["lat"]),
            "poi_id": r["poi_id"], "adname": r["adname"],
        })
        meta[k]["aliases"].append(r["entity"])

    deg = dict(zip(ents["title"], ents["degree"]))
    desc = dict(zip(ents["title"], ents["description"]))
    tu = dict(zip(ents["title"], ents["text_unit_ids"]))
    etype = dict(zip(ents["title"], ents["type"]))

    places: dict[str, dict] = {}
    for name in ents["title"]:
        k = canon.get(name, f"ent:{name}")
        p = places.setdefault(k, {
            "key": k, "name": name, "type": etype.get(name, ""),
            "aliases": [], "degree": 0, "_descs": [], "_tu": set(),
        })
        p["aliases"].append(name)
        p["degree"] += int(deg.get(name, 0) or 0)
        p["_descs"].append(desc.get(name) or "")
        vals = tu.get(name)
        for t in (list(vals) if vals is not None else []):
            p["_tu"].add(str(t))
        # 显示名取度数最高的那个实体
        if int(deg.get(name, 0) or 0) > int(deg.get(p["name"], 0) or 0):
            p["name"] = name

    for k, p in places.items():
        primary = p["name"]  # 度数最高的实体名，作为显示名
        if k in meta:
            p.update({kk: vv for kk, vv in meta[k].items() if kk != "aliases"})
            p["poi_name"] = p["name"]
            p["aliases"] = sorted(set(p["aliases"]) | set(meta[k]["aliases"]))
        else:
            p["poi_name"] = primary
        p["name"] = primary
        p["description"] = merge_descriptions(p["_descs"])
        p["n_text_units"] = len(p["_tu"])
        p.pop("_descs")
        p.pop("_tu")

    # ---- 关系重映射 ----
    edges: dict[tuple[str, str], dict] = {}
    self_loops = 0
    for _, r in rels.iterrows():
        a = canon.get(r["source"], f"ent:{r['source']}")
        b = canon.get(r["target"], f"ent:{r['target']}")
        if a == b:
            self_loops += 1
            continue
        key = tuple(sorted([a, b]))
        e = edges.setdefault(key, {"a": key[0], "b": key[1], "weight": 0.0, "desc": "", "n": 0})
        e["weight"] += float(r["weight"] or 1)
        e["n"] += 1
        if len(r["description"] or "") > len(e["desc"]):
            e["desc"] = r["description"] or ""

    rows = []
    for e in edges.values():
        pa, pb = places.get(e["a"]), places.get(e["b"])
        km = None
        if pa and pb and pa.get("lng"):
            km = round(hav(pa["lng"], pa["lat"], pb["lng"], pb["lat"]), 2)
        rows.append({
            "source": pa["name"] if pa else e["a"],
            "target": pb["name"] if pb else e["b"],
            "source_key": e["a"], "target_key": e["b"],
            "weight": round(e["weight"], 2), "merged_from": e["n"],
            "km": km, "description": e["desc"][:160],
        })

    df = pd.DataFrame(rows).sort_values("km", ascending=False, na_position="last")
    df.to_csv(ROOT / "edges_merged.csv", index=False, encoding="utf-8-sig")
    (ROOT / "places.json").write_text(
        json.dumps({k: v for k, v in sorted(places.items())}, ensure_ascii=False, indent=1),
        encoding="utf-8",
    )

    merged_groups = [p for p in places.values() if len(p["aliases"]) > 1]
    print(f"实体 {len(ents)} → 合并后地点 {len(places)}（其中多别名组 {len(merged_groups)} 个）")
    print(f"关系 {len(rels)} → 去自环 {self_loops} 条 → 去重合并后 {len(df)} 条")
    print(f"带坐标可算距离的边 {df['km'].notna().sum()} 条")
    print("\n合并后度数最高的 12 个地点：")
    for p in sorted(places.values(), key=lambda x: -x["degree"])[:12]:
        print(f"  {p['name']} (deg={p['degree']}, 别名 {len(p['aliases'])}, tu={p['n_text_units']})")
    print("\n合并后最长的 8 条边：")
    top = df[df["km"].notna()].head(8)
    print(top[["source", "target", "km", "merged_from"]].to_string(index=False))


if __name__ == "__main__":
    main()
