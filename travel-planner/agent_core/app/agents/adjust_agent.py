"""调整智能体：把「加一天丽江 / 不要购物 / 换近景区的酒店」解析成对需求与候选资源的修改。"""

from __future__ import annotations

import re
from typing import Any

from app import scope_guard
from app.agents.common import names_in_draft
from app.config import settings
from app.llm import LLMError, chat_json
from app.prompts import ADJUST_SYSTEM, adjust_prompt
from app.schemas import normalize_requirements
from app.tools.amap import AmapError, get_amap, normalize_poi
from app.tools.gather import collect_city_bundle
from app.utils.geo import haversine_km, parse_location

CN_NUM = {"一": 1, "二": 2, "两": 2, "三": 3, "四": 4, "五": 5}

# 「第 2 天改成沙溪古镇」这类按天点名的修改：模型经常只回一句"已更新偏好"，
# 结果重排后哪一天都没变。这里先用规则把"第几天 + 换成什么"抠出来，锁进需求，
# 由 planner 强制落到那一天，模型说什么都不影响这一条。
DAY_NUM = {"一": 1, "二": 2, "两": 2, "三": 3, "四": 4, "五": 5,
           "六": 6, "七": 7, "八": 8, "九": 9, "十": 10}
DAY_RE = re.compile(r"第\s*([一二两三四五六七八九十\d]{1,3})\s*天\s*([^，。；;]*)")
FOCUS_VERBS = ("调整成", "调整为", "改成", "改为", "换成", "换为", "变为", "去", "换", "改成去")
APPEND_WORDS = ("再加上", "加上", "加个", "增加", "再加", "补一个", "补上", "也去")
TARGET_STRIP = ("一日游", "半日游", "一天", "游玩", "游览", "逛逛", "看看", "玩", "游", "吧")


def _day_number(raw: str) -> int:
    text = str(raw or "").strip()
    if text.isdigit():
        return int(text)
    if text in DAY_NUM:
        return DAY_NUM[text]
    if text.startswith("十") and len(text) == 2 and text[1] in DAY_NUM:
        return 10 + DAY_NUM[text[1]]
    if len(text) == 2 and text[0] in DAY_NUM and text[1] == "十":
        return DAY_NUM[text[0]] * 10
    return 0


def _clean_target(text: str) -> str:
    """把「沙溪古镇一日游，其他保持不变」削成「沙溪古镇」。"""
    raw = str(text or "").strip()
    for cut in ("，", ",", "。", "；", ";", "其他", "别的", "剩下", "其余"):
        if cut in raw:
            raw = raw.split(cut)[0]
    raw = raw.strip(" 　:：、")
    # 反复削前缀动词，直到削不动（"再加上沙溪"要连削两层）
    stripped = True
    while stripped and raw:
        stripped = False
        for verb in sorted(FOCUS_VERBS + APPEND_WORDS, key=len, reverse=True):
            if raw.startswith(verb) and len(raw) > len(verb) + 1:
                raw = raw[len(verb):].strip(" 　:：、")
                stripped = True
                break
    for token in TARGET_STRIP:
        if raw.endswith(token) and len(raw) > len(token) + 1:
            raw = raw[: -len(token)]
    return raw.strip(" 　:：、")


def parse_day_focus(instruction: str) -> dict[str, Any] | None:
    """解析「第 N 天换成 X」。返回 {day, keyword, mode}，解析不出就 None。"""
    match = DAY_RE.search(str(instruction or ""))
    if not match:
        return None
    day = _day_number(match.group(1))
    if day <= 0:
        return None
    tail = match.group(2) or ""
    mode = "append" if any(word in tail for word in APPEND_WORDS) else "replace"

    keyword = ""
    for verb in FOCUS_VERBS:
        idx = tail.find(verb)
        if idx >= 0:
            keyword = _clean_target(tail[idx + len(verb):])
            break
    if not keyword:  # 「第二天 沙溪古镇」没有动词，整段当景点名
        keyword = _clean_target(tail)
    if len(keyword) < 2 or len(keyword) > 20:
        return None
    return {"day": day, "keyword": keyword, "mode": mode}


def _city_of_day(draft: dict[str, Any], day: int) -> str:
    for item in draft.get("days") or []:
        try:
            if int(item.get("day") or 0) == day:
                return str(item.get("city") or "")
        except (TypeError, ValueError):
            continue
    return ""


def _heuristic_ops(instruction: str, draft: dict[str, Any]) -> dict[str, Any]:
    ops: dict[str, Any] = {"requirements_patch": {}, "add_requests": [], "remove_pois": [], "new_destinations": []}

    # "顺便去趟成都吧"：模型不可用时也要认得出这是加一站。
    # 只认具体城市——说"去四川"时猜是哪座城市容易猜错，宁可不加
    if scope_guard.add_on(instruction):
        for name in scope_guard.places_in(instruction):
            if name not in settings.provinces and name not in ops["new_destinations"]:
                ops["new_destinations"].append(name)

    add_days = re.search(r"(?:加|增加|多住|多玩)\s*([一二两三四五\d])\s*天", instruction)
    if add_days:
        raw = add_days.group(1)
        ops["add_days"] = int(raw) if raw.isdigit() else CN_NUM.get(raw, 1)
    remove_days = re.search(r"(?:减|少|去掉)\s*([一二两三四五\d])\s*天", instruction)
    if remove_days:
        raw = remove_days.group(1)
        ops["remove_days"] = int(raw) if raw.isdigit() else CN_NUM.get(raw, 1)

    for name in names_in_draft(draft):
        if name and name in instruction:
            if any(word in instruction for word in ("删", "去掉", "不要", "换掉", "取消")):
                ops["remove_pois"].append(name)

    if any(w in instruction for w in ("不要购物", "不购物", "无购物")):
        ops["requirements_patch"]["taboos"] = ["不购物"]
    if "不吃辣" in instruction:
        ops["requirements_patch"]["dietary"] = ["不吃辣"]
    elif any(w in instruction for w in ("吃辣", "爱吃辣", "能吃辣", "无辣不欢", "重辣", "重口", "麻辣")):
        # "我想吃辣"：模型不可用时要能认出来，否则重排后餐厅还是原来那批不辣的
        ops["requirements_patch"]["dietary"] = ["吃辣"]
    elif "微辣" in instruction:
        ops["requirements_patch"]["dietary"] = ["微辣"]
    if "清淡" in instruction:
        ops["requirements_patch"]["dietary"] = ["清淡"]
    if any(w in instruction for w in ("轻松", "不累", "慢一点", "别太赶")):
        ops["requirements_patch"]["pace"] = "轻松"
    if any(w in instruction for w in ("紧凑", "多打卡")):
        ops["requirements_patch"]["pace"] = "紧凑"
    budget = re.search(r"预算\D{0,3}(\d+)", instruction)
    if budget:
        ops["requirements_patch"]["budget"] = float(budget.group(1))
    hotel = re.search(r"住(?:在|到)?(.{2,12}?)(?:附近|旁边|周边)", instruction)
    if hotel:
        ops["requirements_patch"]["hotel_preference"] = "近" + hotel.group(1)
    return ops


MAX_FOCUS_KM = 250.0  # 一日游能接受的最远单程（沙溪距大理古城约 120 km）

SPICY_WORDS = ("吃辣", "爱吃辣", "能吃辣", "无辣不欢", "重辣", "重口", "麻辣", "微辣")


def _supplement_foods(city_name: str, bundle: dict[str, Any], keywords: list[str], limit: int = 10) -> int:
    """按口味补搜餐厅塞进候选池。

    改口味时不会重新 gather，池子里还是原来那批本地菜，
    加分再高也挑不出辣的，所以得现搜一批川湘火锅进来。
    """
    if not bundle.get("foods") and not city_name:
        return 0
    amap = get_amap()
    geo = amap.city_center(city_name)
    if not geo:
        return 0
    foods = bundle.setdefault("foods", [])
    seen = {str(p.get("id")) for p in foods}
    added = 0
    for kw in keywords:
        try:
            raws = amap.text_search(kw, city=geo.get("adcode"), types="餐饮服务", offset=15)
        except AmapError:
            continue
        for raw in raws:
            poi = normalize_poi(raw, geo.get("city") or city_name)
            if not poi or str(poi.get("id")) in seen:
                continue
            foods.insert(0, poi)
            seen.add(str(poi.get("id")))
            added += 1
            if added >= limit:
                return added
    return added


def _search_new(city_name: str, keyword: str, kind: str) -> dict[str, Any] | None:
    amap = get_amap()
    geo = amap.city_center(city_name)
    if not geo:
        return None
    center = parse_location(
        f"{geo.get('lng')},{geo.get('lat')}" if geo.get("lng") and geo.get("lat") else ""
    )
    types = {"景点": "风景名胜", "酒店": "住宿服务", "餐厅": "餐饮服务"}.get(kind, "风景名胜")
    # 先按城市+分类精确搜；搜不到就放开分类、再放开 citylimit——
    # 「沙溪古镇」属剑川县，用大理市 adcode 加 citylimit 会直接查不到
    for type_filter, citylimit in ((types, True), ("", True), (types, False), ("", False)):
        try:
            raws = amap.text_search(
                keyword, city=geo.get("adcode"), types=type_filter, offset=10, citylimit=citylimit
            )
        except AmapError:
            raws = []
        for raw in raws:
            poi = normalize_poi(raw, geo.get("city") or city_name)
            if not poi:
                continue
            point = parse_location(poi.get("location"))
            if center and point and haversine_km(center, point) > MAX_FOCUS_KM:
                continue  # 放开 citylimit 后可能搜到外省同名地，用距离卡住
            poi["duration_min"] = 120 if kind == "景点" else None
            poi["highlights"] = "按用户要求新增，出发前核实开放与预约"
            return poi
    return None


def _ensure_in_bundle(research: dict[str, Any] | None, city_name: str, poi: dict[str, Any]) -> dict[str, Any]:
    """把新检索到的 POI 塞进该城市候选池，planner 只能排候选池里的点。"""
    data = research if isinstance(research, dict) else {}
    cities = data.setdefault("cities", [])
    short = city_name.replace("市", "")
    bundle = next(
        (c for c in cities if str(c.get("name", "")).replace("市", "") == short),
        None,
    )
    if bundle is None:
        from app.tools.gather import collect_city_bundle

        bundle = collect_city_bundle(city_name, [], {})
        bundle.setdefault("name", city_name)
        cities.append(bundle)
    attractions = bundle.setdefault("attractions", [])
    if not any(str(p.get("id")) == str(poi.get("id")) for p in attractions):
        attractions.insert(0, poi)
    return data


def run(state: dict[str, Any]) -> dict[str, Any]:
    instruction = str(state.get("query") or "").strip()
    req = dict(state.get("requirements") or {})
    draft = state.get("draft") or {}
    research = state.get("research") or None
    trace: list[str] = []

    ops: dict[str, Any] = {}
    degraded_reason = ""
    try:
        ops = chat_json(
            ADJUST_SYSTEM,
            adjust_prompt(instruction, req, names_in_draft(draft)),
            temperature=0.2,
            max_tokens=1200,
        )
        detail = []
        if ops.get("remove_pois"):
            detail.append(f"删除 {len(ops['remove_pois'])} 个景点")
        if ops.get("add_pois"):
            detail.append(f"新增 {len(ops['add_pois'])} 个景点")
        if ops.get("days") or ops.get("add_days"):
            detail.append(f"天数调整为 {ops.get('days') or ''}")
        summary = "、".join(detail) or str(ops.get("note") or "已更新偏好")
        trace.append(f"[adjust] 解析修改：{summary}")
    except (LLMError, ValueError) as exc:
        ops = _heuristic_ops(instruction, draft)
        degraded_reason = f"模型解析不可用，按规则解析修改意图：{exc}"
        trace.append(f"[adjust] {degraded_reason}")

    # ---------- 需求变更 ----------
    days_delta = int(ops.get("add_days") or 0) - int(ops.get("remove_days") or 0)
    if days_delta:
        req["days"] = max(1, int(req.get("days") or 1) + days_delta)
        req["nights"] = max(0, req["days"] - 1)

    patch = ops.get("requirements_patch") or {}
    if isinstance(patch, dict) and patch:
        merged = dict(req)
        merged.update({k: v for k, v in patch.items() if v not in (None, "", [])})
        req = normalize_requirements(merged, base=req)

    removed = [str(x) for x in (ops.get("remove_pois") or []) if str(x).strip()]
    if removed:
        excluded = list(req.get("_excluded") or [])
        excluded.extend(removed)
        req["_excluded"] = list(dict.fromkeys(excluded))

    # ---------- 口味变了就补一批对味的餐厅 ----------
    dietary_text = " ".join(str(x) for x in (req.get("dietary") or []))
    if research and any(word in dietary_text for word in SPICY_WORDS):
        for bundle in research.get("cities") or []:
            city_name = str(bundle.get("name") or "")
            if not city_name:
                continue
            added = _supplement_foods(city_name, bundle, ["川菜", "火锅", "湘菜"])
            if added:
                trace.append(f"[adjust] {city_name} 按口味补了 {added} 家辣味餐厅进候选池")

    # ---------- 新增目的地 ----------
    new_dests = [str(x) for x in (ops.get("new_destinations") or []) if str(x).strip()]
    if new_dests and research:
        existing = {c.get("name") for c in research.get("cities", [])}
        existing_short = {str(c.get("name", "")).replace("市", "") for c in research.get("cities", [])}
        for city in new_dests:
            if city in existing or city.replace("市", "") in existing_short:
                continue
            bundle = collect_city_bundle(city, [], req)
            research.setdefault("cities", []).append(bundle)
            req["destinations"].append(city)
            trace.append(f"[adjust] 新增目的地 {city}：景点 {len(bundle.get('attractions', []))} 个")
    if new_dests:
        req["destinations"] = list(dict.fromkeys(req.get("destinations") or []))

    # ---------- 删除 POI ----------
    if research and removed:
        for city in research.get("cities", []):
            for key in ("attractions", "hotels", "foods"):
                city[key] = [p for p in city.get(key, []) if p.get("name") not in removed]
        trace.append(f"[adjust] 已移除：{'、'.join(removed)}")

    # ---------- 新增 POI / 餐厅 / 酒店 ----------
    for item in ops.get("add_requests") or []:
        if not isinstance(item, dict):
            continue
        city_name = str(item.get("city") or "").strip()
        keyword = str(item.get("keyword") or "").strip()
        kind = str(item.get("kind") or "景点")
        if not keyword:
            continue
        poi = _search_new(city_name or (req.get("destinations") or [""])[0], keyword, kind)
        if not poi:
            trace.append(f"[adjust] ⚠ 未能检索到「{keyword}」，请在对话中换个说法")
            continue
        if not research:
            research = {"cities": []}
        bundle = next(
            (c for c in research.get("cities", []) if city_name and str(c.get("name", "")).replace("市", "") == city_name.replace("市", "")),
            None,
        )
        if bundle is None:
            bundle = collect_city_bundle(city_name or keyword, [keyword], req)
            research["cities"].append(bundle)
        key = {"景点": "attractions", "酒店": "hotels", "餐厅": "foods"}.get(kind, "attractions")
        bundle.setdefault(key, []).insert(0, poi)
        trace.append(f"[adjust] 新增{kind}：{poi.get('name')}（{poi.get('address') or '地址待核实'}）")

    # ---------- 按天点名：第 N 天换成某个地方 ----------
    focus = parse_day_focus(instruction)
    if focus:
        day_no = int(focus["day"])
        keyword = str(focus["keyword"])
        city_name = _city_of_day(draft, day_no) or str((req.get("destinations") or [""])[0] or "")
        poi = _search_new(city_name, keyword, "景点") if city_name else None
        if poi:
            research = _ensure_in_bundle(research, city_name, poi)
            req["_day_focus"] = {**(req.get("_day_focus") or {}), str(day_no): [poi["id"]]}
            req["_day_focus_mode"] = focus["mode"]
            req["_day_focus_names"] = {**(req.get("_day_focus_names") or {}), str(day_no): poi.get("name")}
            trace.append(
                f"[adjust] 第 {day_no} 天锁定「{poi.get('name')}」（{city_name}），"
                f"排程时强制落在这一天"
            )
        else:
            trace.append(f"[adjust] ⚠ 没检索到「{keyword}」，第 {day_no} 天先保持原样，换个说法再试")

    trace.append(
        f"[adjust] 更新后需求：{'、'.join(req.get('destinations') or [])} {req.get('days')}天"
        f"{req.get('nights')}晚 / {req.get('pace')} / 预算 {req.get('budget') or '未设'}"
    )
    return {
        "requirements": req,
        "research": research,
        "draft": None,
        "review": None,
        "revisions": 0,
        "adjust_done": True,
        "trace": trace,
        "degraded": bool(degraded_reason),
        "degraded_reason": degraded_reason,
    }
