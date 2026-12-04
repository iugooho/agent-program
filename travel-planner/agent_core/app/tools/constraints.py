"""离线语料抽出的地点约束，用来补高德 POI 缺的字段。

数据来自 `experiments/graphrag/extract_constraints.py`（17 篇大理攻略 → 311 条约束，
其中 158 条硬约束落在 44 个地点上），抽出后人工可核，每条带原句与出处。

只做两件事：
1. `enrich_poi`：高德没给 `open_time` / `booking` 时，用图谱补；
2. `notes_for`：把限行、限流、票价分歧这类"行程不可行"的原因转成排期提醒。

原则是**只补空、不覆盖**。高德给的是实时数据，图谱是离线快照，冲突时以高德为准，
图谱只在缺失处兜底。
"""

from __future__ import annotations

import json
from functools import lru_cache
from pathlib import Path
from typing import Any

_DATA_PATH = Path(__file__).resolve().parents[2] / "data" / "constraints" / "dali.json"
# 官方口径层：只收政府批复、景区官网、机场/运营方公告，每条带 source_url 与原文引文。
# 由 experiments/graphrag/official/extract_official.py 生成，引文校验不过的条目不会进来。
_OFFICIAL_PATH = Path(__file__).resolve().parents[2] / "data" / "constraints" / "dali_official.json"


@lru_cache(maxsize=1)
def _data() -> dict[str, dict[str, Any]]:
    try:
        return json.loads(_DATA_PATH.read_text(encoding="utf-8"))
    except Exception:  # noqa: BLE001 - 数据缺失时静默降级，不影响主流程
        return {}


@lru_cache(maxsize=1)
def _official() -> dict[str, Any]:
    try:
        return json.loads(_OFFICIAL_PATH.read_text(encoding="utf-8"))
    except Exception:  # noqa: BLE001
        return {}


# 索道/小交通不含在景区门票里，是预算最常漏的一块。按景区名挂到对应索道上。
CABLE_BY_AREA: dict[str, list[str]] = {
    "苍山": ["苍山感通索道", "苍山洗马潭索道"],
}


def _official_items(poi: dict[str, Any]) -> list[dict[str, Any]]:
    """按 target / aliases 精确匹配官方条目，只认名字完全对得上或互为包含。"""
    name = str(poi.get("name") or "").strip()
    if not name:
        return []
    out = []
    for it in _official().get("items") or []:
        names = [it.get("target") or ""] + list(it.get("aliases") or [])
        if any(n and (n == name or n in name) for n in names):
            out.append(it)
    return out


def _price_text(item: dict[str, Any]) -> str:
    value = item.get("value") or {}
    if item.get("field") == "cable_fare":
        bits = []
        if value.get("one_way"):
            bits.append(f"单程 {value['one_way']:g} 元")
        if value.get("round_trip"):
            bits.append(f"往返 {value['round_trip']:g} 元")
        if value.get("includes"):
            bits.append("含" + "、".join(value["includes"]))
        return "、".join(bits)
    if item.get("field") == "ticket":
        return "、".join(
            f"{i.get('label', '门票')} {i.get('price', 0):g} 元" for i in value.get("items") or []
        )
    return ""


def _official_price_notes(poi: dict[str, Any], limit: int = 2) -> list[str]:
    """官方价优先：有政府批复/官网挂牌价时，不再说"各来源不一，以官方为准"。"""
    notes: list[str] = []
    present = {it.get("source_id") for it in _official().get("items") or []}
    for it in _official_items(poi):
        if it.get("field") not in ("ticket", "cable_fare"):
            continue
        # 被新批复取代的旧口径不再重复报：同一页面上"100 往返"和"115 含地质公园"并存只会更乱
        if it.get("superseded_by") and it["superseded_by"] in present:
            continue
        text = _price_text(it)
        if not text:
            continue
        tail = ""
        if it.get("stale"):
            tail = "（官网历史挂牌价，以最新公示为准）"
        elif it.get("tier") == "gov":
            tail = f"（{it.get('issuer', '')}{it.get('publish', '')} 批复）"
        else:
            tail = f"（{it.get('issuer', '')}）"
        notes.append(f"官方价：{text}{tail}")
    # 景区名命中索道：苍山门票不含索道，这条比什么都重要
    name = str(poi.get("name") or "")
    for area, tunnels in CABLE_BY_AREA.items():
        if area not in name:
            continue
        for t in tunnels:
            if t in name:
                continue  # 本身就是这个索道，上面已经报过一次价
            for it in _official().get("items") or []:
                if it.get("target") == t and it.get("field") == "cable_fare":
                    text = _price_text(it)
                    if text and it.get("tier") == "gov":
                        notes.append(f"{t}另计：{text}（{it.get('issuer', '')}）")
    return notes[:limit]


def _index() -> tuple[dict[str, str], dict[str, str], dict[str, str]]:
    """返回 (poi_id→key, name→key, alias→key)。"""
    by_poi: dict[str, str] = {}
    by_name: dict[str, str] = {}
    by_alias: dict[str, str] = {}
    for key, v in _data().items():
        if v.get("poi_id"):
            by_poi[v["poi_id"]] = key
        if v.get("name"):
            by_name[v["name"]] = key
        for a in v.get("aliases") or []:
            by_alias.setdefault(a, key)
    return by_poi, by_name, by_alias


def _resolve(poi: dict[str, Any]) -> str | None:
    by_poi, by_name, by_alias = _index()
    pid = str(poi.get("id") or poi.get("poi_id") or "")
    if pid and pid in by_poi:
        return by_poi[pid]
    name = str(poi.get("name") or "").strip()
    if not name:
        return None
    if name in by_name:
        return by_name[name]
    if name in by_alias:
        return by_alias[name]
    # 退一步：包含匹配，取最长命中，避免「苍山」撞上「苍山门」
    hits = [n for n in list(by_name) + list(by_alias) if n and n in name]
    if not hits:
        return None
    longest = max(hits, key=len)
    return by_alias.get(longest) or by_name.get(longest)


def _hard(entry: dict[str, Any], field: str) -> list[dict[str, Any]]:
    return [c for c in entry.get("constraints") or [] if c["field"] == field and c["hard"]]


# 「预约」这个词在攻略里有三种完全不同的用法：真要预约、明确说不用预约、订酒店。
# 只认前一种，且要求证据足够强，否则宁可不填。
_STRONG_RESERVE = ("必须预约", "必须提前", "预约制", "需预约入园", "实名预约", "提前预约")
_WEAK_SKIP = ("无需预约", "不需预约", "免预约", "不用预约", "预订", "酒店", "民宿", "客栈")


def _reservations(entry: dict[str, Any]) -> list[dict[str, Any]]:
    out = []
    for c in _hard(entry, "reservation"):
        ev = c.get("evidence") or ""
        if any(w in ev for w in _WEAK_SKIP):
            continue
        if c["value"].get("advance_days") or any(w in ev for w in _STRONG_RESERVE):
            out.append(c)
    return out


def _window(entry: dict[str, Any]) -> str:
    """取一个保守的开放窗口：优先非全天，只有全天说法才返回「全天」。"""
    windows = [c["value"] for c in _hard(entry, "opening_hours") if c.get("value")]
    timed = [w for w in windows if w.get("open") and not w.get("all_day")]
    if timed:
        w = timed[0]
        return f"{w['open']}-{w['close']}"
    if windows:
        return "全天"
    return ""


def _booking(entry: dict[str, Any]) -> str:
    bits: list[str] = []
    res = _reservations(entry)
    days = [c["value"].get("advance_days") for c in res if c["value"].get("advance_days")]
    channel = next((c["value"].get("channel") for c in res if c["value"].get("channel")), "")
    if days:
        bits.append(f"需提前 {min(days)} 天" + (f"在{channel}预约" if channel else "预约"))
    elif res:
        bits.append("需提前预约" + (f"（{channel}）" if channel else ""))
    caps = [c["value"].get("daily_cap") for c in _hard(entry, "capacity_limit") if c["value"].get("daily_cap")]
    if caps:
        bits.append(f"每日限流约 {min(caps)} 人")
    return "，".join(bits)


def enrich_poi(poi: dict[str, Any]) -> dict[str, Any]:
    """补齐 pois 缺失的 open_time / booking。原地修改并返回同一个 dict。"""
    key = _resolve(poi)
    if not key:
        return poi
    entry = _data()[key]
    if not poi.get("open_time"):
        w = _window(entry)
        if w:
            poi["open_time"] = w
    if not poi.get("booking"):
        b = _booking(entry)
        if b:
            poi["booking"] = b
    return poi


def notes_for(poi: dict[str, Any]) -> list[str]:
    """把约束转成排期提醒，最多 3 条，宁可少说。返回空列表表示没有要提醒的。

    预约与限流已经通过 `enrich_poi` 落进 `booking`（行程单的「提示」行会展示），
    这里不重复；只留「提示行放不下、但影响行程可行性」的那几条。
    票价一类只要官方层有权威来源，就用官方价，不再输出"各来源不一"。
    """
    official = _official_price_notes(poi)

    key = _resolve(poi)
    if not key:
        return official
    entry = _data()[key]
    notes: list[str] = []

    if _hard(entry, "vehicle_restriction"):
        notes.append("该点内部车辆限行，自驾需停外围后步行进入")
    if _hard(entry, "closed_notice"):
        notes.append("有暂停开放记录，出发前核实公告")

    # 官方价已经说清了就不再用"各来源不一"占位
    if not official:
        tickets = [c for c in _hard(entry, "ticket") if not c["value"].get("weak_attribution")]
        if tickets and not poi.get("ticket"):
            prices: set[float] = set()
            for c in tickets:
                for item in c["value"].get("items") or []:
                    prices.add(item["price"])
            if len(prices) > 1 and max(prices) >= 2 * min(prices):
                lo, hi = min(prices), max(prices)
                notes.append(f"门票各来源不一（{lo:g}-{hi:g} 元），以官方为准")

    return (official + notes)[:3]


def checklist_items(poi: dict[str, Any]) -> list[str]:
    """行前预约清单条目。只给「必须提前办」的事，不含软建议。"""
    key = _resolve(poi)
    if not key:
        return []
    entry = _data()[key]
    name = entry["name"]
    out: list[str] = []
    res = _reservations(entry)
    days = [c["value"].get("advance_days") for c in res if c["value"].get("advance_days")]
    channel = next((c["value"].get("channel") for c in res if c["value"].get("channel")), "")
    if days:
        where = f"在{channel}" if channel else "（官方渠道）"
        out.append(f"「{name}」需提前 {min(days)} 天{where}预约")
    caps = [c["value"].get("daily_cap") for c in _hard(entry, "capacity_limit")
            if c["value"].get("daily_cap")]
    if caps:
        out.append(f"「{name}」每日限流约 {min(caps)} 人，旺季尽早锁位")
    return out


if __name__ == "__main__":
    for name in ("崇圣寺三塔", "双廊古镇", "海舌生态公园", "龙龛码头"):
        p = {"name": name, "id": ""}
        enrich_poi(p)
        print(f"{name}: open_time={p.get('open_time')!r} booking={p.get('booking')!r}")
        print("   notes:", notes_for(p))
