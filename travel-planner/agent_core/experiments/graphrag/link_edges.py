"""用 POI 对齐后的坐标，把图谱的边换算成真实物理距离。

这是 POI 对齐的第二重收益：对齐前"龙龛码头—才村"只是一条自然语言边，
对齐后两端都有经纬度，能算直线距离，进而校验语料里"骑行20分钟"这种说法是否靠谱，
也能给 planner 提供它现在完全缺失的"两个地点之间到底多远"。
"""

from __future__ import annotations

import json
import math
from pathlib import Path

import pandas as pd

ROOT = Path(__file__).parent
ok = pd.read_csv(ROOT / "poi_aliases.csv")
ok = ok[ok["status"] == "ok"]

coord = {}
for _, r in ok.iterrows():
    try:
        coord[r["entity"]] = (float(r["lng"]), float(r["lat"]))
    except (TypeError, ValueError):
        continue
print(f"有坐标的实体 {len(coord)} 个")


def hav(a: tuple[float, float], b: tuple[float, float]) -> float:
    lon1, lat1, lon2, lat2 = map(math.radians, [a[0], a[1], b[0], b[1]])
    dlon, dlat = lon2 - lon1, lat2 - lat1
    h = math.sin(dlat / 2) ** 2 + math.cos(lat1) * math.cos(lat2) * math.sin(dlon / 2) ** 2
    return 2 * 6371 * math.asin(math.sqrt(h))


rels = pd.read_parquet(ROOT / "rag" / "output" / "relationships.parquet")
rows = []
for _, r in rels.iterrows():
    s, t = r["source"], r["target"]
    if s in coord and t in coord:
        d = hav(coord[s], coord[t])
        if d > 0.05:  # 同一 POI 或紧邻的不算"通行边"
            rows.append({
                "source": s, "target": t, "km": round(d, 2),
                "weight": r["weight"], "description": (r["description"] or "")[:100],
            })

df = pd.DataFrame(rows).sort_values("km", ascending=False)
df.to_csv(ROOT / "edges_distance.csv", index=False, encoding="utf-8-sig")

print(f"总边数 {len(rels)}")
print(f"两端都有坐标、且非同一 POI 的边 {len(df)} 条（{len(df)/len(rels):.1%}）")
print("\n距离分布（km）:")
print(df["km"].describe().round(2).to_string())
print("\n最长的 10 条边（可作为「一天跑几个点」的硬约束候选）:")
print(df.head(10)[["source", "target", "km"]].to_string(index=False))
print("\n5km 以内的边（市内交通，正是现在算 8 元的那部分）:")
near = df[df["km"] <= 5]
print(f"{len(near)} 条，示例：")
print(near.head(10)[["source", "target", "km"]].to_string(index=False))
