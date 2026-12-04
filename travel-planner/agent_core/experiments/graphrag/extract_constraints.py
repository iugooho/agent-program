"""从语料抽可执行的行程约束（开放时段/门票/预约/限流/限行/闭馆/最佳时段/警示），
按实体归属到 places.json 的地点台账。

不依赖 LLM：规则+正则定位约束句，句子归属用最长实体名匹配。
每条约束都带原句与出处文件，可人工核对。

用法： python extract_constraints.py
输出： constraints.json / constraints.csv / constraints_report.txt
"""

import csv
import json
import re
from collections import Counter, defaultdict
from pathlib import Path

BASE = Path(__file__).parent
CORPUS = BASE / "corpus"

# ---------- 地点索引 ----------
places = json.loads((BASE / "places.json").read_text(encoding="utf-8"))

# 非地点/泛称黑名单：来自上一轮 poi_not_poi 的人工分类 + 语料里明显不是 POI 的词
BLACKLIST_CATEGORIES = {"菜名/生活用品/住宿泛称", "自媒体/平台/公司", "泛称设施与景观", "外地地名"}
blacklist = set()
np_path = BASE / "poi_not_poi.csv"
if np_path.exists():
    for r in csv.DictReader(np_path.read_text(encoding="utf-8-sig").splitlines()):
        if r.get("category") in BLACKLIST_CATEGORIES:
            blacklist.add(r["entity"])
blacklist |= {
    "门票", "观光车", "自驾", "住宿", "暑假", "公交", "半自由行", "客栈", "民宿",
    "云南", "大理", "洱海", "古城", "古镇", "这边", "那边", "附近", "自驾游",
    "高铁站", "火车站", "汽车站", "客运站", "地铁站",
}

# 交通票价不是景点门票，抽 ticket 时按子句过滤
TRANSPORT_WORDS = ("高铁", "动车", "火车", "机票", "大巴", "巴士", "包车", "打车", "出租", "滴滴", "网约车")

NON_PLACE_TYPES = {"活动", "季节时段", "交通方式"}

alias2key = {}
# 高度数实体优先占位，避免「苍山」被「苍山门」抢走
for key, v in sorted(places.items(), key=lambda kv: -kv[1].get("degree", 0)):
    if v["type"] in NON_PLACE_TYPES:
        continue
    if v["name"] in blacklist:
        continue
    names = set(v.get("aliases") or []) | {v["name"]}
    if v.get("poi_name"):
        names.add(v["poi_name"])
    for n in names:
        n = (n or "").strip()
        if len(n) >= 2 and n not in blacklist:
            alias2key.setdefault(n, key)

# 长名优先，避免「大理」吃掉「大理古城-南门楼」
NAMES_SORTED = sorted(alias2key, key=len, reverse=True)
BY_HEAD = defaultdict(list)
for n in NAMES_SORTED:
    BY_HEAD[n[0]].append(n)

name2key = {v["name"]: k for k, v in places.items()}


# 中文无分词，最长匹配会踩坑：「苍山门票」会被当成「苍山门」+「票」。
# 名字后面紧跟上这些字，说明是被词组截断的伪匹配，拒绝。
BAD_FOLLOW = set("票价费口")

# 同一对象被抽成两个节点的手工合并（可审计）
MERGE_MAP = {
    "海舌公园": "海舌生态公园",
    "苍山景区": "苍山",
}


def find_places(sentence):
    """返回句中出现的实体名（最长优先、不相交、带后缀校验）。"""
    hits = []
    taken = [False] * len(sentence)
    for i, ch in enumerate(sentence):
        if taken[i]:
            continue
        for name in BY_HEAD.get(ch, ()):
            end = i + len(name)
            if not sentence.startswith(name, i) or any(taken[i:end]):
                continue
            if len(name) >= 3 and end < len(sentence) and sentence[end] in BAD_FOLLOW:
                continue  # 「苍山门」+「票」→ 伪匹配，回退到短名
            hits.append((i, name))
            for j in range(i, end):
                taken[j] = True
            break
    return [n for _, n in hits]


# ---------- 约束规则 ----------
RE_TIME_RANGE = re.compile(
    r"(\d{1,2})\s*[:：]\s*(\d{2})\s*(?:-|—|~|～|至|到|–)\s*(\d{1,2})\s*[:：]\s*(\d{2})"
)
RE_TIME_RANGE_CN = re.compile(r"(早上|上午|中午|下午|傍晚|晚上)\s*(\d{1,2})\s*点\s*(?:到|至|-|—|~)?\s*(早上|上午|中午|下午|傍晚|晚上)?\s*(\d{1,2})\s*点")
RE_PRICE = re.compile(r"(\d+(?:\.\d+)?)\s*元")
RE_DAYS = re.compile(r"提前\s*(\d+)\s*天")
RE_PEOPLE = re.compile(r"(\d+)\s*人")

KW = {
    "opening_hours": ("开放时间", "开放时段", "营业时间", "开馆", "闭馆", "售票时间", "全天开放", "24小时"),
    "reservation": ("预约", "预订", "实名", "需提前", "提前购票", "抢票"),
    "capacity_limit": ("限流", "限量", "每日接待", "最多接待", "停止售票", "约满", "售罄", "名额"),
    "ticket": ("门票", "票价", "收费", "索道票", "观光车", "船票", "缆车", "套票", "免票", "半价"),
    "vehicle_restriction": ("限行", "禁行", "禁止车辆", "不让车", "车辆不能", "车不能进", "停在外围", "停到外围",
                            "单行", "限速", "禁停", "无车位"),
    "closed_notice": ("暂停开放", "停止开放", "维修", "停业", "周一闭馆", "改造中"),
    "best_time": ("最佳", "建议", "避开", "人少", "人多", "排队", "旺季", "淡季", "日落", "日出"),
    "warning": ("注意", "警惕", "谨防", "小心", "宰客", "黑车", "黑收费", "强制消费", "推销"),
}

HARD = {"opening_hours", "reservation", "capacity_limit", "ticket", "transport_fare",
        "vehicle_restriction", "closed_notice"}

def price_items(sent, primary):
    """按子句抽票价：价格只属于它所在子句的主体。
    子句里出现别的实体（或「旁边/附近」）就丢弃，避免把博物馆联票算到三塔头上。"""
    items = []
    pos = 0
    for clause in re.split(r"([，,；;])", sent):
        if clause in ("，", ",", "；", ";"):
            pos += len(clause)
            continue
        start = pos
        pos += len(clause)
        if any(w in clause for w in TRANSPORT_WORDS):
            continue
        if any(w in clause for w in ("旁边", "隔壁", "对面", "附近", "另外")):
            continue
        ents = find_places(clause)
        owner = ents[0] if ents else None
        if owner is not None and owner != primary:
            continue
        for m in RE_PRICE.finditer(clause):
            try:
                p = float(m.group(1))
            except ValueError:
                continue
            if not (0 < p <= 2000):
                continue
            label = clause[:m.start()].strip()[-12:]
            items.append({"label": label, "price": p,
                          "_weak": owner is None, "_abs": start + m.start()})
    return items


def clause_of(sent, pos):
    """返回 pos 所在逗号/分号子句的 [start, end)。"""
    start = 0
    for m in re.finditer(r"[，,；;]", sent):
        if m.start() >= pos:
            return start, m.start()
        start = m.end()
    return start, len(sent)


def classify(sent, primary):
    fields = [f for f, kws in KW.items() if any(k in sent for k in kws)]
    if not fields:
        return []

    out = []
    if "opening_hours" in fields:
        m = RE_TIME_RANGE.search(sent)
        value = None
        if m:
            value = {"open": f"{int(m.group(1)):02d}:{m.group(2)}",
                     "close": f"{int(m.group(3)):02d}:{m.group(4)}"}
        elif "全天开放" in sent or "24小时" in sent:
            value = {"open": "00:00", "close": "24:00", "all_day": True}
        if value:
            # 时间只属于它所在子句的主体；子句里没实体就继承主句
            lo, hi = clause_of(sent, m.start() if m else 0)
            ents = find_places(sent[lo:hi])
            if not ents or ents[0] == primary:
                out.append(("opening_hours", value, sent))

    if "ticket" in fields:
        value = {}
        items = price_items(sent, primary)
        clean = [{k: v for k, v in i.items() if not k.startswith("_")} for i in items]
        if clean:
            value["items"] = clean
            if any(i["_weak"] for i in items):
                value["weak_attribution"] = True
        # 「免费」只认该子句自己的免费，不认隔壁景点免费
        if ("免费" in sent or "免票" in sent) and not any(
                w in sent for w in ("旁边", "隔壁", "对面", "附近")):
            value["free"] = True
        if value:
            out.append(("ticket", value, sent))

    if "reservation" in fields:
        days = RE_DAYS.search(sent)
        value = {"advance_days": int(days.group(1))} if days else {}
        if "游云南" in sent:
            value["channel"] = "游云南"
        if "官方平台" in sent:
            value["channel"] = "官方平台"
        out.append(("reservation", value, sent))

    if "capacity_limit" in fields:
        people = [int(x) for x in RE_PEOPLE.findall(sent) if 10 <= int(x) <= 200000]
        out.append(("capacity_limit", {"daily_cap": people[0] if people else None}, sent))

    if "vehicle_restriction" in fields:
        out.append(("vehicle_restriction", {}, sent))

    if "closed_notice" in fields:
        out.append(("closed_notice", {}, sent))

    if "best_time" in fields:
        tm = RE_TIME_RANGE_CN.search(sent)
        value = {"hint": f"{tm.group(1)}{tm.group(2)}点到{(tm.group(3) or '')}{tm.group(4)}点"} if tm else {}
        out.append(("best_time", value, sent))

    if "warning" in fields:
        out.append(("warning", {}, sent))

    return out


def split_sentences(text):
    parts = re.split(r"(?<=[。！？\n])", text)
    out = []
    for p in parts:
        p = p.strip()
        if not p:
            continue
        if len(p) > 200:
            out.extend([s.strip() for s in re.split(r"(?<=[，,；;])", p) if s.strip()])
        else:
            out.append(p)
    return out


records = []
seen = set()
stat = Counter()

for fp in sorted(CORPUS.glob("*.txt")):
    text = fp.read_text(encoding="utf-8")
    for idx, sent in enumerate(split_sentences(text)):
        if len(sent) < 9 or len(sent) > 240:
            continue
        hit_names = find_places(sent)
        if not hit_names:
            continue
        primary = hit_names[0]
        fields = classify(sent, primary)
        key = alias2key[primary]
        for _ in range(3):  # MERGE_MAP 按名字映射，允许链式
            nxt = MERGE_MAP.get(places[key]["name"])
            if not nxt or nxt not in name2key:
                break
            key = name2key[nxt]
        for field, value, ev in fields:
            if field == "ticket" and any(w in places[key]["name"] for w in ("站", "机场")):
                field = "transport_fare"  # 车站/机场的价格是交通费，不是门票
            dedup = (key, field, ev[:40])
            if dedup in seen:
                continue
            seen.add(dedup)
            records.append({
                "place_key": key,
                "place_name": places[key]["name"],
                "poi_id": places[key].get("poi_id"),
                "place_type": places[key]["type"],
                "field": field,
                "hard": field in HARD,
                "value": value,
                "evidence": ev,
                "also_mentions": [n for n in hit_names[1:] if n != primary],
                "source": f"corpus/{fp.name}",
                "source_sent_idx": idx,
            })
            stat[field] += 1

# ---------- 冲突检测：同地点同字段出现不同取值 ----------
def sig(field, value):
    if field == "ticket":
        return tuple(sorted(i["price"] for i in value.get("items", [])))
    if field == "opening_hours":
        return (value.get("open"), value.get("close"))
    if field == "reservation":
        return value.get("advance_days")
    if field == "capacity_limit":
        return value.get("daily_cap")
    return None


by_sig = defaultdict(set)
for r in records:
    s = sig(r["field"], r["value"])
    if s:
        by_sig[(r["place_key"], r["field"])].add(s)

conflicts = {k for k, v in by_sig.items() if len(v) > 1}

by_place = defaultdict(list)
for r in records:
    r["conflict"] = (r["place_key"], r["field"]) in conflicts
    by_place[r["place_key"]].append(r)

out = {}
for key, rows in by_place.items():
    v = places[key]
    out[key] = {
        "name": v["name"],
        "poi_id": v.get("poi_id"),
        "poi_name": v.get("poi_name"),
        "type": v["type"],
        "degree": v["degree"],
        "aliases": v.get("aliases"),
        "n_hard": sum(1 for r in rows if r["hard"]),
        "n_soft": sum(1 for r in rows if not r["hard"]),
        "constraints": sorted(
            [
                {
                    "field": r["field"],
                    "hard": r["hard"],
                    "value": r["value"],
                    "evidence": r["evidence"],
                    "also_mentions": r["also_mentions"],
                    "conflict": r["conflict"],
                    "source": r["source"],
                    "source_sent_idx": r["source_sent_idx"],
                }
                for r in rows
            ],
            key=lambda x: (not x["hard"], x["field"]),
        ),
    }

(BASE / "constraints.json").write_text(json.dumps(out, ensure_ascii=False, indent=2), encoding="utf-8")

with open(BASE / "constraints.csv", "w", encoding="utf-8-sig", newline="") as f:
    w = csv.writer(f)
    w.writerow(["place_name", "place_key", "poi_id", "type", "field", "hard", "conflict",
                "value", "evidence", "also_mentions", "source"])
    for r in sorted(records, key=lambda x: (not x["hard"], -len(x["evidence"]))):
        w.writerow([
            r["place_name"], r["place_key"], r["poi_id"] or "", r["place_type"],
            r["field"], "1" if r["hard"] else "0", "1" if r["conflict"] else "0",
            json.dumps(r["value"], ensure_ascii=False),
            r["evidence"], "|".join(r["also_mentions"]), r["source"],
        ])

# ---------- 报告 ----------
L = []
L.append(f"约束条数 {len(records)}，覆盖地点 {len(out)}")
n_hard = sum(1 for r in records if r["hard"])
L.append(f"硬约束 {n_hard} / 软建议 {len(records) - n_hard}")
L.append(f"可作硬约束的地点 {sum(1 for v in out.values() if v['n_hard'])}")
L.append("")
L.append("按字段：")
for k, n in stat.most_common():
    L.append(f"  {k:<20}{n:>5}  {'硬' if k in HARD else '软'}")
L.append("")
L.append(f"取值冲突（同地点同字段多说法）：{len(conflicts)} 处")
for k in sorted(conflicts)[:15]:
    L.append(f"  [{places[k[0]]['name']}] {k[1]} → {sorted(map(str, by_sig[k]))}")
L.append("")
L.append("硬约束最多的地点：")
for v in sorted(out.values(), key=lambda v: -v["n_hard"])[:15]:
    L.append(f"  {v['name']:<22} 硬{v['n_hard']:>3} 软{v['n_soft']:>3}")
L.append("")
L.append("结构化值样本：")
c = 0
for r in records:
    if r["field"] in ("ticket", "opening_hours", "reservation", "capacity_limit") and r["value"]:
        L.append(f"  [{r['place_name']}] {r['field']} {json.dumps(r['value'], ensure_ascii=False)}")
        L.append(f"      {r['evidence'][:110]}  ({r['source']})")
        c += 1
        if c >= 25:
            break

(BASE / "constraints_report.txt").write_text("\n".join(L), encoding="utf-8")
print("\n".join(L))
