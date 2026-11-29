"""调整智能体：把「加一天丽江 / 不要购物 / 换近景区的酒店」解析成对需求与候选资源的修改。"""

from __future__ import annotations

import re
from typing import Any

from app.agents.common import names_in_draft
from app.config import settings
from app.llm import LLMError, chat_json
from app.prompts import ADJUST_SYSTEM, adjust_prompt
from app.schemas import normalize_requirements
from app.tools.amap import AmapError, get_amap, normalize_poi
from app.tools.gather import collect_city_bundle

CN_NUM = {"一": 1, "二": 2, "两": 2, "三": 3, "四": 4, "五": 5}


def _heuristic_ops(instruction: str, draft: dict[str, Any]) -> dict[str, Any]:
    ops: dict[str, Any] = {"requirements_patch": {}, "add_requests": [], "remove_pois": [], "new_destinations": []}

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


def _search_new(city_name: str, keyword: str, kind: str) -> dict[str, Any] | None:
    amap = get_amap()
    geo = amap.city_center(city_name)
    if not geo:
        return None
    types = {"景点": "风景名胜", "酒店": "住宿服务", "餐厅": "餐饮服务"}.get(kind, "风景名胜")
    try:
        raws = amap.text_search(keyword, city=geo.get("adcode"), types=types, offset=10)
    except AmapError:
        return None
    for raw in raws:
        poi = normalize_poi(raw, geo.get("city") or city_name)
        if poi:
            poi["duration_min"] = 120 if kind == "景点" else None
            poi["highlights"] = "按用户要求新增，出发前核实开放与预约"
            return poi
    return None


def run(state: dict[str, Any]) -> dict[str, Any]:
    instruction = str(state.get("query") or "").strip()
    req = dict(state.get("requirements") or {})
    draft = state.get("draft") or {}
    research = state.get("research") or None
    trace: list[str] = []

    ops: dict[str, Any] = {}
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
        trace.append(f"[adjust] 模型解析失败，使用规则解析：{exc}")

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
    }
