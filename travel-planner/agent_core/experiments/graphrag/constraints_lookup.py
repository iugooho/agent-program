"""constraints.json 的读取接口，给 planner / QA 层直接调用。

用法：
    from constraints_lookup import lookup, hard_of
    lookup("崇圣寺三塔")        # 按名字或 poi_id 取该地点的全部约束
    hard_of("海舌生态公园")     # 只取硬约束（排程用）
"""

import json
from pathlib import Path

_PATH = Path(__file__).parent / "constraints.json"
_DATA = json.loads(_PATH.read_text(encoding="utf-8"))

_BY_NAME = {v["name"]: k for k, v in _DATA.items()}
_BY_POI = {v["poi_id"]: k for k, v in _DATA.items() if v.get("poi_id")}
_ALIAS = {}
for k, v in _DATA.items():
    for a in (v.get("aliases") or []):
        _ALIAS.setdefault(a, k)


def resolve(name_or_id):
    """名字/别名/poi_id → key，取不到返回 None。"""
    if not name_or_id:
        return None
    if name_or_id in _DATA:
        return name_or_id
    if name_or_id in _BY_POI:
        return _BY_POI[name_or_id]
    if name_or_id in _BY_NAME:
        return _BY_NAME[name_or_id]
    if name_or_id in _ALIAS:
        return _ALIAS[name_or_id]
    # 退一步：包含匹配，取最长的那个名字，避免「苍山」命中「苍山门」
    hits = [n for n in list(_BY_NAME) + list(_ALIAS) if n and n in name_or_id]
    if hits:
        longest = max(hits, key=len)
        return _ALIAS.get(longest) or _BY_NAME.get(longest)
    return None


def lookup(name_or_id):
    """返回 {name, poi_id, hard: [...], soft: [...], conflicts: bool}，无记录返回 None。"""
    k = resolve(name_or_id)
    if not k:
        return None
    v = _DATA[k]
    hard = [c for c in v["constraints"] if c["hard"]]
    soft = [c for c in v["constraints"] if not c["hard"]]
    return {
        "key": k,
        "name": v["name"],
        "poi_id": v["poi_id"],
        "hard": hard,
        "soft": soft,
        "conflicts": any(c["conflict"] for c in v["constraints"]),
    }


def hard_of(name_or_id):
    r = lookup(name_or_id)
    return r["hard"] if r else []


def opening_window(name_or_id):
    """返回 (open, close) 或 None；有多说法时返回第一个非全天值并附带 conflicts 标记。"""
    r = lookup(name_or_id)
    if not r:
        return None
    wins = [c["value"] for c in r["hard"] if c["field"] == "opening_hours" and c["value"]]
    if not wins:
        return None
    timed = [w for w in wins if not w.get("all_day")] or wins
    return timed[0]


def tickets(name_or_id):
    """返回该地点的票价条目列表（已标冲突）。"""
    r = lookup(name_or_id)
    if not r:
        return []
    return [{"value": c["value"], "evidence": c["evidence"], "conflict": c["conflict"]}
            for c in r["hard"] if c["field"] == "ticket"]


def requires_reservation(name_or_id):
    """是否需要预约，返回 advance_days（None 表示要预约但没写天数），不需要则 False。"""
    r = lookup(name_or_id)
    if not r:
        return False
    res = [c for c in r["hard"] if c["field"] == "reservation"
           and "无需预约" not in c["evidence"]]
    if not res:
        return False
    days = [c["value"].get("advance_days") for c in res if c["value"].get("advance_days")]
    return min(days) if days else None


def no_car(name_or_id):
    """是否车辆限行/需停外围。"""
    r = lookup(name_or_id)
    return bool(r and any(c["field"] == "vehicle_restriction" for c in r["hard"]))


if __name__ == "__main__":
    for n in ("崇圣寺三塔", "海舌生态公园", "双廊古镇", "龙龛码头", "不存在的景点"):
        r = lookup(n)
        if not r:
            print(f"{n}: 无记录")
            continue
        print(f"{n}: 硬 {len(r['hard'])} 软 {len(r['soft'])} 冲突 {r['conflicts']}")
        print("   开放:", opening_window(n))
        print("   预约:", requires_reservation(n), "| 限行:", no_car(n))
        print("   票价:", [t["value"] for t in tickets(n)][:3])
