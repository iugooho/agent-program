"""行程编排智能体：分配日程 → 调用模型排景点 → 落地成时间轴/预算/住宿。"""

from __future__ import annotations

import json
import math
from typing import Any

from app.config import settings
from app.llm import LLMError, chat_json
from app.prompts import PLANNER_SYSTEM, planner_prompt
from app.schemas import Itinerary, normalize_requirements, trip_dates
from app.tools import local_route
from app.tools.food import brand_of, choose_meals
from app.tools.hotel import choose_hotel
from app.tools.route import build_day_activities, day_intensity
from app.utils.geo import haversine_km, nearest_neighbor_order, parse_location
from app.utils.text import short_city as city_short


def _style(req: dict[str, Any]) -> dict[str, Any]:
    style = settings.styles.get(req.get("travel_type", "")) or settings.styles.get("_default") or {}
    return style


# ------------------------------------------------------------------ 日程框架
def allocate_days(req: dict[str, Any], research: dict[str, Any]) -> list[dict[str, Any]]:
    """按城市吸引力权重分配每天所在城市，返回 day_plan。"""
    cities = research.get("cities") or []
    days = max(1, int(req.get("days") or 1))
    n = len(cities)
    if n == 0:
        return []

    if n > days:
        cities = cities[:days]
        n = len(cities)

    if n == 1:
        counts = [days]
    else:
        base = [1] * n
        remaining = days - n
        weights = []
        for idx, c in enumerate(cities):
            w = max(3, len(c.get("attractions") or []))
            if idx == 0:
                w *= 0.6   # 首城通常是抵达日
            weights.append(w)
        counts = base
        for _ in range(max(0, remaining)):
            best_idx = max(
                range(n),
                key=lambda i: (weights[i] / counts[i], -i),
            )
            counts[best_idx] += 1

    origin = str(req.get("origin") or "")
    first_city = str((cities[0].get("name") if cities else "") or "")
    origin_short = origin.replace("市", "")
    first_short = first_city.replace("市", "")
    sequences: list[dict[str, Any]] = []
    dates = trip_dates(req.get("start_date", ""), days)
    idx = 0
    for ci, count in enumerate(counts):
        for k in range(count):
            if idx >= days:
                break
            sequences.append(
                {
                    "day": idx + 1,
                    "date": dates[idx],
                    "city": cities[ci]["name"],
                    "arrival": (ci > 0 and k == 0)
                    or (idx == 0 and bool(origin) and origin_short != first_short),
                    "departure": ci < n - 1 and k == count - 1,
                }
            )
            idx += 1
    return sequences


# ------------------------------------------------------------------ 候选资源
def build_candidates(req: dict[str, Any], research: dict[str, Any]) -> dict[str, Any]:
    style = _style(req)
    cities_payload: dict[str, Any] = {}
    for city in research.get("cities", []):
        center = city.get("center")
        scored = []
        for p in city.get("attractions", []):
            dist = haversine_km(center, p.get("location"))
            if dist > 70:  # 单日往返过远的景点不进入候选
                continue
            scored.append((p, dist))
        scored.sort(key=lambda item: item[0].get("score", 0), reverse=True)

        attrs = []
        for p, dist in scored[:12]:
            attrs.append(
                {
                    "id": p.get("id"),
                    "name": p.get("name"),
                    "rating": p.get("rating"),
                    "ticket": p.get("ticket"),
                    "duration_min": p.get("duration_min"),
                    "type": city_short(str(p.get("type", "")).split(";")[-1]),
                    "area": p.get("address") or p.get("business_area"),
                    "highlights": p.get("highlights", ""),
                    "dist_center_km": round(dist, 1),
                }
            )
        hotels = []
        for h in city.get("hotels", [])[:5]:
            hotels.append(
                {
                    "id": h.get("id"),
                    "name": h.get("name"),
                    "price": h.get("nightly_price") or h.get("cost"),
                    "rating": h.get("rating"),
                    "area": h.get("address") or h.get("business_area"),
                    "matched": h.get("matched", []),
                }
            )
        foods = []
        for f in city.get("foods", [])[:8]:
            foods.append(
                {
                    "id": f.get("id"),
                    "name": f.get("name"),
                    "cost": f.get("cost"),
                    "rating": f.get("rating"),
                    "tags": f.get("local_tags", []),
                    "area": f.get("address") or f.get("business_area"),
                }
            )
        cities_payload[city["name"]] = {"attractions": attrs, "hotels": hotels, "foods": foods}

    return {
        "cities": cities_payload,
        "style": {
            "travel_type": req.get("travel_type"),
            "pace": req.get("pace"),
            "pois_per_day": style.get("pois_per_day", 4),
            "hotel_band": style.get("hotel_band"),
            "hotel_words": style.get("hotel_words"),
            "tone": style.get("tone"),
        },
        "constraints": {
            "budget": req.get("budget"),
            "people": req.get("people"),
            "dietary": req.get("dietary"),
            "taboos": req.get("taboos"),
            "hotel_preference": req.get("hotel_preference"),
        },
    }


# ------------------------------------------------------------------ 调用模型
def call_planner(
    req: dict[str, Any],
    candidates: dict[str, Any],
    day_plan: list[dict[str, Any]],
    feedback: list[dict[str, Any]] | None = None,
    previous: dict[str, Any] | None = None,
) -> dict[str, Any] | None:
    try:
        data = chat_json(
            PLANNER_SYSTEM,
            planner_prompt(req, candidates, day_plan, feedback, previous),
            temperature=0.35,
            max_tokens=3200,
        )
        return data
    except (LLMError, ValueError):
        return None


def fallback_assignment(
    req: dict[str, Any], research: dict[str, Any], day_plan: list[dict[str, Any]]
) -> dict[str, Any]:
    """模型失败时的确定性排程：高分景点均分到每天。"""
    style = _style(req)
    per_day = int(style.get("pois_per_day", 4))
    used: set[str] = set()
    by_name = {c["name"]: c for c in research.get("cities", [])}
    days: list[dict[str, Any]] = []

    for frame in day_plan:
        city = by_name.get(frame["city"]) or {}
        center = city.get("center")
        attrs = [p for p in city.get("attractions", []) if p.get("id") not in used]
        attrs.sort(key=lambda p: p.get("score", 0), reverse=True)

        # 优先市中心 45 km 内，避免把远郊景区塞进市区一日游
        near = [p for p in attrs if haversine_km(center, p.get("location")) <= 45]
        pool = near if len(near) >= 2 else attrs
        picks = pool[: max(1, per_day - 1)]
        used.update(p.get("id", "") for p in picks)

        morning = picks[:1]
        afternoon = picks[1:3]
        evening = []
        spare = [p for p in attrs if p.get("id") not in used][:2]
        for p in spare:
            text = str(p.get("name", "")) + str(p.get("type", ""))
            prev = (afternoon or morning or [{}])[-1].get("location")
            if any(k in text for k in ("古城", "古镇", "街", "夜市", "江", "湖", "塔")) and haversine_km(
                prev, p.get("location")
            ) <= 10:
                evening.append(p)
                used.add(p["id"])
                break

        theme = "城市漫步"
        if picks:
            theme = f"{city_short(frame['city'])}经典：{picks[0].get('name', '')}"
            if len(picks) > 1:
                theme += f" + {picks[1].get('name', '')}"
        foods = city.get("foods", [])[:4]
        days.append(
            {
                "day": frame["day"],
                "city": frame["city"],
                "theme": theme,
                "morning": [p["id"] for p in morning],
                "afternoon": [p["id"] for p in afternoon],
                "evening": [p["id"] for p in evening],
                "lunch": foods[0].get("id") if foods else "",
                "dinner": foods[1].get("id") if len(foods) > 1 else (foods[0].get("id") if foods else ""),
                "hotel": (city.get("hotels") or [{}])[0].get("id", ""),
                "tips": "按体力调整节奏，累就砍掉一个点。",
            }
        )
    title_cities = "、".join(city_short(c) for c in req.get("destinations", []))
    return {
        "title": f"{title_cities} {req.get('days')}天{req.get('nights')}晚 · 自动排程",
        "summary": "系统按高分景点与就近原则自动排布，节奏可在对话中继续调整。",
        "days": days,
    }


# ------------------------------------------------------------------ 落地成行程
def materialize(
    req: dict[str, Any],
    research: dict[str, Any],
    assignment: dict[str, Any],
    day_plan: list[dict[str, Any]],
) -> dict[str, Any]:
    style = _style(req)
    people = int(req.get("people") or 2)
    pace = req.get("pace") or "适中"
    travel_type = req.get("travel_type") or "自由行"
    rooms = max(1, math.ceil(people / 2))
    nights_total = int(req.get("nights") or max(0, int(req.get("days") or 1) - 1))

    city_by_name = {c["name"]: c for c in research.get("cities", [])}
    attr_map = {p["id"]: p for c in research.get("cities", []) for p in c.get("attractions", [])}
    hotel_map = {h["id"]: h for c in research.get("cities", []) for h in c.get("hotels", [])}
    food_map = {f["id"]: f for c in research.get("cities", []) for f in c.get("foods", [])}

    assignment_days = assignment.get("days") or []
    used_attrs: set[str] = set()
    used_foods: set[str] = set()
    city_hotel: dict[str, dict[str, Any]] = {}
    days_out: list[dict[str, Any]] = []
    cost = {"tickets": 0.0, "meals": 0.0, "hotel": 0.0, "local_transport": 0.0}
    route_notes: list[str] = []

    for idx, frame in enumerate(day_plan):
        day_no = int(frame["day"])
        city_name = frame["city"]
        city = city_by_name.get(city_name)
        if not city:
            continue
        a_day = _find_assignment_day(assignment_days, day_no, city_name)

        # -------- 景点 --------
        groups: dict[str, list[dict[str, Any]]] = {}
        for period, key in (("上午", "morning"), ("下午", "afternoon"), ("晚上", "evening")):
            pois: list[dict[str, Any]] = []
            for pid in (a_day.get(key) or []):
                poi = attr_map.get(str(pid))
                if not poi:
                    continue
                if poi["id"] in used_attrs:
                    continue
                pois.append(poi)
                used_attrs.add(poi["id"])
            groups[period] = pois

        # 当天无有效景点 → 用高分候选补足
        if not any(groups.values()):
            spare = [p for p in city.get("attractions", []) if p["id"] not in used_attrs]
            spare.sort(key=lambda p: p.get("score", 0), reverse=True)
            fill = spare[: max(1, int(style.get("pois_per_day", 4)))]
            used_attrs.update(p["id"] for p in fill)
            groups["上午"] = fill[:1]
            groups["下午"] = fill[1:3]
            groups["晚上"] = fill[3:]

        # -------- 住宿 --------
        hotel_obj: dict[str, Any] | None = None
        is_last_day = idx == len(day_plan) - 1
        if idx < nights_total:
            hotel_obj = _resolve_hotel(
                req, city, a_day.get("hotel"), hotel_map, city_hotel, groups
            )

        hotel_point = parse_location((hotel_obj or {}).get("location"))

        # 剔除同日距离过远的景点，避免"市区 + 70km 外景区"硬塞一天
        groups = _prune_far_groups(groups, city, hotel_point)

        # 按节奏控量：轻松每天 2 个、适中 3 个、紧凑 4 个；抵达日清空上午
        pace_cap = {"轻松": 2, "适中": 3, "紧凑": 4}.get(pace, 4)
        day_cap = min(pace_cap, int(style.get("pois_per_day") or 4))
        if is_last_day:
            # 返程日：只排市区内轻活动，远郊景区（雪山/机场方向）不排，避免赶不上航班
            groups["晚上"] = []
            day_cap = min(day_cap, 2)
            anchor = parse_location(city.get("center"))
            for key in ("上午", "下午", "晚上"):
                groups[key] = [
                    p
                    for p in (groups.get(key) or [])
                    if haversine_km(anchor, parse_location(p.get("location"))) <= 25
                ]
        if frame.get("arrival"):
            groups["上午"] = []
            groups["晚上"] = []  # 抵达日晚上只吃饭休整，不再排景点
            day_cap = min(day_cap, 2)
        for key in ("晚上", "下午", "上午"):
            while sum(len(groups.get(k) or []) for k in ("上午", "下午", "晚上")) > day_cap and groups.get(key):
                groups[key].pop()

        # 同一地点多个 POI（如"滇池"与"海埂公园"同址）只留一个
        groups = _dedupe_close(groups)
        if not any(groups.values()):
            limit_km = 20 if is_last_day else 45
            spare = [
                p
                for p in city.get("attractions", [])
                if p["id"] not in used_attrs
                and haversine_km(parse_location(city.get("center")), p.get("location")) <= limit_km
            ]
            spare.sort(key=lambda p: p.get("score", 0), reverse=True)
            fill = spare[:2]
            used_attrs.update(p["id"] for p in fill)
            if frame.get("arrival"):
                groups["上午"], groups["下午"], groups["晚上"] = [], fill[:2], []
            else:
                groups["上午"], groups["下午"], groups["晚上"] = fill[:1], fill[1:], []

        # 非抵达/非返程日若砍得太空（不足 2 个），就近补 1 个，保持"半天有事做"
        if not frame.get("arrival") and not is_last_day:
            count_now = sum(len(groups.get(k) or []) for k in ("上午", "下午", "晚上"))
            if count_now < min(2, day_cap):
                anchor = hotel_point or parse_location(city.get("center"))
                extra = [
                    p
                    for p in city.get("attractions", [])
                    if p["id"] not in used_attrs
                    and anchor
                    and haversine_km(anchor, p.get("location")) <= 25
                ]
                extra.sort(key=lambda p: p.get("score", 0), reverse=True)
                for p in extra[: day_cap - count_now]:
                    groups["下午"].append(p)
                    used_attrs.add(p["id"])
                groups = _dedupe_close(groups)

        # 组内就近排序：上午从酒店出发，下午/晚上承接上一站
        ordered_groups: dict[str, list[dict[str, Any]]] = {}
        start = hotel_point or parse_location((groups.get("上午") or [{}])[0].get("location"))
        for period in ("上午", "下午", "晚上"):
            pois = groups.get(period) or []
            if pois:
                pois = nearest_neighbor_order(pois, start)
                start = pois[-1].get("location") or start
            ordered_groups[period] = pois

        # 市内交通：对 2~12 km 的段用高德路径 2.0 实测（按天限流，失败自动退回估算）
        ordered_points: list[Any] = [hotel_point]
        for period in ("上午", "下午", "晚上"):
            ordered_points.extend(p.get("location") for p in ordered_groups[period])
        try:
            route_notes.extend(local_route.prime_local_legs(ordered_points, city_name, people))
        except Exception:  # noqa: BLE001 - 实测失败不影响排程
            pass

        activities, local_cost = build_day_activities(
            {
                "morning": ordered_groups["上午"],
                "afternoon": ordered_groups["下午"],
                "evening": ordered_groups["晚上"],
            },
            hotel_point,
            pace,
            people,
            travel_type,
        )

        # -------- 餐饮 --------
        meals = _build_meals(req, city, a_day, food_map, ordered_groups, hotel_point, used_foods, people)
        if is_last_day and len(meals) > 1:
            # 返程日不排市区晚餐，改成机场/车站按航班时间解决
            last = dict(meals[-1])
            last.update(
                {
                    "name": "机场/车站简餐（就近解决）",
                    "address": "",
                    "avg_cost": float((last.get("avg_cost") or 60) * min(1.0, 0.8)),
                    "time": "按返程班次时间",
                    "why": "返程日按航班/车次时间在机场或车站用餐，不在市区硬排餐厅",
                }
            )
            meals[-1] = last
        meal_cost = sum(m["avg_cost"] for m in meals)

        # -------- 天气 --------
        weather_text = _weather_text(city, frame["date"])

        # -------- 费用 --------
        ticket_cost = sum(a.get("cost", 0) for a in activities)
        hotel_cost = float((hotel_obj or {}).get("price") or 0) * rooms if hotel_obj else 0.0
        day_cost = ticket_cost + meal_cost + hotel_cost + local_cost

        cost["tickets"] += ticket_cost
        cost["meals"] += meal_cost
        cost["hotel"] += hotel_cost
        cost["local_transport"] += local_cost

        notes = []
        tip = _safe_tip(a_day.get("tips"), groups, city)
        if tip:
            notes.append(tip)
        if frame.get("arrival"):
            notes.append("抵达日：按实际航班/车次时间前往酒店（机场到市区约 1 小时），下午行程从 14:00 后开始。")
        if frame.get("departure"):
            notes.append("次日转场，提前确认车次/航班，避免晚点影响后续安排。")
        if is_last_day:
            notes.append("返程日，留足去机场/车站的时间（国内航班建议提前 2 小时到）。")

        days_out.append(
            {
                "day": day_no,
                "date": frame["date"],
                "city": city_name,
                "theme": _theme_from_groups(city_name, ordered_groups),
                "weather": weather_text,
                "intensity": day_intensity(activities, sum(
                    (a.get("duration_min") or 0) for a in activities
                ) / 90),
                "activities": activities,
                "meals": meals,
                "hotel": hotel_obj,
                "notes": " ".join(notes),
                "day_cost": round(day_cost, 0),
            }
        )

    # -------- 大交通 --------
    long_transport, long_cost = _long_transport(req, research, people)

    # -------- 预算 --------
    subtotal = sum(cost.values()) + long_cost
    buffer_cost = round(subtotal * 0.08, -1)
    budget_breakdown = {
        "大交通": round(long_cost, 0),
        "住宿": round(cost["hotel"], 0),
        "门票/体验": round(cost["tickets"], 0),
        "餐饮": round(cost["meals"], 0),
        "当地交通": round(cost["local_transport"], 0),
        "机动/购物预留": buffer_cost,
    }
    total = round(sum(budget_breakdown.values()), 0)
    user_budget = req.get("budget")
    over = bool(user_budget) and total > float(user_budget) * 1.05

    data = {
        "title": str(assignment.get("title") or f"{'、'.join(req.get('destinations', []))} {req.get('days')}天{req.get('nights')}晚"),
        "summary": str(
            assignment.get("summary")
            or f"{req.get('origin')}出发，{'、'.join(req.get('destinations', []))} {req.get('days')}天{req.get('nights')}晚，{req.get('travel_type')}风格，{req.get('pace')}节奏。"
        ),
        "requirements": req,
        "days": days_out,
        "long_transport": long_transport,
        "local_transport": [
            {"day": d["day"], "city": d["city"], "summary": "市内以打车/步行为主，费用已计入预算"}
            for d in days_out
        ],
        "budget": budget_breakdown,
        "total_cost": total,
        "per_person": round(total / max(1, people), 0),
        "budget_fit": {
            "user_budget": user_budget,
            "total": total,
            "over": over,
            "gap": round(total - float(user_budget), 0) if user_budget else None,
        },
        "tips": [],
        "packing": [],
        "pitfalls": [],
        "booking_checklist": [],
        "emergency": _emergency(research),
        "sources": [
            "高德地图开放平台：景点/住宿/餐饮 POI、天气、路径规划",
            "DeepSeek：需求解析、行程编排、质检与锦囊",
            (
                "极速数据：火车票实时车次、余票与票价（12306 数据源）"
                if settings.has_train_api
                else "火车票：按里程与车次时刻估算"
            ),
            "飞猪 AI API：大交通实时班次（未配置网关时为价格估算）",
        ],
        "assumptions": _assumptions(req, research, over),
        "_assignment": assignment,
        "_day_plan": day_plan,
        "_route_trace": route_notes,
    }

    # 供渲染使用的附加字段
    data["destination_names"] = [c.get("name") for c in research.get("cities", [])]
    data["data_quality"] = {
        "attractions": len(attr_map),
        "with_ticket": sum(1 for p in attr_map.values() if p.get("ticket") not in (None, "")),
        "with_open_time": sum(1 for p in attr_map.values() if p.get("open_time")),
        "source": research.get("source_note", ""),
    }
    try:
        validated = Itinerary.model_validate(data).model_dump()
        validated["_assignment"] = data["_assignment"]
        validated["_day_plan"] = data["_day_plan"]
        validated["_route_trace"] = data.get("_route_trace") or []
        validated["per_person"] = data["per_person"]
        validated["budget_fit"] = data["budget_fit"]
        validated["destination_names"] = data["destination_names"]
        validated["data_quality"] = data["data_quality"]
        return validated
    except Exception:
        return data


def _find_assignment_day(a_days: list[dict[str, Any]], day_no: int, city: str) -> dict[str, Any]:
    for item in a_days:
        if not isinstance(item, dict):
            continue
        try:
            if int(item.get("day") or 0) == day_no:
                return item
        except Exception:
            continue
    # 按顺序兜底
    for item in a_days:
        if isinstance(item, dict) and city_short(str(item.get("city", ""))) == city_short(city):
            return item
    return {}


def _resolve_hotel(
    req: dict[str, Any],
    city: dict[str, Any],
    hotel_id: str | None,
    hotel_map: dict[str, dict[str, Any]],
    cache: dict[str, dict[str, Any]],
    groups: dict[str, list[dict[str, Any]]],
) -> dict[str, Any] | None:
    city_name = city.get("name", "")
    if city_name in cache:
        return cache[city_name]

    candidate = hotel_map.get(str(hotel_id)) if hotel_id else None
    if candidate and candidate.get("city") in (city_name, ""):
        picked = dict(candidate)
    else:
        anchor = parse_location((groups.get("上午") or [{}])[0].get("location"))
        picked = choose_hotel(city.get("hotels") or [], anchor, req)

    if not picked:
        band = _style(req).get("hotel_band") or [300, 600]
        picked = {
            "name": f"{city_name}市区舒适型酒店（待选）",
            "address": "入住前按预算与位置二次确认",
            "price": (band[0] + band[1]) / 2,
            "rating": None,
            "id": "",
            "reason": "高德未返回可用住宿，先给出预算带内的占位建议",
        }

    picked["nightly_price"] = float(picked.get("nightly_price") or picked.get("cost") or picked.get("price") or 0)
    picked["price"] = picked["nightly_price"]
    rooms = max(1, math.ceil(int(req.get("people") or 2) / 2))
    stay = {
        "name": picked.get("name", ""),
        "city": city_name,
        "address": picked.get("address", ""),
        "price": picked["nightly_price"],
        "rating": picked.get("rating"),
        "rooms": rooms,
        "nights": 1,
        "reason": picked.get("reason") or "位置与评分综合最优",
        "poi_id": picked.get("id", ""),
        "checkin": "14:00 后 / 退房 12:00 前",
        "location": picked.get("location"),
    }
    cache[city_name] = stay
    return stay


def _build_meals(
    req: dict[str, Any],
    city: dict[str, Any],
    a_day: dict[str, Any],
    food_map: dict[str, dict[str, Any]],
    groups: dict[str, list[dict[str, Any]]],
    hotel_point: tuple[float, float] | None,
    used: set[str],
    people: int,
) -> list[dict[str, Any]]:
    morning = groups.get("上午") or []
    afternoon = groups.get("下午") or []
    evening = groups.get("晚上") or []

    def point_of(poi_list: list[dict[str, Any]]) -> tuple[float, float] | None:
        if not poi_list:
            return None
        return parse_location(poi_list[-1].get("location"))

    lunch_anchor = point_of(morning) or hotel_point
    dinner_anchor = point_of(evening) or point_of(afternoon) or point_of(morning) or hotel_point

    budget_range = _style(req).get("meal_budget") or [60, 110]
    max_avg = float(budget_range[1] or 110) * 1.5
    affordable = [f for f in (city.get("foods") or []) if float(f.get("cost") or 0) <= max_avg]
    food_pool = affordable if len(affordable) >= 4 else (city.get("foods") or [])

    picked: list[dict[str, Any] | None] = [None, None]
    for idx, (slot, key, anchor_pt) in enumerate(
        (("午餐", "lunch", lunch_anchor), ("晚餐", "dinner", dinner_anchor))
    ):
        fid = str(a_day.get(key) or "")
        food = food_map.get(fid)
        if not food or brand_of(food.get("name", "")) in used:
            continue
        if float(food.get("cost") or 0) > max_avg:
            continue  # 模型挑了明显超餐标的餐厅，交给就近平价逻辑
        loc = parse_location(food.get("location"))
        if anchor_pt and (not loc or haversine_km(loc, anchor_pt) > 6):
            continue  # 坐标缺失或离当天动线太远（可能隔湖），交给就近逻辑重选
        picked[idx] = food
        used.add(brand_of(food["name"]))

    for idx, (slot, anchor_pt) in enumerate((("午餐", lunch_anchor), ("晚餐", dinner_anchor))):
        if picked[idx] is not None:
            continue
        extras = choose_meals(food_pool, anchor_pt, req, used_names=used)
        if extras:
            loc = parse_location(extras[0].get("location"))
            if not loc or not anchor_pt or haversine_km(loc, anchor_pt) <= 6:
                picked[idx] = extras[0]
                used.add(brand_of(extras[0]["name"]))

    meals: list[dict[str, Any]] = []
    default_cost = _style(req).get("meal_budget") or [60, 110]
    for idx, (slot, time_text, anchor_pt) in enumerate(
        (("午餐", "12:00-13:00", lunch_anchor), ("晚餐", "18:30-19:30", dinner_anchor))
    ):
        food = picked[idx]
        loc = parse_location((food or {}).get("location"))
        km = haversine_km(loc, anchor_pt) if loc and anchor_pt else 0.0
        too_far = km > 15
        if too_far:
            food = None  # 附近没有合适餐厅，不硬推荐 20 km 外的店
        avg = float((food or {}).get("cost") or (default_cost[0] if food is None else sum(default_cost) / 2))
        if food:
            why = "按当天动线就近选择，避免绕路" if km <= 6 else f"距当前景点约 {km:.1f} km，建议打车前往"
            name = food.get("name") or ""
        else:
            why = "周边餐厅稀少或距离过远，建议在景区/车站附近简餐，或自备干粮"
            name = "景区/途中简餐（就近解决）" if idx == 0 else "酒店/古城周边简餐（就近解决）"
        meals.append(
            {
                "slot": slot,
                "time": time_text,
                "name": name,
                "address": (food or {}).get("address", ""),
                "avg_cost": round(avg * people, 0),
                "unit_cost": round(avg, 0),
                "why": why,
                "poi_id": (food or {}).get("id", ""),
            }
        )
    return meals


def _weather_text(city: dict[str, Any], date_str: str) -> str:
    casts = (city.get("weather") or {}).get("casts") or []
    for cast in casts:
        if str(cast.get("date")) == str(date_str):
            return (
                f"{cast.get('day_weather', '')} {cast.get('day_temp', '')}~{cast.get('night_temp', '')}°C，"
                f"{cast.get('day_wind', '')}{cast.get('day_power', '')}"
            ).strip("，")
    note = (city.get("weather") or {}).get("note") or city.get("weather_note") or ""
    if note:
        return f"气候参考：{note}"
    if casts:
        first = casts[0]
        return f"{first.get('day_weather', '')} {first.get('day_temp', '')}°C（预报仅覆盖近 4 天，此为参考）"
    return "天气预报未获取，出发前再查一次"


def _long_transport(req: dict[str, Any], research: dict[str, Any], people: int) -> tuple[list[dict[str, Any]], float]:
    lt = research.get("long_transport") or {}
    items: list[dict[str, Any]] = []
    cost = 0.0

    out = lt.get("recommended")
    first_city = (research.get("cities") or [{}])[0].get("name", "")
    last_city = (research.get("cities") or [{}])[-1].get("name", "")
    if out:
        price = float(out.get("price_center") or 0) * people
        cost += price
        items.append(
            {
                "leg": f"{req.get('origin')} → {lt.get('destination') or first_city}",
                "mode": out.get("mode", ""),
                "detail": out.get("duration_text", ""),
                "duration_min": out.get("duration_min"),
                "train": out.get("train") or {},
                "price": f"约 ¥{price:.0f}（{people} 人）",
                "note": out.get("notes", ""),
            }
        )

    back = lt.get("return")
    if back:
        price = float(back.get("price_center") or 0) * people
        cost += price
        items.append(
            {
                "leg": f"{last_city} → {req.get('origin')}",
                "mode": back.get("mode", ""),
                "detail": back.get("duration_text", ""),
                "duration_min": back.get("duration_min"),
                "train": back.get("train") or {},
                "price": f"约 ¥{price:.0f}（{people} 人）",
                "note": back.get("notes", ""),
            }
        )
    elif out and len(items) == 1:
        # 返程没查到实时车次时的兜底：按同等价位估算，但不能沿用去程车次号
        price = float(out.get("price_center") or 0) * people
        cost += price
        items.append(
            {
                "leg": f"{last_city} → {req.get('origin')}",
                "mode": out.get("mode", ""),
                "detail": f"{out.get('mode', '')}返程，班次以出行日为准",
                "duration_min": out.get("duration_min"),
                "price": f"约 ¥{price:.0f}（{people} 人）",
                "note": "返程按去程同价位估算，日期固定后在 12306 / 航司官网选具体班次",
            }
        )

    for leg in research.get("intercity") or []:
        best = leg.get("recommended")
        if not best:
            continue
        price = float(best.get("price_center") or 0) * people
        cost += price
        items.append(
            {
                "leg": f"{leg.get('from')} → {leg.get('to')}",
                "mode": best.get("mode", ""),
                "detail": best.get("duration_text", ""),
                "duration_min": best.get("duration_min"),
                "price": f"约 ¥{price:.0f}（{people} 人）",
                "note": best.get("notes", ""),
            }
        )

    return items, round(cost, 0)


def _emergency(research: dict[str, Any]) -> dict[str, Any]:
    numbers = (settings.city_notes.get("_general") or {}).get("emergency_numbers") or []
    hospitals: list[dict[str, Any]] = []
    police: list[dict[str, Any]] = []
    for city in research.get("cities", []):
        emergency = city.get("emergency") or {}
        for h in emergency.get("hospitals", [])[:1]:
            hospitals.append({**h, "city": city.get("name")})
        for p in emergency.get("police", [])[:1]:
            police.append({**p, "city": city.get("name")})
    return {"numbers": numbers, "hospitals": hospitals, "police": police}


def _assumptions(req: dict[str, Any], research: dict[str, Any], over: bool) -> list[str]:
    items = [
        "机票/高铁票价为区间估算，出行前请在 12306、飞猪或航司官网按实际日期核实并锁价。",
        "门票、开放时间、预约要求来自公开信息与模型补充，最终以景区官方渠道为准。",
        "住宿价格为查询日参考价，节假日可能上浮，建议选择可免费取消的房型。",
        "行程按每日 09:00 前后开始排布，抵达日/返程日请按实际交通时间整体平移。",
    ]
    if req.get("start_date") and not req.get("notes"):
        items.append(f"出发日期按 {req.get('start_date')} 计算，如日期变化需重新核对天气与票价。")
    if over:
        items.append("当前总预算高于用户预算 5% 以上，建议降档住宿或减少收费景点。")
    if research.get("errors"):
        items.append("部分城市数据获取失败：" + "；".join(research["errors"][:3]))
    return items


# ------------------------------------------------------------------ 节点入口
def run(state: dict[str, Any]) -> dict[str, Any]:
    req = normalize_requirements(state.get("requirements") or {})
    research = state.get("research") or {}
    if not research.get("cities"):
        return {"trace": ["[planner] 缺少目的地数据，无法编排"], "requirements": req}

    day_plan = allocate_days(req, research)
    candidates = build_candidates(req, research)
    feedback = (state.get("review") or {}).get("issues") or []
    previous = (state.get("draft") or {}).get("_assignment")

    frame_text = " / ".join(f"D{frame['day']} {city_short(frame['city'])}" for frame in day_plan)
    trace: list[str] = [f"[planner] 每日城市框架：{frame_text}"]

    assignment = call_planner(req, candidates, day_plan, feedback, previous)
    previous_draft = state.get("draft") or {}
    if not assignment or not assignment.get("days"):
        if previous and previous_draft and feedback:
            day_plan = previous_draft.get("_day_plan") or day_plan
            assignment = repair_assignment(previous, previous_draft, feedback)
            trace.append("[planner] 模型修订不可用，按质检意见自动修复上一版（去重/减负/降住宿）")
        else:
            assignment = fallback_assignment(req, research, day_plan)
            trace.append("[planner] 模型编排失败，使用确定性排程（高分景点就近分配）")

    # 校验并补齐日程
    assignment["days"] = _normalize_days(assignment.get("days") or [], day_plan, research, req)
    draft = materialize(req, research, assignment, day_plan)
    trace.extend(draft.pop("_route_trace", []) or [])

    trace.append(
        f"[planner] 生成 {len(draft.get('days', []))} 天行程，总费用 ¥{draft.get('total_cost', 0):.0f}"
        f"（人均 ¥{draft.get('per_person', 0):.0f}）"
    )
    return {"draft": draft, "trace": trace}


def _prune_far_groups(
    groups: dict[str, list[dict[str, Any]]],
    city: dict[str, Any],
    hotel_point: tuple[float, float] | None,
    max_km: float = 55.0,
) -> dict[str, list[dict[str, Any]]]:
    """删除同一天里明显过远的景点（例如市区 1 天还想跑 70 km 外的石林）。"""
    center = parse_location(city.get("center")) or hotel_point
    total = sum(len(groups.get(k) or []) for k in ("上午", "下午", "晚上"))
    if total <= 1:
        return groups

    pruned: dict[str, list[dict[str, Any]]] = {"上午": [], "下午": [], "晚上": []}
    for period in ("上午", "下午", "晚上"):
        prev = (pruned["下午"] or pruned["上午"] or [None])[-1]
        prev_loc = parse_location(prev.get("location")) if prev else hotel_point
        for poi in groups.get(period) or []:
            if center and haversine_km(center, poi.get("location")) > max_km:
                continue
            if period == "晚上" and total > 2 and prev_loc:
                if haversine_km(prev_loc, poi.get("location")) > 15:
                    continue
            pruned[period].append(poi)
    return pruned


def _safe_tip(
    tip: Any, groups: dict[str, list[dict[str, Any]]], city: dict[str, Any]
) -> str:
    """丢弃提到"已被删掉景点"的模型提示，避免和实际行程打架。"""
    text = str(tip or "").strip()
    if not text:
        return ""
    kept = {
        p.get("name")
        for k in ("上午", "下午", "晚上")
        for p in groups.get(k) or []
    }
    for poi in city.get("attractions", []):
        name = str(poi.get("name") or "")
        if name and name in text and name not in kept:
            return ""
    return text


def _theme_from_groups(city_name: str, groups: dict[str, list[dict[str, Any]]]) -> str:
    """主题跟随实际排到的景点，避免"主题写蓝月谷、行程里没有"。"""
    names = [
        _poi_short(p.get("name", ""))
        for k in ("上午", "下午", "晚上")
        for p in groups.get(k) or []
    ]
    if not names:
        return f"{city_short(city_name)}：城市漫步与休整"
    if len(names) == 1:
        return f"{city_short(city_name)}：{names[0]}"
    return f"{city_short(city_name)}：{names[0]} + {names[1]}"


def _poi_short(name: str) -> str:
    text = str(name or "").split("-")[-1].strip()
    for token in ("国家级风景名胜区", "风景名胜区", "景区"):
        text = text.replace(token, "")
    return text[:18] or "城市漫步"


def _addr_of(poi: dict[str, Any]) -> str:
    return str(poi.get("address") or "").replace(" ", "").strip()


def _name_core(poi: dict[str, Any]) -> str:
    return str(poi.get("name") or "").split("国家级风景名胜区")[-1].strip()


# 同一片景区的不同叫法（高德会拆成多个 POI，地址还不一样）
SCENIC_ALIASES = (
    {"滇池", "海埂大坝", "海埂公园", "滇池海埂公园", "滇池海埂大坝"},
    {"洱海", "洱海生态廊道", "洱海公园"},
)


def _same_scenic_area(a: str, b: str) -> bool:
    if len(a) < 2 or len(b) < 2:
        return False
    return any(a in group and b in group for group in SCENIC_ALIASES)


def _is_dup_poi(poi: dict[str, Any], other: dict[str, Any], min_km: float) -> bool:
    """同址、同景区名包含（如“滇池” / “滇池海埂公园”）或极近，视为重复。"""
    loc, other_loc = parse_location(poi.get("location")), parse_location(other.get("location"))
    if loc and other_loc and haversine_km(loc, other_loc) < min_km:
        return True
    addr, other_addr = _addr_of(poi), _addr_of(other)
    if addr and other_addr and addr == other_addr and len(addr) >= 6:
        return True
    a, b = _name_core(poi), _name_core(other)
    if a and b:
        if _same_scenic_area(a, b):
            return True
        if a in b or b in a:
            short, long = (a, b) if len(a) <= len(b) else (b, a)
            # 只吃“滇池 / 滇池海埂公园”这类短名整体包含，避免把“丽江古城 / 丽江古城-大水车”误删
            if len(short) >= 2 and "-" not in long and "·" not in long:
                return True
    return False


def _dedupe_close(
    groups: dict[str, list[dict[str, Any]]], min_km: float = 0.25
) -> dict[str, list[dict[str, Any]]]:
    """同一地点/同一景区的多个 POI 去重（高德常把“滇池”和“海埂公园”标在同一地址）。"""
    kept: list[dict[str, Any]] = []
    out: dict[str, list[dict[str, Any]]] = {"上午": [], "下午": [], "晚上": []}
    for period in ("上午", "下午", "晚上"):
        for poi in groups.get(period) or []:
            if any(_is_dup_poi(poi, k, min_km) for k in kept):
                continue
            kept.append(poi)
            out[period].append(poi)
    return out


def _count_attractions(day: dict[str, Any]) -> int:
    return sum(len(day.get(k) or []) for k in ("morning", "afternoon", "evening"))


def repair_assignment(
    assignment: dict[str, Any],
    draft: dict[str, Any],
    issues: list[dict[str, Any]],
) -> dict[str, Any]:
    """按质检意见自动修复上一版排程：去重、减负、去掉夜间远点、压缩高价门票。"""
    data = json.loads(json.dumps(assignment, ensure_ascii=False))
    days = data.get("days") or []

    # 1) 全程去重
    seen: set[str] = set()
    for d in days:
        for key in ("morning", "afternoon", "evening"):
            keep: list[str] = []
            for pid in d.get(key) or []:
                pid = str(pid)
                if pid in seen:
                    continue
                seen.add(pid)
                keep.append(pid)
            d[key] = keep

    # 活动信息索引（用于距离与门票判断）
    info: dict[str, dict[str, Any]] = {}
    for d in draft.get("days", []):
        for a in d.get("activities", []):
            if a.get("poi_id"):
                info[str(a["poi_id"])] = a

    budget_issue = any(str(i.get("field")) == "budget" for i in issues)

    # 2) 单日超过 4 个景点则砍尾
    for d in days:
        while _count_attractions(d) > 4:
            for key in ("evening", "afternoon", "morning"):
                if d.get(key):
                    d[key].pop()
                    break

    # 3) 夜间不跨远点
    for d in days:
        afternoon = d.get("afternoon") or d.get("morning") or []
        prev_loc = parse_location(info.get(str(afternoon[-1]), {}).get("location")) if afternoon else None
        keep_evening: list[str] = []
        for pid in d.get("evening") or []:
            loc = parse_location(info.get(str(pid), {}).get("location"))
            if prev_loc and loc and haversine_km(prev_loc, loc) > 15:
                prev_loc = loc
                continue
            keep_evening.append(str(pid))
            prev_loc = loc or prev_loc
        d["evening"] = keep_evening

    # 4) 预算超支：从景点最多的两天里，各去掉一个最贵的收费景点
    if budget_issue:
        trimmed = 0
        for d in sorted(days, key=_count_attractions, reverse=True):
            if trimmed >= 2 or _count_attractions(d) < 3:
                continue
            paid = []
            for key in ("morning", "afternoon", "evening"):
                for pid in d.get(key) or []:
                    cost = float(info.get(str(pid), {}).get("cost") or 0)
                    if cost > 0:
                        paid.append((cost, key, str(pid)))
            if not paid:
                continue
            paid.sort(reverse=True)
            cost, key, pid = paid[0]
            d[key] = [x for x in d.get(key) or [] if str(x) != pid]
            trimmed += 1

    return data


def _normalize_days(
    a_days: list[dict[str, Any]],
    day_plan: list[dict[str, Any]],
    research: dict[str, Any],
    req: dict[str, Any],
) -> list[dict[str, Any]]:
    """把模型输出对齐到每日城市框架，并补齐缺失项。"""
    fallback = fallback_assignment(req, research, day_plan)
    alt = {int(d["day"]): d for d in fallback["days"]}
    valid_ids = {
        p.get("id")
        for c in research.get("cities", [])
        for p in c.get("attractions", [])
    }
    valid_hotels = {h.get("id") for c in research.get("cities", []) for h in c.get("hotels", [])}
    valid_foods = {f.get("id") for c in research.get("cities", []) for f in c.get("foods", [])}
    frame_by_day = {int(f["day"]): f for f in day_plan}

    out: list[dict[str, Any]] = []
    for frame in day_plan:
        day_no = int(frame["day"])
        source = next(
            (d for d in a_days if isinstance(d, dict) and _safe_int(d.get("day")) == day_no),
            None,
        )
        if source is None:
            source = next(
                (
                    d
                    for d in a_days
                    if isinstance(d, dict)
                    and city_short(str(d.get("city", ""))) == city_short(frame["city"])
                ),
                None,
            )
        if not isinstance(source, dict):
            out.append(alt[day_no])
            continue

        item: dict[str, Any] = {
            "day": day_no,
            "city": frame["city"],
            "theme": str(source.get("theme") or "城市漫步"),
            "tips": str(source.get("tips") or ""),
        }
        for key in ("morning", "afternoon", "evening"):
            ids = source.get(key) or []
            clean = [str(x) for x in ids if str(x) in valid_ids] if isinstance(ids, list) else []
            item[key] = clean
        item["lunch"] = str(source.get("lunch") or "") if str(source.get("lunch")) in valid_foods else ""
        item["dinner"] = str(source.get("dinner") or "") if str(source.get("dinner")) in valid_foods else ""
        item["hotel"] = str(source.get("hotel") or "") if str(source.get("hotel")) in valid_hotels else ""

        if not any(item[k] for k in ("morning", "afternoon", "evening")):
            fill = alt.get(day_no, {})
            item.update({k: fill.get(k, []) for k in ("morning", "afternoon", "evening")})
        if not item["lunch"] or not item["dinner"]:
            fill = alt.get(day_no, {})
            item["lunch"] = item["lunch"] or fill.get("lunch", "")
            item["dinner"] = item["dinner"] or fill.get("dinner", "")
        if not item["hotel"]:
            item["hotel"] = alt.get(day_no, {}).get("hotel", "")

        # 城市必须与框架一致（模型偶尔会串城）
        item["city"] = frame_by_day[day_no]["city"]
        out.append(item)

    return out


def _safe_int(value: Any) -> int:
    try:
        return int(value)
    except Exception:
        return -1
