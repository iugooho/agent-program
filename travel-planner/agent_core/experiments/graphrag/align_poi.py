"""把 GraphRAG 抽出来的实体对齐到高德 POI 主键。

为什么做这件事：907 个实体里有 560 对名字互相包含（双廊 / 双廊古镇、
环洱海巴士 / 环洱海观光巴士…），纯靠 LLM 消歧填不满。而 TripStar 本来就在调
高德，手里有 POI id —— 让每个图谱实体挂上一个确定的 poi_id，图就有了真实主键：
  · 消歧：不同实体映射到同一 poi_id → 下游可视为同一地点
  · 校准：实体坐标 → 实体间真实直线距离，可校验语料里写的"骑行 20 分钟"
  · 接入：poi_id 是 planner 已经在用的对象，不用再写一层适配

产出：
  poi_aliases.csv    每个实体的对齐结果（含置信度与匹配方式）
  poi_alias_map.json entity -> poi_id 的干净映射，供下游消费
  poi_unmatched.csv  未对齐 / 低置信实体，供人工补别名
  poi_raw_cache.json 高德原始响应缓存（断点续跑，省额度）

用法：
  python align_poi.py            # 断点续跑
  python align_poi.py --rebuild  # 忽略缓存重跑
"""

from __future__ import annotations

import argparse
import json
import re
import time
from pathlib import Path

import pandas as pd
import requests

ROOT = Path(__file__).parent
ENV = ROOT.parent.parent / ".env"
CACHE = ROOT / "poi_raw_cache.json"
MANUAL_PATH = ROOT / "poi_alias_manual.json"
CITY_ADCODE = "532900"  # 大理白族自治州
AMAP_URL = "https://restapi.amap.com/v3/place/text"

MANUAL = json.loads(MANUAL_PATH.read_text(encoding="utf-8")) if MANUAL_PATH.exists() else {}
ACCEPT = set(MANUAL.get("accept", []))          # 人工确认当前候选正确 → 直接收
RETRY = MANUAL.get("retry", {})                 # 换关键词重搜
REJECT = set(MANUAL.get("reject", [])) | set(MANUAL.get("not_poi", []))  # 明确不可对齐
RELAX = MANUAL.get("relax_type", {})
FORCE = {k: v for k, v in MANUAL.get("force", {}).items() if not k.startswith("_")}

# 只对"地点类"实体做对齐；活动/季节时段/交通方式 不是 POI
PLACE_TYPES = {"景点", "地点", "村落", "住宿", "餐饮"}

# 归一化时剥掉的后缀（长的先替换）
SUFFIXES = [
    "文化旅游区", "风景名胜区", "国家级旅游景区", "旅游景区", "风景区", "景区",
    "古镇", "古城", "古村", "村", "镇", "码头", "公园", "湿地", "博物馆",
    "游客中心", "观景台", "索道站", "驿站",
]
# 名字里常见的括号补充说明
PAREN_RE = re.compile(r"[（(][^）)]*[）)]")

# LLM 抽出来的"类别词"，本身不是 POI（民宿/餐饮/景点这种），对齐时单独归类，
# 不算对齐失败 —— 它们在下游应该被过滤掉，而不是硬塞一个 POI。
GENERIC_EXACT = {
    "民宿", "住宿", "餐饮", "景点", "地点", "咖啡馆", "客栈", "酒店", "海景房",
    "多海景房", "白族菜", "白族菜馆", "本地菜", "小吃", "美食", "餐厅", "饭店",
    "早餐", "米线", "烧烤", "文创", "手作", "非遗工作室", "本地菜市场", "菜市场",
    "停车场", "游客中心", "观景台", "码头", "驿站", "补给点", "拍照点", "打卡点",
    "集市", "市集", "市场", "商业街", "步行街", "海西民宿", "双廊民宿", "海景民宿",
    "特色民宿", "客栈民宿", "民宿区", "住宿区", "休息区",
}
GENERIC_SUFFIX_RE = re.compile(r"(民宿|客栈|酒店|饭店|餐厅|菜馆|小吃|住宿|海景房)$")


def is_generic(name: str, typ: str) -> bool:
    n = clean_name(name)
    if n in GENERIC_EXACT:
        return True
    # "XX民宿""XX酒店"这种只有 2 字前缀的，基本也是泛称
    if typ in {"住宿", "餐饮"} and len(n) <= 5 and GENERIC_SUFFIX_RE.search(n):
        return True
    return False


def load_key() -> str:
    for line in ENV.read_text(encoding="utf-8").splitlines():
        if line.startswith("AMAP_API_KEY="):
            return line.split("=", 1)[1].strip()
    raise SystemExit("AMAP_API_KEY 未找到")


def clean_name(s: str) -> str:
    s = PAREN_RE.sub("", s)
    return s.strip()


def core(s: str) -> str:
    """去掉修饰后缀，用于"崇圣寺三塔文化旅游区" == "崇圣寺三塔"这类比较。"""
    n = clean_name(s)
    for suf in SUFFIXES:  # 已按长度降序，逐个剥
        if n.endswith(suf) and len(n) - len(suf) >= 2:
            n = n[: len(n) - len(suf)]
            break
    return n


def amap(key: str, name: str) -> list[dict]:
    params = {
        "key": key,
        "keywords": clean_name(name),
        "city": CITY_ADCODE,
        "citylimit": "true",
        "offset": 5,
        "page": 1,
        "extensions": "base",
    }
    try:
        r = requests.get(AMAP_URL, params=params, timeout=15)
        d = r.json()
        if d.get("status") != "1":
            return [{"__error__": d.get("info", "unknown")}]
        out = []
        for p in d.get("pois", []) or []:
            lng, lat = (p.get("location") or ",").split(",")[:2]
            out.append({
                "id": p.get("id"),
                "name": p.get("name"),
                "type": p.get("type"),
                "adname": p.get("adname"),
                "address": p.get("address"),
                "lng": lng,
                "lat": lat,
            })
        return out
    except Exception as e:  # noqa: BLE001
        return [{"__error__": str(e)[:80]}]


# 高德 POI 大类必须和图谱实体类型对得上，否则"西岸""云南""北停车场"这种泛词
# 会被配到城里随便一家同名商户上（实测确实发生了）。
TYPE_MAP = {
    "景点": ("风景名胜", "科教文化服务", "地名地址信息", "交通设施服务"),
    "村落": ("地名地址信息", "风景名胜"),
    "地点": ("地名地址信息", "风景名胜", "交通设施服务", "科教文化服务"),
    "住宿": ("住宿服务",),
    "餐饮": ("餐饮服务",),
}


def type_ok(ent_type: str, poi_type: str | None) -> bool:
    if not poi_type:
        return False
    allow = list(TYPE_MAP.get(ent_type, ())) + list(RELAX.get(ent_type, []))
    return any(poi_type.startswith(a) for a in allow)


def score(name: str, poi: dict) -> tuple[float, str]:
    a, b = clean_name(name), clean_name(poi.get("name") or "")
    if not b:
        return 0.0, ""
    if a == b:
        return 1.0, "exact"
    ca, cb = core(a), core(b)
    if ca and ca == cb:
        return 0.95, "core-equal"
    if ca and cb and (ca in cb or cb in ca) and abs(len(ca) - len(cb)) <= 4:
        return 0.85, "contains"
    if len(a) >= 2 and (a in b or b in a):
        return 0.7, "weak-contains"
    # 兜底：名字中间被插入修饰词（先锋书局 vs 先锋沙溪白族书局），要求共享首尾
    if len(a) >= 3 and len(b) >= 3:
        import difflib
        r = difflib.SequenceMatcher(None, a, b).ratio()
        shared = (a[:2] == b[:2]) or (a[-2:] == b[-2:])
        if r >= 0.6 and shared:
            return round(0.6 + (r - 0.6) * 0.25, 2), "fuzzy"
    return 0.0, ""


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--rebuild", action="store_true")
    ap.add_argument("--sleep", type=float, default=0.32, help="每次请求间隔，控制 QPS")
    args = ap.parse_args()

    key = load_key()
    cache: dict[str, list] = {}
    if CACHE.exists() and not args.rebuild:
        cache = json.loads(CACHE.read_text(encoding="utf-8"))

    ents = pd.read_parquet(ROOT / "rag" / "output" / "entities.parquet")
    ents = ents[ents["type"].isin(PLACE_TYPES)].copy()
    ents = ents.sort_values("degree", ascending=False)
    print(f"待对齐实体 {len(ents)} 个（类型: {sorted(PLACE_TYPES)}）")

    # poi_id -> poi 详情，供 force 直取
    poi_index: dict[str, dict] = {}
    for v in cache.values():
        for p in v:
            if isinstance(p, dict) and p.get("id"):
                poi_index[p["id"]] = p

    rows = []
    n_api = 0
    for i, (_, e) in enumerate(ents.iterrows(), 1):
        name = e["title"]
        if name in FORCE and FORCE[name] in poi_index:
            p = poi_index[FORCE[name]]
            rows.append({
                "entity": name, "type": e["type"], "degree": int(e["degree"]),
                "poi_id": p["id"], "poi_name": p["name"], "poi_type": p["type"],
                "adname": p["adname"], "address": p["address"],
                "lng": p["lng"], "lat": p["lat"],
                "score": 1.0, "method": "force", "status": "ok",
                "note": "人工指定 poi_id",
            })
            continue
        if name in REJECT:
            rows.append({"entity": name, "type": e["type"], "degree": int(e["degree"]),
                         "poi_id": "", "score": 0.0, "method": "rejected",
                         "status": "rejected", "note": "人工判定不可对齐（泛称/外地/平台/菜名）"})
            continue
        if is_generic(name, e["type"]):
            rows.append({"entity": name, "type": e["type"], "degree": int(e["degree"]),
                         "poi_id": "", "score": 0.0, "method": "generic",
                         "status": "generic", "note": "类别词，非具体 POI"})
            continue

        query = RETRY.get(name, name)
        ckey = f"RETRY::{query}" if name in RETRY else name
        if ckey not in cache:
            cache[ckey] = amap(key, query)
            n_api += 1
            if n_api % 25 == 0:
                CACHE.write_text(json.dumps(cache, ensure_ascii=False), encoding="utf-8")
                print(f"  ..{i}/{len(ents)} api={n_api}")
            time.sleep(args.sleep)
        pois = cache[ckey]
        err = next((p["__error__"] for p in pois if "__error__" in p), None)
        if err:
            rows.append({"entity": name, "type": e["type"], "degree": int(e["degree"]),
                         "poi_id": "", "score": 0.0, "method": "error", "note": err})
            continue

        best, best_s, best_m = None, 0.0, ""
        skipped_type = 0
        for p in pois:
            if not type_ok(e["type"], p.get("type")):
                skipped_type += 1
                continue
            s, m = score(name, p)
            if s > best_s:
                best, best_s, best_m = p, s, m

        # 三档：ok(>=0.85 可直接用) / review(0.6-0.85 需人工扫一眼) / unmatched
        if best is None or best_s < 0.6:
            top = pois[0]["name"] if pois else ""
            if not pois:
                note = "本地无此 POI（疑外地实体）"
            elif skipped_type == len(pois):
                note = f"类型不符（top1={top}:{pois[0].get('type')}）"
            else:
                note = f"top1={top}"
            if name in RETRY:
                note = f"别名重搜失败: {note}"
            rows.append({"entity": name, "type": e["type"], "degree": int(e["degree"]),
                         "poi_id": "", "score": round(best_s, 2),
                         "method": "retry-failed" if name in RETRY else "unmatched",
                         "status": "unmatched", "note": note[:70]})
            continue
        rows.append({
            "entity": name, "type": e["type"], "degree": int(e["degree"]),
            "poi_id": best["id"], "poi_name": best["name"], "poi_type": best["type"],
            "adname": best["adname"], "address": best["address"],
            "lng": best["lng"], "lat": best["lat"],
            "score": round(best_s, 2), "method": best_m,
            "status": "ok" if (best_s >= 0.85 or name in ACCEPT or name in RETRY) else "review",
            "note": f"人工审核 accept" if name in ACCEPT else (f"别名 retry→{RETRY[name]}" if name in RETRY else ""),
        })

    CACHE.write_text(json.dumps(cache, ensure_ascii=False), encoding="utf-8")

    df = pd.DataFrame(rows)
    df.to_csv(ROOT / "poi_aliases.csv", index=False, encoding="utf-8-sig")
    df[df["method"].isin(["unmatched", "error"])].to_csv(
        ROOT / "poi_unmatched.csv", index=False, encoding="utf-8-sig"
    )

    ok = df[df["status"] == "ok"]
    rev = df[df["status"] == "review"]
    alias_map = {r["entity"]: r["poi_id"] for _, r in ok.iterrows()}
    (ROOT / "poi_alias_map.json").write_text(
        json.dumps(alias_map, ensure_ascii=False, indent=1), encoding="utf-8"
    )
    (ROOT / "poi_alias_map_review.json").write_text(
        json.dumps({r["entity"]: r["poi_id"] for _, r in rev.iterrows()},
                   ensure_ascii=False, indent=1),
        encoding="utf-8",
    )

    # ---- 统计 ----
    n_gen = int((df["status"] == "generic").sum())
    n_rej = int((df["status"] == "rejected").sum())
    denom = len(df) - n_gen - n_rej  # 剔除泛称与人工判死的实体后，真正"应该能对齐"的分母
    print("\n=== 对齐结果 ===")
    print(f"实体总数 {len(df)}")
    print(f"  可直接用 (ok)      {len(ok)}  （全量 {len(ok)/len(df):.1%} ｜ 可对齐分母 {len(ok)/denom:.1%}）")
    print(f"  待人工确认 (review) {len(rev)}")
    print(f"  未对齐             {int((df['status']=='unmatched').sum())}")
    print(f"  泛称类别词         {n_gen}")
    print(f"  人工判死 (rejected) {n_rej}")
    print(f"  —— 可对齐分母 {denom}（总数 - 泛称 - 判死）")
    print(df["method"].value_counts().to_string())

    both = pd.concat([ok, rev])
    print("\n=== 消歧收益：多个实体落到同一 POI ===")
    grp = both.groupby("poi_id")["entity"].apply(list)
    merged = grp[grp.map(len) > 1]
    print(f"共享同一 POI 的实体组数 {len(merged)}，涉及实体 {sum(len(v) for v in merged)} 个")
    for poi_id, names in list(merged.items())[:15]:
        pname = both[both["poi_id"] == poi_id]["poi_name"].iloc[0]
        print(f"  → {pname}: {' / '.join(names)}")

    print("\n=== 未对齐（需人工补别名）===")
    bad = df[df["status"] == "unmatched"]
    print(f"{len(bad)} 个，前 20：")
    for _, r in bad.head(20).iterrows():
        print(f"  {r['entity']} ({r['type']}, deg={r['degree']}) {r.get('note','')}")


if __name__ == "__main__":
    main()
