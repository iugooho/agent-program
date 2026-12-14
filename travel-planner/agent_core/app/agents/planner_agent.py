"""行程编排智能体：分配日程 → 调用模型排景点 → 落地成时间轴/预算/住宿。"""

from __future__ import annotations

import copy
import json
import math
import re
from collections import Counter
from typing import Any

from app.agents import style_profile
from app.config import settings
from app.llm import LLMError, chat_json
from app.prompts import PLANNER_SYSTEM, planner_prompt
from app.schemas import Itinerary, normalize_requirements, trip_dates
from app.tools import local_route
from app.tools.food import SPICY_MARKERS, brand_of, choose_meals
from app.tools.hotel import choose_hotel
from app.tools.route import build_day_activities, clock, day_intensity, local_leg
from app.utils.geo import haversine_km, nearest_neighbor_order, parse_location
from app.utils.text import short_city as city_short


def _style(req: dict[str, Any]) -> dict[str, Any]:
    style = settings.styles.get(req.get("travel_type", "")) or settings.styles.get("_default") or {}
    return style


def _profile(req: dict[str, Any]) -> dict[str, Any]:
    """风格硬约束：点位数、单日跨度、住宿与餐标、必避与优选。见 style_profile。"""
    return style_profile.profile(req)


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


# ------------------------------------------------------------------ 按天锁定
def pinned_ids(req: dict[str, Any]) -> set[str]:
    """用户在对话里点名"第 N 天去 X"的 POI，排程时必须落在那一天。"""
    focus = req.get("_day_focus") or {}
    if not isinstance(focus, dict):
        return set()
    return {str(pid) for ids in focus.values() if isinstance(ids, list) for pid in ids}


def apply_day_focus(
    days: list[dict[str, Any]], req: dict[str, Any]
) -> list[dict[str, Any]]:
    """把锁定的 POI 硬塞进指定那天，替换模式下清掉那天原有景点。"""
    focus = req.get("_day_focus") or {}
    if not isinstance(focus, dict) or not focus:
        return days
    mode = str(req.get("_day_focus_mode") or "replace")
    for item in days:
        try:
            day_no = int(item.get("day") or 0)
        except (TypeError, ValueError):
            continue
        ids = focus.get(str(day_no))
        if not ids:
            continue
        ids = [str(x) for x in ids]
        if mode == "append":
            keep = [str(x) for x in item.get("afternoon") or []]
            for pid in ids:
                if pid not in keep:
                    keep.append(pid)
            item["afternoon"] = keep[:3]
        else:
            item["morning"] = ids[:1]
            item["afternoon"] = ids[1:3]
            item["evening"] = []
    return days


# ------------------------------------------------------------------ 候选资源
CROWD_WORDS = ("网红", "人多", "拥挤", "排队", "避开人群", "人少", "清静", "小众")
CROWD_PENALTY = 25.0  # 说了避开热门还要往后压一大档，压 12 分根本压不动（热门点分差常有 20+）
CROWD_RATING = 4.5  # 高德评分够高就算高热度，没有别的热度数据可用
# 评分再高也只是"热门"，这几个名字本身就是人挤人的街区/夜市，用户说避开时直接不进候选
CROWD_NAME_HINTS = ("红龙井", "人民路", "护国路", "洋人街", "酒吧街", "夜市", "步行街")
MEAL_WALK_MINUTES = 10  # 上个活动结束到坐下吃饭的缓冲
MEAL_MIN_MINUTES = 30  # 压到 30 分钟以下的"午餐"不叫午餐，宁可不插
RETURN_DAY_MAX_MINUTES = 120  # 返程日白天逛点上限，剩下时间留给退房/取行李/赶车
# 单日逛点累计时长上限不再按节奏写死，改由 style_profile 的 span_max × 0.7 推出（见 _trim_by_pace）
DISTRICT_KM = 20.0  # 单日点与"离住处最近那个点"的距离上限，超过就是跨片区折返
DINNER_BACKTRACK_MIN = 35  # 晚餐锚点回住处的车程超过这个值，就原地吃再返程，不"先回城再吃饭"
STAY_SAME_KM = 8.0  # 次日先玩的点在住处 8 公里内就接着住，不为几公里搬一次行李
STAY_GAIN_KM = 5.0  # 换宿至少要把到次日动线的距离缩短这么多，否则不如不搬
MEAL_MAX_KM = 10.0  # 餐厅离当天动线超过这个距离就写"就近简餐"，不硬推荐远处名店


def _avoid_crowd(req: dict[str, Any]) -> bool:
    text = " ".join(str(x) for x in (req.get("taboos") or []))
    text += " " + str(req.get("notes") or "") + " " + str(req.get("pace") or "")
    return any(word in text for word in CROWD_WORDS)


def _is_crowded(poi: dict[str, Any]) -> bool:
    try:
        rating = float(poi.get("rating") or 0)
    except (TypeError, ValueError):
        return False
    return rating >= CROWD_RATING


def _is_bustling_street(poi: dict[str, Any]) -> bool:
    name = str(poi.get("name") or "")
    return any(hint in name for hint in CROWD_NAME_HINTS)


def _fill_same_district(
    groups: dict[str, list[dict[str, Any]]],
    attrs: list[dict[str, Any]],
    used_attrs: set[str],
    limit_km: float = 15.0,
    target: int = 2,
    max_duration: int = 120,
) -> dict[str, list[dict[str, Any]]]:
    """补一个同片区点，别让一天只剩半小时。

    这里补的点通常落在下午末尾，所以跳过 2 小时以上的大景区：
    补进来也只能逛半小时（三塔 17:58 进、18:30 就得走），不如不补。
    """
    flat = [p for key in ("上午", "下午", "晚上") for p in (groups.get(key) or [])]
    if not flat or len(flat) >= target:
        return groups
    base = parse_location(flat[0].get("location"))
    home = str(flat[0].get("district") or "")
    if not base:
        return groups
    cand = []
    for p in attrs:
        if p.get("id") in used_attrs:
            continue
        if int(p.get("duration_min") or 0) > max_duration:
            continue  # 大景区不塞进下午尾巴
        loc = parse_location(p.get("location"))
        if loc and haversine_km(base, loc) <= limit_km:
            cand.append(p)
    # 同片区优先，再按分数：跨片区的补点等于把"一天一片"又破了
    cand.sort(key=lambda p: (str(p.get("district") or "") != home, -float(p.get("score") or 0)))
    for p in cand[: target - len(flat)]:
        groups.setdefault("下午", []).append(p)
        used_attrs.add(p["id"])
    return groups


def _enforce_district(
    groups: dict[str, list[dict[str, Any]]],
    anchor: Any,
    limit_km: float = DISTRICT_KM,
    travel_type: str = "",
    people: int = 2,
    max_minutes: int = 45,
) -> tuple[dict[str, list[dict[str, Any]]], list[str]]:
    """一天只在一个片区：跟当天第一个点不在一片区的，不排。

    prompt 里的"一天一个片区"模型基本不听——喜洲 + 理想邦跨湖 50 公里照样排。
    直线距离判不出环湖：理想邦到三塔直线才 13 公里，实际要绕 50 分钟。所以直线超过
    8 公里就查一次实测车程，超过 max_minutes 分钟的直接剔掉。
    """
    flat = [p for key in ("上午", "下午", "晚上") for p in (groups.get(key) or [])]
    if len(flat) < 2 or not anchor:
        return groups, []
    base_poi = flat[0]
    base = parse_location(base_poi.get("location"))
    dropped: list[str] = []
    out: dict[str, list[dict[str, Any]]] = {"上午": [], "下午": [], "晚上": []}
    for key in ("上午", "下午", "晚上"):
        for poi in groups.get(key) or []:
            if poi is base_poi:
                out[key].append(poi)
                continue
            loc = parse_location(poi.get("location"))
            if not base or not loc:
                out[key].append(poi)
                continue
            dist = haversine_km(base, loc)
            too_far = dist > limit_km
            if not too_far and dist > 8.0:
                # 直线不远但可能隔着湖：看实测车程
                try:
                    leg = local_leg(base, poi, people, travel_type)
                    too_far = int(leg.get("minutes") or 0) > max_minutes
                except Exception:  # noqa: BLE001 - 查不到就按直线算
                    too_far = False
            if too_far:
                dropped.append(str(poi.get("name") or ""))
            else:
                out[key].append(poi)
    return out, dropped


def _near_duplicate(name: str, seen: set[str]) -> bool:
    """跨天近似重名也算重复：「龙龛码头」和「龙龛码头观景台」是同一处，不该占两天。

    只认「短名 ≥4 字 + 长名以短名开头 + 多出 ≤4 字」，避免「洱海公园」误伤「洱海生态廊道」。
    """
    if not name:
        return False
    for old in seen:
        if not old:
            continue
        short, long = (old, name) if len(old) <= len(name) else (name, old)
        if len(short) >= 4 and long.startswith(short) and len(long) - len(short) <= 4:
            return True
    return False


def build_candidates(req: dict[str, Any], research: dict[str, Any]) -> dict[str, Any]:
    style = _style(req)
    pinned = pinned_ids(req)
    avoid_crowd = _avoid_crowd(req)
    cities_payload: dict[str, Any] = {}
    for city in research.get("cities", []):
        center = city.get("center")
        scored = []
        for p in city.get("attractions", []):
            dist = haversine_km(center, p.get("location"))
            # 单日往返过远的不进候选；但用户点名的点例外（沙溪这种远郊就是专程一日游）
            if dist > 70 and str(p.get("id")) not in pinned:
                continue
            scored.append((p, dist))
        # 酒吧街/夜市这类"去了就是人挤人"的地名直接不进候选；用户点名的点除外
        if avoid_crowd:
            scored = [
                item
                for item in scored
                if str(item[0].get("id")) in pinned or not _is_bustling_street(item[0])
            ]
        # 说了「避开网红点」就把高评分热门点往后压一档；不剔，只在候选里标出来让模型自己权衡
        scored.sort(
            key=lambda item: float(item[0].get("score") or 0)
            - (CROWD_PENALTY if avoid_crowd and _is_crowded(item[0]) else 0),
            reverse=True,
        )

        attrs = []
        picked_ids: set[str] = set()

        def _take(p: dict[str, Any], dist: float) -> None:
            picked_ids.add(str(p.get("id")))
            attrs.append(
                {
                    "id": p.get("id"),
                    "name": p.get("name"),
                    "rating": p.get("rating"),
                    "ticket": p.get("ticket"),
                    "duration_min": p.get("duration_min"),
                    "type": city_short(str(p.get("type", "")).split(";")[-1]),
                    "area": p.get("address") or p.get("business_area"),
                    "district": p.get("district") or "",
                    "highlights": p.get("highlights", ""),
                    "dist_center_km": round(dist, 1),
                    "crowd_warning": (
                        "高评分热门点，与「避开人多」的诉求有冲突，可考虑更清静的替代"
                        if avoid_crowd and _is_crowded(p)
                        else ""
                    ),
                }
            )

        # 片区保底：每片先取 2 个，剩下的名额再按分数补。
        # 纯按分数截前 12 个，景点少的片区（市区常就两三个点）连整片被截掉，
        # 模型看不到那片的点，只能排一个点，下午空转 5 小时。
        for name in dict.fromkeys(str(p.get("district") or "") for p, _ in scored):
            if not name:
                continue
            taken = 0
            for p, dist in scored:
                if taken >= 2 or len(attrs) >= 12:
                    break
                if str(p.get("district") or "") != name:
                    continue
                if str(p.get("id")) in picked_ids:
                    continue
                _take(p, dist)
                taken += 1
        for p, dist in scored:
            if len(attrs) >= 12:
                break
            if str(p.get("id")) in picked_ids:
                continue
            _take(p, dist)
        # 点名的点即使分数排不进前 12，也必须给模型看到，否则它没法排
        for p, dist in scored:
            pid = str(p.get("id"))
            if pid in pinned and pid not in picked_ids:
                attrs.append(
                    {
                        "id": p.get("id"),
                        "name": p.get("name"),
                        "rating": p.get("rating"),
                        "ticket": p.get("ticket"),
                        "duration_min": p.get("duration_min"),
                        "type": city_short(str(p.get("type", "")).split(";")[-1]),
                        "area": p.get("address") or p.get("business_area"),
                        "district": p.get("district") or "",
                        "highlights": p.get("highlights", ""),
                        "dist_center_km": round(dist, 1),
                        "crowd_warning": (
                            "高评分热门点，与「避开人多」的诉求有冲突，可考虑更清静的替代"
                            if avoid_crowd and _is_crowded(p)
                            else ""
                        ),
                    }
                )
                picked_ids.add(pid)
        hotels = []
        for h in city.get("hotels", [])[:5]:
            hotels.append(
                {
                    "id": h.get("id"),
                    "name": h.get("name"),
                    "price": h.get("nightly_price") or h.get("cost"),
                    "rating": h.get("rating"),
                    "area": h.get("address") or h.get("business_area"),
                    "district": h.get("district") or "",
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
                    "district": f.get("district") or "",
                }
            )
        districts: dict[str, dict[str, list[str]]] = {}
        for kind, items in (("attractions", attrs), ("hotels", hotels), ("foods", foods)):
            for item in items:
                name = str(item.get("district") or "")
                if name:
                    districts.setdefault(name, {}).setdefault(kind, []).append(
                        str(item.get("id"))
                    )
        cities_payload[city["name"]] = {
            "attractions": attrs,
            "hotels": hotels,
            "foods": foods,
            # 片区一览：先挑"今天在哪一片"，再从这一片里选点，
            # 不用再自己猜"双廊离古城多远、中间隔不隔湖"。
            "districts": districts,
        }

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
            # 人均每天的可花额度：模型要在"高价网红点"和"免费公园"之间做取舍时有个秤，
            # 只给总预算它自己除不准，容易排出前三天宽裕、最后一天崩盘的组合
            "budget_per_person_day": (
                round(
                    float(req.get("budget") or 0)
                    / max(1, int(req.get("people") or 1))
                    / max(1, int(req.get("days") or 1)),
                    -1,
                )
                if req.get("budget")
                else None
            ),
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
    prof = _profile(req)
    per_day = max(1, int(prof["sights_max"]))

    def text_of(poi: dict[str, Any]) -> str:
        return str(poi.get("name") or "") + str(poi.get("type") or "") + str(poi.get("tag") or "")

    used: set[str] = set()
    by_name = {c["name"]: c for c in research.get("cities", [])}
    days: list[dict[str, Any]] = []

    for frame in day_plan:
        city = by_name.get(frame["city"]) or {}
        center = city.get("center")
        attrs = [p for p in city.get("attractions", []) if p.get("id") not in used]
        # 风格必避项先剔掉，同城还够两个就按剔完的排；不够就留着，后面质检会标出来
        compliant = [p for p in attrs if not style_profile.hit_words(text_of(p), prof["avoid"])]
        if len(compliant) >= 2:
            attrs = compliant
        # 优选项（亲子要乐园/博物馆、摄影要机位）在同分区间里往前排
        attrs.sort(
            key=lambda p: (
                1 if style_profile.hit_words(text_of(p), prof["want"]) else 0,
                p.get("score", 0),
            ),
            reverse=True,
        )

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


def _swap_offstyle(
    groups: dict[str, list[dict[str, Any]]],
    city: dict[str, Any],
    prof: dict[str, Any],
    used_attrs: set[str],
    used_names: set[str],
) -> dict[str, list[dict[str, Any]]]:
    """把与风格相冲的点换成同城合规候选；换不到就挂一条提醒。

    不做硬删：删掉一天的动线会塌，而且"带孩子坐一段索道观景"到底能不能接受，
    该由用户拍板。能换就换，换不了如实标注，别假装没排过。
    """
    avoid = prof.get("avoid") or ()
    want = prof.get("want") or ()

    def text_of(poi: dict[str, Any]) -> str:
        return str(poi.get("name") or "") + str(poi.get("type") or "") + str(poi.get("tag") or "")

    spare = [
        p
        for p in (city.get("attractions") or [])
        if p.get("id") not in used_attrs
        and not _near_duplicate(str(p.get("name") or ""), used_names)
        and not style_profile.hit_words(text_of(p), avoid)
    ]
    spare.sort(
        key=lambda p: (1 if style_profile.hit_words(text_of(p), want) else 0, p.get("score", 0)),
        reverse=True,
    )

    for key in ("上午", "下午", "晚上"):
        for idx, poi in enumerate(list(groups.get(key) or [])):
            word = style_profile.hit_words(text_of(poi), avoid)
            if not word or not spare:
                continue
            anchor = parse_location(poi.get("location"))
            near = (
                [p for p in spare if haversine_km(anchor, parse_location(p.get("location"))) <= 20]
                if anchor
                else []
            )
            pick = (near or spare)[0]
            spare.remove(pick)
            used_attrs.add(pick.get("id", ""))
            used_names.add(str(pick.get("name") or ""))
            groups[key][idx] = pick
        for poi in groups.get(key) or []:
            word = style_profile.hit_words(text_of(poi), avoid)
            if word:
                warnings = list(poi.get("schedule_warnings") or [])
                note = f"与「{prof.get('travel_type')}」风格相冲：{word}"
                if note not in warnings:
                    warnings.append(note)
                    poi["schedule_warnings"] = warnings
    return groups


# ------------------------------------------------------------------ 落地成行程
def materialize(
    req: dict[str, Any],
    research: dict[str, Any],
    assignment: dict[str, Any],
    day_plan: list[dict[str, Any]],
) -> dict[str, Any]:
    style = _style(req)
    prof = _profile(req)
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
    used_names: set[str] = set()
    stay_point: tuple[float, float] | None = None  # 返程日没有房了，动线要按最后一晚的住处算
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
        # 用户点名锁定的一天：只排他点的地方，不再"就近补一个"塞别的景点
        locked_day = str(day_no) in (req.get("_day_focus") or {})

        # -------- 景点 --------
        groups: dict[str, list[dict[str, Any]]] = {}
        for period, key in (("上午", "morning"), ("下午", "afternoon"), ("晚上", "evening")):
            pois: list[dict[str, Any]] = []
            for pid in (a_day.get(key) or []):
                poi = attr_map.get(str(pid))
                if not poi:
                    continue
                if poi["id"] in used_attrs or _near_duplicate(
                    str(poi.get("name") or ""), used_names
                ):
                    continue
                pois.append(poi)
                used_attrs.add(poi["id"])
            groups[period] = pois

        # 当天无有效景点 → 用高分候选补足（点名锁定的一天不补，否则会把城市点混进来）
        if not any(groups.values()) and not locked_day:
            spare = [p for p in city.get("attractions", []) if p["id"] not in used_attrs]
            spare.sort(key=lambda p: p.get("score", 0), reverse=True)
            fill = spare[: max(1, int(prof["sights_max"]))]
            used_attrs.update(p["id"] for p in fill)
            groups["上午"] = fill[:1]
            groups["下午"] = fill[1:3]
            groups["晚上"] = fill[3:]

        # -------- 出发地 --------
        # 今天从哪儿出发 = 昨晚住的地方；第一晚之前按城市中心算。
        # 今晚住哪要等动线排完才知道（贴着最后停的地方），放到餐饮之前决定。
        hotel_point = stay_point or parse_location(city.get("center"))
        is_last_day = idx == len(day_plan) - 1

        # 剔除同日距离过远的景点，避免"市区 + 70km 外景区"硬塞一天；点名的点除外。
        # 返程日以住处为圆心、只留 15 km 内：拖着行李跑 30 km 外的湖区再赶飞机，是纯折返
        groups = _prune_far_groups(
            groups,
            city,
            hotel_point,
            max_km=15.0 if is_last_day else 55.0,
            pinned=pinned_ids(req),
            center_override=hotel_point if is_last_day else None,
            keep_one=not is_last_day,
        )
        # 记下已经排过的地名，后面几天挡住近似重名的点
        used_names.update(
            str(p.get("name") or "") for g in groups.values() for p in g if p.get("name")
        )

        # 按风格控量：上限由 style_profile 一处给出（风格点数 × 节奏点数 × 配置点数取最小），
        # 不再让"轻松"和"亲子"各自算一套，也不会出现两处口径打架
        day_cap = max(1, int(prof["sights_max"]))
        if is_last_day:
            # 返程日：只留住处附近的一个轻活动，要留退房/取行李/赶飞机的时间。
            # 直线 12 km 挡住远郊；再按距离取最近的一个——归近了，但环海东岸这种
            # 直线才 10 km、实际要绕 40 分钟的点照样会被它挤掉。
            groups["晚上"] = []
            day_cap = 1
            anchor = hotel_point or parse_location(city.get("center"))
            pool = [
                p
                for key in ("上午", "下午")
                for p in (groups.get(key) or [])
                if haversine_km(anchor, parse_location(p.get("location"))) <= 12
                # 前面几天去过的近似重名点，返程日别再排一遍（龙龛码头 → 龙龛码头观景台）
                and not _near_duplicate(str(p.get("name") or ""), used_names)
            ]
            pool.sort(key=lambda p: haversine_km(anchor, parse_location(p.get("location"))))
            groups["上午"] = pool[:1]
            groups["下午"] = []
            if locked_day:
                # 用户点名要在返程日去某处，还给他
                morning = [
                    attr_map[str(pid)] for pid in (a_day.get("morning") or []) if str(pid) in attr_map
                ]
                afternoon = [
                    attr_map[str(pid)] for pid in (a_day.get("afternoon") or []) if str(pid) in attr_map
                ]
                groups = {"上午": morning, "下午": afternoon, "晚上": []}
        if frame.get("arrival"):
            if not locked_day:
                groups["上午"] = []
            groups["晚上"] = []  # 抵达日晚上只吃饭休整，不再排景点
            day_cap = min(day_cap, 2)
        if locked_day:
            # 点名的一天不再按"每天 N 个点"压缩，用户说去一个就去一个
            day_cap = max(day_cap, sum(len(groups.get(k) or []) for k in ("上午", "下午", "晚上")))
        for key in ("晚上", "下午", "上午"):
            while sum(len(groups.get(k) or []) for k in ("上午", "下午", "晚上")) > day_cap and groups.get(key):
                groups[key].pop()

        # 同一地点多个 POI（如"滇池"与"海埂公园"同址）只留一个
        groups = _dedupe_close(groups)
        # 与风格相冲的点位（亲子被排了索道、徒步被排了演出）：同城还有合规候选就换掉，
        # 换不到就挂一条提醒，质检会升级成 P1 并在行程单上写明
        if prof["avoid"] and not locked_day:
            groups = _swap_offstyle(groups, city, prof, used_attrs, used_names)
        # 返程日兜底补点：只补住处 8 km 内的轻活动（远的热门景区塞进来就是拖着行李绕湖）。
        # 一个景点都没有的话，质检会同时判"白天没安排"和"餐饮无法落地"两头不讨好。
        if not any(groups.values()) and not locked_day:
            limit_km = 8 if is_last_day else 45
            spare = [
                p
                for p in city.get("attractions", [])
                if p["id"] not in used_attrs
                and haversine_km(
                    (hotel_point if is_last_day else parse_location(city.get("center")))
                    or parse_location(city.get("center")),
                    parse_location(p.get("location")),
                )
                <= limit_km
                and not _near_duplicate(str(p.get("name") or ""), used_names)
            ]
            if is_last_day and not spare:
                # 8 km 内没剩下什么，退一格到 12 km：返程日宁可有个近点，
                # 也别让"退房返程"变成一天白板（质检会同时判没安排和餐饮落不了地）
                spare = [
                    p
                    for p in city.get("attractions", [])
                    if p["id"] not in used_attrs
                    and hotel_point
                    and haversine_km(hotel_point, parse_location(p.get("location"))) <= 12
                    and not _near_duplicate(str(p.get("name") or ""), used_names)
                ]
            if is_last_day:
                # 返程日补点也按"离住处近"排，不按分数——分数高的一般就是远的热门景区
                spare.sort(
                    key=lambda p: haversine_km(hotel_point, parse_location(p.get("location")))
                )
            else:
                spare.sort(key=lambda p: p.get("score", 0), reverse=True)
            fill = spare[:2]
            used_attrs.update(p["id"] for p in fill)
            if frame.get("arrival"):
                groups["上午"], groups["下午"], groups["晚上"] = [], fill[:2], []
            elif is_last_day:
                groups["上午"], groups["下午"], groups["晚上"] = fill[:1], [], []
            else:
                groups["上午"], groups["下午"], groups["晚上"] = fill[:1], fill[1:], []

        # 非抵达/非返程日若砍得太空（不足 2 个），就近补 1 个，保持"半天有事做"
        if not frame.get("arrival") and not is_last_day and not locked_day:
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

        # 一天一个片区：放在这里是因为上面两步都会往当天补点（spare / 就近补 1 个），
        # 补进来的点同样得跟当天主题点在同一片区，否则又变成一天跨半个洱海。
        if not locked_day and not is_last_day:
            groups, sprawl = _enforce_district(
                groups,
                hotel_point or parse_location(city.get("center")),
                travel_type=str(req.get("travel_type") or ""),
                people=int(req.get("people") or 2),
            )
            if sprawl:
                route_notes.append(f"同天跨度太大，未安排：{'、'.join(sprawl[:3])}")
                groups = _dedupe_close(groups)

        # 单点日：跨湖/跨区的点被剔掉后只剩一个点，或者本来就没排满，
        # 补一个同片区点，否则"半小时逛完一天就空转"（模型常把轻松日排成一个点）
        if not locked_day and not is_last_day:
            flat_pts = [p for k in ("上午", "下午", "晚上") for p in (groups.get(k) or [])]
            if len(flat_pts) == 1:
                loc = parse_location(flat_pts[0].get("location"))
                short_day = int(flat_pts[0].get("duration_min") or 0) < 120
                far_point = bool(loc and hotel_point and haversine_km(hotel_point, loc) > 12)
                if short_day or far_point:
                    groups = _fill_same_district(groups, city.get("attractions") or [], used_attrs)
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
            route_notes.extend(
                local_route.prime_local_legs(ordered_points, city_name, people, travel_type)
            )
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
            frame.get("date"),
        )

        # 有点已过闭馆时间：先换同城替补，别等质检打回
        activities, swapped_cost, swapped = _swap_overdue(
            activities,
            ordered_groups,
            city,
            used_attrs,
            hotel_point,
            pace,
            people,
            travel_type,
            frame.get("date"),
        )
        if swapped:
            if swapped_cost is not None:
                local_cost = swapped_cost
            route_notes.append(f"{swapped}已赶不上开放时间，改为同城替补点")

        # 寺庙、古镇、展馆 18:00 之后基本进不去，模型却会排到 19:03
        activities, night_dropped = _drop_late_pois(activities)
        if night_dropped:
            route_notes.append(f"傍晚已闭门，未安排：{'、'.join(night_dropped[:2])}")

        # 返程日收着排：白天逛点压到 3 小时内，否则"4 小时苍山 + 返程航班"必然打架
        if is_last_day:
            if days_out:
                activities, repeated = _drop_repeat_of_prev(activities, days_out[-1])
                if repeated:
                    route_notes.append(f"返程日与前一天重复，未再排：{'、'.join(repeated[:2])}")
            activities, trimmed = _trim_return_day(activities)
        else:
            activities, trimmed = _trim_by_pace(activities, prof)
        if trimmed:
            route_notes.append(f"按节奏留白，未安排：{'、'.join(trimmed[:3])}")

        # -------- 住宿 --------
        # 今晚住哪：贴着"今天最后停在哪"，而不是"明天先去哪"。
        # 按次日选，会为了明早少跑一趟，把今晚变成再跨一次湖；而明早的出发地
        # 本来就在今晚落脚处附近（相邻两天的动线是连续的）。同一片区连住。
        hotel_obj: dict[str, Any] | None = None
        stay_tonight: tuple[float, float] | None = None
        tonight_anchor = _last_stop(activities)
        tonight_name = _last_stop_name(activities)
        if tonight_anchor is None:
            # 今天一个景点都没排（空日/纯返程）：退回次日锚点，总比按城市中心硬选一家强
            fallback = _next_play_anchor(day_plan, assignment_days, attr_map, idx, city_name)
            if fallback:
                tonight_anchor, tonight_name = fallback["point"], str(fallback.get("name") or "")
        if idx < nights_total and tonight_anchor:
            prev_stay = days_out[-1].get("hotel") if days_out else None
            hotel_obj = _pick_stay(
                req,
                city,
                a_day,
                groups,
                hotel_map,
                city_hotel,
                prev_stay=prev_stay,
                anchor={"point": tonight_anchor, "name": tonight_name},
                night_key=f"{city_name}|{day_no}",
            )
            stay_tonight = parse_location((hotel_obj or {}).get("location"))
            if stay_tonight:
                stay_point = stay_tonight

        # -------- 餐饮 --------
        # 晚饭吃完回的是"今晚这家"，不是早上出发那家
        meals = _build_meals(
            req, city, a_day, food_map, ordered_groups, stay_tonight or hotel_point, used_foods, people
        )
        if is_last_day and not any(a.get("kind") != "meal" for a in activities) and meals:
            # 返程日一个景点都没有，就别摆两个饭点：既没有"白天安排"撑，
            # 又会在早班机/晚班机两种情况下同时不成立。只留一条按班次解决的简餐。
            one = dict(meals[0])
            party_cost = float(one.get("avg_cost") or 60 * people)
            one.update(
                {
                    "name": "机场/车站简餐（按返程班次就近解决）",
                    "address": "",
                    # 名字换成"机场/车站简餐"后，原来那家店的坐标与 poi_id 就作废了：
                    # 留着会让地图上冒出一个叫"车站简餐"的点，实际钉在市区某家店门口
                    "location": "",
                    "poi_id": "",
                    "leg_min": 0,
                    "avg_cost": round(party_cost, 0),
                    "unit_cost": round(party_cost / max(1, people), 0),
                    "time": "按返程班次时间",
                    "why": "返程日不排市区餐厅，按航班/车次时间在机场或车站解决",
                }
            )
            meals = [one]
        if is_last_day and len(meals) > 1:
            # 返程日不排市区晚餐，改成机场/车站按航班时间解决
            last = dict(meals[-1])
            party_cost = float((last.get("avg_cost") or 60 * people) * 0.8)
            last.update(
                {
                    "name": "机场/车站简餐（就近解决）",
                    "address": "",
                    # 同上：换成占位名之后，原餐厅的坐标不再代表这顿饭
                    "location": "",
                    "poi_id": "",
                    "leg_min": 0,
                    # 小计与人均必须同源，否则会出现「小计 96、人均 60、2 人应 120」的自相矛盾
                    "avg_cost": round(party_cost, 0),
                    "unit_cost": round(party_cost / max(1, people), 0),
                    "time": "按返程班次时间",
                    "why": "返程日按航班/车次时间在机场或车站用餐，不在市区硬排餐厅",
                }
            )
            meals[-1] = last
        meal_cost = sum(m["avg_cost"] for m in meals)

        # 餐饮落进时间轴，否则相邻活动之间就是一段没人解释的空档
        activities, meals = _splice_meals(activities, meals)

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
        # 换宿：说了就要说清为什么换、行李怎么办，否则用户只看到"昨天那家没了"
        prev_hotel = days_out[-1].get("hotel") if days_out else None
        switched = bool(
            hotel_obj
            and prev_hotel
            and hotel_obj.get("name")
            and hotel_obj.get("name") != prev_hotel.get("name")
        )
        # 点名去远郊：单程动辄 1~2 小时，得说清往返成本，别让用户以为是市区逛一圈
        far = _farthest_km(ordered_groups, hotel_point)
        if far and far > 8:
            # 质检反复判"跨片区赶路却没列交通段与耗时"：把单程分钟数写进当天说明，
            # 用户才知道上午 10 点才到双廊是路上花掉了 1 小时，而不是行程漏排
            one_way = max(15, int(round(far * 2.2 / 5) * 5))
            notes.append(
                f"当天最远一站「{_farthest_name(ordered_groups, hotel_point)}」"
                f"距当天出发点约 {far:.0f} km，单程车程约 {one_way} 分钟（环湖路段更久），按这个时间倒推出发。"
            )
        if far and far > 50:
            notes.append(
                f"专程远郊：{_farthest_name(ordered_groups, hotel_point)}距市区约 {far:.0f} km，"
                "建议包车或拼车前往，单程按 1.5~2 小时预留，返程时间务必先和司机确认。"
            )
        elif far and far > 20 and not switched:
            # 20~50 km 的"半远郊"（喜洲、双廊这类）：一天往返也是 40~100 km，
            # 不明说的话用户会以为在城里转一圈。已经换宿到附近就别再劝一次
            notes.append(
                f"{_farthest_name(ordered_groups, hotel_point)}距住处约 {far:.0f} km，"
                f"当天往返合计约 {far * 2:.0f} km；想省车程可把这一晚住宿挪到附近，"
                "继续住古城就按往返预留 1 小时以上车程。"
            )
        if switched:
            why = "今天最后停在这一带，就近落脚，晚上不用再往回跑"
            if tonight_name:
                why = f"今天最后在「{tonight_name}」，就近落脚，晚上不用再往回跑"
            # 给出"最后一站→今晚住处"的实际距离：质检看不到坐标时，会凭店名
            # 猜"这家在古城"从而判"折返 20 公里"，一个数字就能把话说死
            if tonight_anchor and stay_tonight:
                hop = haversine_km(tonight_anchor, stay_tonight)
                if hop <= 6.0:
                    why = (
                        f"今天最后在「{tonight_name}」，这家庭院离那里约 {hop:.1f} km，"
                        "就近落脚，晚上不用再往回跑"
                    )
            notes.append(
                f"今晚换宿到「{hotel_obj['name']}」（{hotel_obj.get('address') or '地址见住宿栏'}）："
                f"{why}；退房后行李可寄存前一晚的客栈，或当天带到新店寄存。"
            )
        if locked_day:
            notes.append("这一天按你的指定安排，其余景点已让位；如需保留原安排，说一声我再调回来。")
        if frame.get("arrival"):
            notes.append("抵达日：按实际航班/车次时间前往酒店（机场到市区约 1 小时），下午行程从 14:00 后开始。")
        if frame.get("departure"):
            notes.append("次日转场，提前确认车次/航班，避免晚点影响后续安排。")
        if is_last_day:
            # 返程时间要落到行程上：只写"留足时间"等于没说，质检会判"未给返程时刻，无法判断是否冲突"
            back = (research.get("long_transport") or {}).get("return") or {}
            train = back.get("train") or {}
            if train.get("trainno") and train.get("depart"):
                notes.append(
                    f"返程 {train['trainno']} {train['depart']} 出发，建议提前 2 小时到站，"
                    "最后半天别再排需要长时间停留的点。"
                )
            elif back.get("depart_time"):
                notes.append(
                    f"返程 {back.get('detail') or back.get('mode', '')} {back['depart_time']} 出发，"
                    "提前 2 小时到机场/车站，末段行程按此倒推。"
                )
            else:
                notes.append("返程日，留足去机场/车站的时间（国内航班建议提前 2 小时到）；有确切班次后我再帮你倒排。")

        # 近似重名要覆盖"就近补进来"的点，所以按最终 activities 记账，而不是按 groups
        used_names.update(
            str(a.get("title") or "")
            for a in activities
            if a.get("kind") != "meal" and a.get("title")
        )

        days_out.append(
            {
                "day": day_no,
                "date": frame["date"],
                "city": city_name,
                "theme": (
                    "退房返程"
                    if is_last_day and not any(a.get("kind") != "meal" for a in activities)
                    else _theme_from_groups(city_name, ordered_groups)
                ),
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

    # 提示里"明天去 X"，X 其实没排进后几天：删掉这句，别让质检抓到"说了没做"
    _drop_false_next_claims(days_out)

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
    gap = round(total - float(user_budget), 0) if user_budget else None
    fit = {"user_budget": user_budget, "total": total, "over": over, "gap": gap}
    # 超预算不是"排得不好"，是要如实说清楚缺口。压不到预算内还硬交一份超 40% 的稿子，
    # 用户按它出发只会到现场才发现钱不够。
    budget_note = _budget_note(fit)
    base_summary = str(
        assignment.get("summary")
        or f"{req.get('origin')}出发，{'、'.join(req.get('destinations', []))} {req.get('days')}天{req.get('nights')}晚，{req.get('travel_type')}风格，{req.get('pace')}节奏。"
    )
    if budget_note:
        base_summary = f"{budget_note}{base_summary}"

    summary_text = _sanitize_summary(base_summary, days_out)
    if over:
        # 算下来就是撑不住，别再留"总花费控制在 X 元内"这种对不上的承诺
        summary_text = _drop_budget_claims(summary_text)
    if not summary_text.strip():
        # 模型那句被对账删光了（常见于"连住/避开"类假话整句被剔），
        # 摘要空着比写错更糟：按真实排到的片区补一句
        summary_text = _fallback_summary(days_out)

    data = {
        "title": str(assignment.get("title") or f"{'、'.join(req.get('destinations', []))} {req.get('days')}天{req.get('nights')}晚"),
        "summary": summary_text,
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
        "budget_fit": fit,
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
        "assumptions": _assumptions(req, research, over, fit),
        "_assignment": assignment,
        "_day_plan": day_plan,
        "_route_trace": route_notes,
    }

    # 供渲染使用的附加字段
    data["destination_names"] = [c.get("name") for c in research.get("cities", [])]
    # 把这次执行的风格口径带进成稿：行程单要写明"按亲子风格排：每天≤2 个点、住宿 ¥380-800"
    data["style"] = {
        "label": prof["label"],
        "sights_max": prof["sights_max"],
        "span_max": prof["span_max"],
        "hotel_band": prof["hotel_band"],
        "meal_band": prof["meal_band"],
        "rules": prof["rules"],
    }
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
        validated["style"] = data["style"]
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


DISTRICT_PICK_KM = 12.0  # 同一天的点离当天重心不超过这个距离，超了就是跨片区
DISTRICT_MOVE_GAIN_KM = 5.0  # 挪到别的天至少要近这么多，别为三公里折腾


def _district_centroid(
    ids: list[str], attr_map: dict[str, dict[str, Any]]
) -> tuple[float, float] | None:
    points = [
        p
        for p in (
            parse_location((attr_map.get(str(i)) or {}).get("location")) for i in ids
        )
        if p
    ]
    if not points:
        return None
    return (
        sum(p[0] for p in points) / len(points),
        sum(p[1] for p in points) / len(points),
    )


def _balance_districts(
    assignment: dict[str, Any],
    research: dict[str, Any],
    req: dict[str, Any],
) -> dict[str, Any]:
    """排之前先归片区：一天里跑到别的片区的点，挪到那片主玩的那天，挪不走才丢。

    模型是按"每天凑几个高分点"排的，不看地理；`_enforce_district` 只能在排完之后
    按当天第一个点砍点，砍掉的经常是最想去的那一个，剩下的日期还空着。
    这一步按片区重排：每天有一个主片区（当天点最多的那片），
    不属于主片区的点先找"主玩那片"的日期挪过去，没地方去才丢，
    并记进 `_district_drops`，成稿里如实告诉用户为什么没排。用户点名的点不动。
    """
    days = [d for d in (assignment.get("days") or []) if isinstance(d, dict)]
    if len(days) < 2:
        return assignment
    attr_map = {
        str(p["id"]): p
        for c in research.get("cities") or []
        for p in c.get("attractions") or []
    }

    def ids_of(day: dict[str, Any]) -> list[str]:
        return [
            str(x)
            for key in ("morning", "afternoon", "evening")
            for x in (day.get(key) or [])
        ]

    def district_of(pid: str) -> str:
        return str((attr_map.get(str(pid)) or {}).get("district") or "")

    if not any(district_of(pid) for day in days for pid in ids_of(day)):
        # 老数据 / 无片区标签的城市：退回几何重心兜底，总比不判好
        return _balance_by_centroid(assignment, research, req)

    pinned = pinned_ids(req)
    drops: list[str] = []

    def push(day: dict[str, Any], pid: str) -> None:
        for key in ("afternoon", "morning", "evening"):
            if len(day.get(key) or []) < 2:
                day[key] = list(day.get(key) or []) + [pid]
                return
        day["evening"] = list(day.get("evening") or []) + [pid]

    for _ in range(2):  # 挪走点会改变当天的主片区，再跑一轮收敛
        main: dict[int, str] = {}
        for day in days:
            counts = Counter(
                dis for dis in (district_of(pid) for pid in ids_of(day)) if dis
            )
            main[day.get("day")] = counts.most_common(1)[0][0] if counts else ""
        moved = False
        for day in days:
            home = main.get(day.get("day"))
            for key in ("morning", "afternoon", "evening"):
                for pid in list(day.get(key) or []):
                    dis = district_of(pid)
                    if not dis or dis == home or str(pid) in pinned:
                        continue
                    target = next(
                        (
                            other
                            for other in days
                            if other is not day
                            and main.get(other.get("day")) == dis
                            and len(ids_of(other)) < 3
                        ),
                        None,
                    )
                    day[key].remove(pid)
                    if target is not None:
                        push(target, str(pid))
                    else:
                        poi = attr_map.get(str(pid)) or {}
                        drops.append(str(poi.get("name") or pid))
                    moved = True
        if not moved:
            break

    # 同一片区被拆到两天时，别让一天挤 3 个、另一天只剩 1 个（三塔 2.5 小时后空转 5 小时）。
    # 从"挤"的那天挪最后一个点给"空"的那天，两天总点数不变。
    for _ in range(2):
        groups: dict[str, list[dict[str, Any]]] = {}
        for day in days:
            home = main.get(day.get("day")) or ""
            if home:
                groups.setdefault(home, []).append(day)
        merged = False
        for same in groups.values():
            if len(same) < 2:
                continue
            rich = max(same, key=lambda d: len(ids_of(d)))
            poor = min(same, key=lambda d: len(ids_of(d)))
            if rich is poor or len(ids_of(rich)) < 3:
                continue
            if len(ids_of(rich)) - len(ids_of(poor)) < 2:
                continue
            for key in ("evening", "afternoon", "morning"):
                pool = list(rich.get(key) or [])
                if len(pool) < 2:
                    continue
                pid = pool[-1]
                if pid in pinned:
                    continue
                rich[key].remove(pid)
                push(poor, pid)
                merged = True
                break
        if not merged:
            break

    if drops:
        assignment["_district_drops"] = list(dict.fromkeys(drops))[:6]
    return assignment


def _balance_by_centroid(
    assignment: dict[str, Any],
    research: dict[str, Any],
    req: dict[str, Any],
) -> dict[str, Any]:
    """没有片区标签时的几何兜底：离当天重心太远的点，挪走或丢掉。"""
    days = [d for d in (assignment.get("days") or []) if isinstance(d, dict)]
    attr_map = {
        str(p["id"]): p
        for c in research.get("cities") or []
        for p in c.get("attractions") or []
    }
    pinned = pinned_ids(req)
    drops: list[str] = []

    def ids_of(day: dict[str, Any]) -> list[str]:
        return [
            str(x)
            for key in ("morning", "afternoon", "evening")
            for x in (day.get(key) or [])
        ]

    for _ in range(2):
        centroids = {d.get("day"): _district_centroid(ids_of(d), attr_map) for d in days}
        moved = False
        for day in days:
            center = centroids.get(day.get("day"))
            if not center:
                continue
            for key in ("morning", "afternoon", "evening"):
                for pid in list(day.get(key) or []):
                    poi = attr_map.get(str(pid))
                    point = parse_location((poi or {}).get("location"))
                    if not point or str(pid) in pinned:
                        continue
                    gap = haversine_km(center, point)
                    if gap <= DISTRICT_PICK_KM:
                        continue
                    best: dict[str, Any] | None = None
                    best_gap = gap - DISTRICT_MOVE_GAIN_KM
                    for other in days:
                        if other is day or str(other.get("city")) != str(day.get("city")):
                            continue
                        other_center = centroids.get(other.get("day"))
                        if not other_center or len(ids_of(other)) >= 3:
                            continue
                        other_gap = haversine_km(other_center, point)
                        if other_gap < best_gap:
                            best, best_gap = other, other_gap
                    if best is not None:
                        day[key].remove(pid)
                        for target in ("afternoon", "morning", "evening"):
                            if len(best.get(target) or []) < 2:
                                best[target] = list(best.get(target) or []) + [str(pid)]
                                break
                        else:
                            best["evening"] = list(best.get("evening") or []) + [str(pid)]
                        moved = True
                        continue
                    day[key].remove(pid)
                    drops.append(str((poi or {}).get("name") or pid))
                    moved = True
        if not moved:
            break

    if drops:
        assignment["_district_drops"] = list(dict.fromkeys(drops))[:6]
    return assignment


def _next_play_anchor(
    day_plan: list[dict[str, Any]],
    assignment_days: list[dict[str, Any]],
    attr_map: dict[str, dict[str, Any]],
    idx: int,
    city_name: str,
) -> dict[str, Any] | None:
    """次日大致在哪一片：只在当天没排出任何活动（空日/纯返程）时，给住宿一个兜底锚点。"""
    if idx + 1 >= len(day_plan):
        return None
    nxt = day_plan[idx + 1]
    if str(nxt.get("city") or "") != str(city_name):
        return None  # 跨城转场，当晚仍住当前城市，不按次日锚点搬家
    a_next = _find_assignment_day(assignment_days, int(nxt["day"]), nxt["city"])
    points: list[tuple[float, float]] = []
    first_name = ""
    for key in ("morning", "afternoon", "evening"):
        for pid in (a_next.get(key) or []):
            poi = attr_map.get(str(pid))
            point = parse_location((poi or {}).get("location"))
            if point:
                points.append(point)
                if not first_name:
                    first_name = str(poi.get("name") or "")
    if not points:
        return None
    # 用次日的重心而不是"第一站"：真到了那天，点会被片区约束重排，
    # 拿模型原始顺序的第一个点当锚点，会锚到一个当天根本不去的地方。
    lng = sum(p[0] for p in points) / len(points)
    lat = sum(p[1] for p in points) / len(points)
    return {"point": (lng, lat), "name": first_name, "points": points}


def _last_stop(activities: list[dict[str, Any]]) -> tuple[float, float] | None:
    """当天最后停在哪：住宿贴着它，晚上不用再往回跑一趟。"""
    for act in reversed(activities):
        point = parse_location(act.get("location"))
        if point:
            return point
    return None


def _last_stop_name(activities: list[dict[str, Any]]) -> str:
    for act in reversed(activities):
        if parse_location(act.get("location")):
            return str(act.get("title") or "")
    return ""


def _pick_stay(
    req: dict[str, Any],
    city: dict[str, Any],
    a_day: dict[str, Any],
    groups: dict[str, list[dict[str, Any]]],
    hotel_map: dict[str, dict[str, Any]],
    cache: dict[str, dict[str, Any]],
    prev_stay: dict[str, Any] | None,
    anchor: dict[str, Any] | None,
    night_key: str,
) -> dict[str, Any] | None:
    """今晚住哪：贴着当天最后停的地方，同一片区连住，不天天搬行李。"""
    anchor_point = (anchor or {}).get("point")
    prev_point = parse_location((prev_stay or {}).get("location"))
    old_gap = (
        haversine_km(prev_point, anchor_point) if prev_point and anchor_point else None
    )
    if prev_stay and old_gap is not None and old_gap <= STAY_SAME_KM:
        return dict(prev_stay)  # 今天结束的地方还在这一片，接着住
    stay = _resolve_hotel(
        req,
        city,
        a_day.get("hotel"),
        hotel_map,
        cache,
        groups,
        anchor=anchor_point,
        cache_key=night_key,
    )
    # 换过去也没近多少就别折腾：搬一次行李（退房、寄存、重新入住）的成本是实打实的
    new_point = parse_location((stay or {}).get("location"))
    if prev_stay and old_gap is not None and new_point:
        if haversine_km(new_point, anchor_point) > old_gap - STAY_GAIN_KM:
            return dict(prev_stay)
    return stay


def _hotel_price(hotel: dict[str, Any] | None) -> float:
    """酒店的一晚价，字段名各数据源不一致，统一在这里取。"""
    hotel = hotel or {}
    for key in ("nightly_price", "price", "cost"):
        try:
            value = float(hotel.get(key) or 0)
        except (TypeError, ValueError):
            value = 0.0
        if value:
            return value
    return 0.0


def _hotels_within(city: dict[str, Any], cap: float) -> list[dict[str, Any]]:
    """按预算上限筛酒店；全超上限就返回最便宜的两家，总比没得住强。"""
    hotels = city.get("hotels") or []
    if not cap:
        return hotels
    affordable = [h for h in hotels if _hotel_price(h) and _hotel_price(h) <= cap]
    if affordable:
        return affordable
    return sorted(hotels, key=_hotel_price)[:2]


def _resolve_hotel(
    req: dict[str, Any],
    city: dict[str, Any],
    hotel_id: str | None,
    hotel_map: dict[str, dict[str, Any]],
    cache: dict[str, dict[str, Any]],
    groups: dict[str, list[dict[str, Any]]],
    anchor: tuple[float, float] | None = None,
    cache_key: str | None = None,
) -> dict[str, Any] | None:
    city_name = city.get("name", "")
    key = cache_key or city_name
    if key in cache:
        return cache[key]

    # 锚点默认是当天上午第一个点；换宿决策时改传"次日先玩的地方"
    base = anchor or parse_location((groups.get("上午") or [{}])[0].get("location"))
    candidate = hotel_map.get(str(hotel_id)) if hotel_id else None
    cap = float(req.get("_hotel_cap") or 0)
    if candidate and cap and _hotel_price(candidate) > cap:
        candidate = None  # 模型挑的酒店超了预算上限，按上限换一家
    # 风格下限：亲子/情侣/家庭/高端/摄影这类风格不接受明显低档房源。
    # 只有上限没有下限时，"高端"会被 ¥150 的青旅拿走（价格分只扣 4 分，评分高一点就翻盘）
    floor = float(_profile(req).get("hotel_floor") or 0)
    if candidate and floor and 0 < _hotel_price(candidate) < floor:
        candidate = None
    cand_pt = parse_location((candidate or {}).get("location"))
    # 模型挑的酒店只在它贴着锚点时才采纳，否则等于把"靠近次日动线"让位给模型的口味
    if (
        candidate
        and candidate.get("city") in (city_name, "")
        and (not base or (cand_pt and haversine_km(base, cand_pt) <= STAY_SAME_KM))
    ):
        picked = dict(candidate)
    else:
        pool = _hotels_within(city, cap)
        if floor:
            # 先剔掉低于风格下限的房源；剔完一家不剩就退回原池子（总比没得住强）
            decent = [h for h in pool if not _hotel_price(h) or _hotel_price(h) >= floor]
            pool = decent or pool
        picked = choose_hotel(pool, base, req)

    if not picked:
        band = _style(req).get("hotel_band") or [300, 600]
        placeholder = (band[0] + band[1]) / 2
        if cap:
            placeholder = min(placeholder, cap)
        picked = {
            "name": f"{city_name}市区舒适型酒店（待选）",
            "address": "入住前按预算与位置二次确认",
            "price": placeholder,
            "rating": None,
            "id": "",
            "reason": "高德未返回可用住宿，先给出预算带内的占位建议",
        }

    picked["nightly_price"] = float(picked.get("nightly_price") or picked.get("cost") or picked.get("price") or 0)
    if not picked["nightly_price"] and picked.get("location"):
        # 知识库补进来的住宿只有位置没有房价：按需求档位的价格带取中值兜底。
        # 不兜的话住宿成本会算成 0，预算结论、质检都会跟着失真。
        band = _style(req).get("hotel_band") or [300, 600]
        picked["nightly_price"] = float((band[0] + band[1]) / 2)
        if cap:
            picked["nightly_price"] = min(picked["nightly_price"], cap)
        note = f"房价未收录，按 ¥{picked['nightly_price']:.0f}/晚 估，入住前需核实"
        picked["reason"] = f"{picked.get('reason')}；{note}" if picked.get("reason") else note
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
    cache[key] = stay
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
    # 白天跑到远端时的回程成本，写进晚餐备注，让用户知道吃完还要开多久
    dinner_backtrack_km = 0.0
    dinner_backtrack_min = 0
    if dinner_anchor and hotel_point:
        back_km = haversine_km(dinner_anchor, hotel_point)
        # 直线距离判不出环湖：双廊到古城直线 24 km，实际绕海要 45 分钟。
        # 先看实测车程，没有缓存再按远郊均速估。
        back_min = 0
        if back_km > 5:
            try:
                leg = local_leg(
                    dinner_anchor, {"location": hotel_point}, people, req.get("travel_type", "")
                )
                back_min = int(leg.get("minutes") or 0)
            except Exception:  # noqa: BLE001 - 查不到就按几何估
                back_min = 0
            if not back_min:
                back_min = int(back_km / 30 * 60) + 8
        # 近处：晚饭锚回住处，吃完就回房，顺路。
        # 远端：还锚回住处，等于"先返程 40 分钟、再出门找饭吃"，凭空多一趟往返
        # ——这正是"18:30 回古城吃晚饭"被判跨岸折返的原因。此时留在原地吃完再返程。
        if back_min > 0 and back_min <= DINNER_BACKTRACK_MIN:
            dinner_anchor = hotel_point
        elif back_min > DINNER_BACKTRACK_MIN:
            dinner_backtrack_km = back_km
            dinner_backtrack_min = back_min

    # 餐标按风格硬卡上限：原来留了 1.5 倍松动，"亲子 ¥50-100"实际会选到人均 ¥165 的店
    prof = _profile(req)
    budget_range = prof["meal_band"]
    max_avg = float(budget_range[1] or 110)
    within_band = [f for f in (city.get("foods") or []) if float(f.get("cost") or 0) <= max_avg]
    food_pool = within_band if len(within_band) >= 4 else (city.get("foods") or [])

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

    # 先给晚餐挑：晚餐锚在住处周边，可选店本来就少（吃完就回房）；午餐在动线上，
    # 挑不到还有「途中简餐」兜底。反过来先挑午餐，会把住处附近唯一一家平价店占掉，
    # 晚餐只剩简餐——「白天就在古城、晚饭还得吃简餐」就是这么来的。
    for idx in (1, 0):  # 1=晚餐先挑，0=午餐后挑
        if picked[idx] is not None:
            continue
        anchor_pt = dinner_anchor if idx == 1 else lunch_anchor
        # 按排名往下找第一个「餐标内 + 动线 6 km 内」的店：只看第一名会把
        # 「排名第一但超餐标」的情况直接判成没餐厅，排第二的平价店明明可用
        for candidate in choose_meals(food_pool, anchor_pt, req, used_names=used):
            loc = parse_location(candidate.get("location"))
            if float(candidate.get("cost") or 0) > max_avg:
                continue
            if loc and anchor_pt and haversine_km(loc, anchor_pt) > 6:
                continue
            picked[idx] = candidate
            used.add(brand_of(candidate["name"]))
            break

    meals: list[dict[str, Any]] = []
    default_cost = prof["meal_band"]
    for idx, (slot, time_text, anchor_pt) in enumerate(
        (("午餐", "12:00-13:00", lunch_anchor), ("晚餐", "18:30-19:30", dinner_anchor))
    ):
        food = picked[idx]
        loc = parse_location((food or {}).get("location"))
        km = haversine_km(loc, anchor_pt) if loc and anchor_pt else 0.0
        # 15 公里外的店等于让用户专程去吃一顿：凑不出近的就如实写"就近简餐"，
        # 别把 15 公里算成"顺路"（质检会按动线折返判 P0）
        too_far = km > MEAL_MAX_KM
        if too_far:
            food = None  # 附近没有合适餐厅，不硬推荐 20 km 外的店
        avg = float((food or {}).get("cost") or (default_cost[0] if food is None else sum(default_cost) / 2))
        if food:
            why = "按当天动线就近选择，避免绕路" if km <= 6 else f"距当前景点约 {km:.1f} km，建议打车前往"
            # 用户说了口味，就在这一顿上写明白是照着口味挑的，否则看不出改过
            _diet = " ".join(str(x) for x in (req.get("dietary") or []))
            if _diet and any(
                w in _diet for w in ("吃辣", "爱吃辣", "能吃辣", "无辣不欢", "重辣", "重口", "麻辣", "微辣")
            ) and any(m in str(food.get("name") or "") + str(food.get("type") or "") for m in SPICY_MARKERS):
                why = f"按你的辣味偏好挑的；{why}"
            name = food.get("name") or ""
        else:
            why = "周边餐厅稀少或距离过远，建议在景区/车站附近简餐，或自备干粮"
            name = "景区/途中简餐（就近解决）" if idx == 0 else "住处周边简餐（就近解决）"
        if idx == 1 and dinner_backtrack_km:
            why = f"{why}；就地吃完再返程，餐后约 {dinner_backtrack_min} 分钟车程回住处"
        meals.append(
            {
                "slot": slot,
                "time": time_text,
                "name": name,
                "address": (food or {}).get("address", ""),
                # 高德坐标原样带出来：成稿里的餐厅要在规划台地图上打点
                "location": (food or {}).get("location", ""),
                "avg_cost": round(avg * people, 0),
                "unit_cost": round(avg, 0),
                "why": why,
                "poi_id": (food or {}).get("id", ""),
                # 餐厅到上一个景点的路上时间，插时间轴时用来留出交通，不然会出现
                # "12:35 从古城出发、12:45 到 8 公里外的农场餐厅"
                "leg_min": max(0, round(km * 2)) if food else 0,
            }
        )
    return meals


def _span(text: Any) -> tuple[int, int] | None:
    """"HH:MM-HH:MM" → (起, 止)，单位分钟。"""
    parts = str(text or "").split("-")
    if len(parts) != 2:
        return None
    try:
        left = [int(x) for x in parts[0].strip().split(":")]
        right = [int(x) for x in parts[1].strip().split(":")]
    except ValueError:
        return None
    if len(left) != 2 or len(right) != 2:
        return None
    return left[0] * 60 + left[1], right[0] * 60 + right[1]


def _trim_day(
    activities: list[dict[str, Any]], cap_minutes: int, keep_first: bool = True
) -> tuple[list[dict[str, Any]], list[str]]:
    """当天逛点累计时长压到 cap 以内，超出的点不排。

    按原顺序累加：主题点在前就先保住主题，后面塞不下的砍掉。放宽节奏最有体感的一招——
    4 小时苍山 + 3 小时古城在同一天，"轻松"就成了空话。
    keep_first=False 时连第一个点也砍（返程日：4 小时苍山压根不该出现在赶飞机那天）。
    """
    total = 0
    kept: list[dict[str, Any]] = []
    dropped: list[str] = []
    for act in activities:
        if act.get("kind") == "meal":
            kept.append(act)
            continue
        span = _span(act.get("time"))
        minutes = (span[1] - span[0]) if span else 60
        has_sight = any(a.get("kind") != "meal" for a in kept)
        if (has_sight or not keep_first) and total + minutes > cap_minutes:
            dropped.append(str(act.get("title") or ""))
            continue
        total += minutes
        kept.append(act)
    return kept, dropped


def _drop_late_pois(
    activities: list[dict[str, Any]], latest: str = "18:00"
) -> tuple[list[dict[str, Any]], list[str]]:
    """18:00 之后才开始的景点/寺庙，一律不排。

    高德很多寺庙、古镇类 POI 没有 open_time 字段，`_swap_overdue` 判不出闭门，
    结果排出"19:03 游本主庙""17:18 进喜洲古镇、19:48 才出来"这种到门口就关门的安排。
    夜游、夜市、演出、酒吧这类天生在晚上的点不在此列。
    """
    night_ok = ("夜市", "夜游", "演出", "酒吧", "灯光秀", "夜景", "星空", "篝火")
    limit = 0
    for i, ch in enumerate(latest.split(":")):
        limit += int(ch) * (60 if i == 0 else 1)

    def minutes(text: str) -> int | None:
        head = str(text or "").split("-")[0]
        try:
            hour, minute = head.split(":")[:2]
            return int(hour) * 60 + int(minute)
        except ValueError:
            return None

    kept: list[dict[str, Any]] = []
    dropped: list[str] = []
    for act in activities:
        if act.get("kind") == "meal" or any(k in str(act.get("title") or "") for k in night_ok):
            kept.append(act)
            continue
        start = minutes(act.get("time"))
        if start is not None and start >= limit:
            dropped.append(str(act.get("title") or ""))
            continue
        kept.append(act)
    return kept, dropped


def _drop_repeat_of_prev(
    activities: list[dict[str, Any]], prev_day: dict[str, Any], same_km: float = 3.0
) -> tuple[list[dict[str, Any]], list[str]]:
    """返程日别再排前一天刚去过的地方。

    模型会把"双廊古镇建筑和湖面（打卡点）"当新点排到最后一天，实际和前一天
    的"双廊古镇"是同一地址、相距 200 米：质检直接判 P0"景点重复"，
    而且它占掉的正是退房、取行李、赶车的时间。
    """
    def norm(title: str) -> str:
        text = str(title or "")
        text = re.sub(r"[（(][^）)]*[）)]", "", text)
        return re.sub(r"[\s·\-—]|打卡点|景点|景区", "", text)

    prev_titles = {
        norm(a.get("title"))
        for a in prev_day.get("activities") or []
        if a.get("kind") != "meal"
    }
    prev_pts = [
        p
        for p in (
            parse_location(a.get("location"))
            for a in prev_day.get("activities") or []
            if a.get("kind") != "meal"
        )
        if p
    ]
    kept: list[dict[str, Any]] = []
    dropped: list[str] = []
    for act in activities:
        if act.get("kind") == "meal":
            kept.append(act)
            continue
        here = parse_location(act.get("location"))
        repeat = norm(act.get("title")) in prev_titles or any(
            here and haversine_km(here, p) <= same_km for p in prev_pts
        )
        if repeat:
            dropped.append(str(act.get("title") or ""))
        else:
            kept.append(act)
    return kept, dropped


def _trim_return_day(
    activities: list[dict[str, Any]], cap_minutes: int = RETURN_DAY_MAX_MINUTES
) -> tuple[list[dict[str, Any]], list[str]]:
    """返程日白天逛点压到 cap 分钟以内：要退房、取行李、赶飞机，不能排满一天。

    按原顺序累加，超出的点直接不排——返程日的长耗时景点（如 4 小时的苍山）
    本来就不该出现在最后一天。
    """
    return _trim_day(activities, cap_minutes, keep_first=False)


def _trim_by_pace(
    activities: list[dict[str, Any]],
    prof: dict[str, Any],
    cap_minutes: int | None = None,
) -> tuple[list[dict[str, Any]], list[str]]:
    """按节奏上限压当天逛点的累计游览时长；返程日已压过，取两者更紧的。

    上限取"单日跨度 × 0.7"：跨度含吃饭与路上，只有约七成能用来逛。
    亲子 7 小时跨度 → 4.9 小时逛点；轻松 8 小时 → 5.5 小时；紧凑 12 小时 → 8.4 小时。
    以前这张表只按节奏写死，亲子与自由行同档，"少走路"实际上没落地。
    """
    span = int((prof or {}).get("span_max") or 600)
    cap = cap_minutes or max(180, int(span * 0.7))
    return _trim_day(activities, cap)


def _splice_meals(
    activities: list[dict[str, Any]], meals: list[dict[str, Any]]
) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    """把午饭/晚饭插进当天的时间轴。

    原先 meals 只挂在 day.meals 上，activities 里没有它：上午 10:21 结束、下午 16:22 才开始，
    这段在质检眼里就是"空档近 3.5 小时"，在用户眼里就是"中午没饭吃、餐厅也没落实"。
    插进去之后时间轴连续，餐厅也落到具体时段。
    """
    if not activities or not meals:
        return activities, meals

    merged = [dict(a) for a in activities]
    default_begin = {"午餐": 12 * 60, "晚餐": 18 * 60 + 30}
    default_gap = {"午餐": 45, "晚餐": 60}

    for meal in meals:
        slot = str(meal.get("slot") or "午餐")
        gap = default_gap.get(slot, 45)

        if slot == "午餐":
            pos = max((i for i, a in enumerate(merged) if a.get("period") == "上午"), default=-1) + 1
        else:
            pos = next(
                (i for i, a in enumerate(merged) if a.get("period") == "晚上"), len(merged)
            )

        prev_span = _span(merged[pos - 1].get("time")) if pos > 0 else None
        # 走到餐厅的时间：_build_meals 算过餐厅到上一个景点的距离，有就用它，没坐标再按 10 分钟
        walk = max(MEAL_WALK_MINUTES, int(meal.get("leg_min") or 0))
        begin = max(
            (prev_span[1] + walk) if prev_span else 0,
            default_begin.get(slot, 12 * 60),
        )
        next_span = _span(merged[pos].get("time")) if pos < len(merged) else None
        if next_span:
            # 塞不下就别硬插：挤出一条 20 分钟的"午餐"比没有更糟，质检也会判"用餐时间不合理"
            if next_span[0] - begin < MEAL_MIN_MINUTES:
                continue
            gap = min(gap, next_span[0] - begin)
        end = begin + gap

        merged.insert(
            pos,
            {
                "period": slot,
                "kind": "meal",
                "date": merged[0].get("date", ""),
                "time": f"{clock(begin)}-{clock(end)}",
                "title": f"{slot}：{meal.get('name') or '就近解决'}",
                "poi_id": meal.get("poi_id", ""),
                "city": merged[0].get("city", ""),
                "address": meal.get("address", ""),
                "duration_min": gap,
                "transport": "",
                "transport_cost": 0.0,
                "cost": 0.0,  # 餐费在 meals 里单独汇总，这里只占时间轴，避免重复计入门票
                "tips": meal.get("why", ""),
                "indoor": True,
                # 带上餐厅坐标：时间轴上的这顿饭也要在地图上落到餐厅位置
                "location": meal.get("location") or None,
                "tel": "",
                "open_time": "",
                "booking": "",
                "schedule_warnings": [],
                "sunset": "",
            },
        )
        meal["time"] = f"{clock(begin)}-{clock(end)}"

    return merged, meals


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


def _cheapest_option(options: list[dict[str, Any]] | None, mode: str = "") -> dict[str, Any] | None:
    """在往返候选里挑最便宜的一个；给了 mode 就只在该方式里挑。"""
    pool = [o for o in options or [] if isinstance(o, dict) and o.get("price_center")]
    if mode:
        same = [o for o in pool if str(o.get("mode") or "") == mode]
        pool = same or []
    return min(pool, key=lambda o: float(o.get("price_center") or 0)) if pool else None


def _budget_transport_mode(req: dict[str, Any], research: dict[str, Any]) -> tuple[str, str]:
    """预算吃紧时把大交通降一档：飞机 → 高铁。

    为什么只降飞机：高铁票价有 12306 口径、波动小；自驾的"过路费+油费"摊到人头会
    显得比高铁还便宜，但那是四人自驾的分摊数，拿来给两个人的行程省钱是假账。
    """
    lt = research.get("long_transport") or {}
    rec = lt.get("recommended") or {}
    if str(rec.get("mode") or "") != "飞机":
        return "", ""
    rail = _cheapest_option(lt.get("options") or [], "高铁")
    if not rail:
        return "", ""
    fly_price = float(rec.get("price_center") or 0)
    rail_price = float(rail.get("price_center") or 0)
    if not fly_price or rail_price >= fly_price:
        return "", ""
    people = int(req.get("people") or 2)
    save = round((fly_price - rail_price) * people * 2, -1)  # 往返，按人数摊
    hours = int(rail.get("duration_min") or 0) // 60
    return "高铁", f"大交通改高铁（往返约省 ¥{save:.0f}，单程约 {hours} 小时）"


def _long_transport(req: dict[str, Any], research: dict[str, Any], people: int) -> tuple[list[dict[str, Any]], float]:
    lt = research.get("long_transport") or {}
    items: list[dict[str, Any]] = []
    cost = 0.0

    out = lt.get("recommended")
    back = lt.get("return")
    forced = str(req.get("_transport_mode") or "")
    if forced:
        out = _cheapest_option(lt.get("options") or [], forced) or out
        back = _cheapest_option(lt.get("return_options") or [], forced) or back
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

    if req.get("cross_border"):
        # 跨境大交通只做国际航班口径：不写车次号、不给具体班次，明确"需按实际航班核价"
        for item in items:
            item["mode"] = "国际航班（估算）"
            note = str(item.get("note") or "").strip("；")
            item["note"] = (
                f"{note}；跨境需提前 3 小时到机场，含值机、出境边检与入境手续" if note
                else "跨境需提前 3 小时到机场，含值机、出境边检与入境手续"
            )
            item.pop("train", None)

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


STAY_CLAIM = re.compile(r"住(?!宿)\s*([^，。；;\s]{2,8}?)(?:一晚|一夜|1晚|两晚)?")
# "第三晚起换宿双廊" 这类换宿声明，要和真实酒店字段对账
SWITCH_STAY_CLAIM = re.compile(r"(换宿|改住|移住|搬到|换到)\s*([^，。；;\s]{2,10})")
# 真换过宿，"三晚统一住 X" 就是假话
UNIFIED_STAY_CLAIM = re.compile(r"(统一住|统一订|连住|均住|都住|全程住|一直住|不搬行李|不用搬行李)")
# 实际规则是"跟着当天收尾的地方"，模型爱写"跟着次日走"——换宿那晚会差一个片区
NEXT_DAY_STAY = re.compile(r"住宿[^，。；]{0,10}(?:跟着|按|跟着)?次[日天][^，。；]{0,10}(?:走|排|安排)")
# "全程避开双廊、理想邦" 这类声称，要和真实行程对账
AVOID_CLAIM = re.compile(r"(避开|不去|不排|绕开|放弃|舍去|跳过)([^，,。；;]{0,30})")


def _drop_false_avoid(text: str, titles: list[str]) -> str:
    """summary 写"全程避开双廊、理想邦"，行程里却排上了——这种自相矛盾比不写更糟。

    只动文案：把行程里其实去了的点从"避开"清单里划掉；全被划掉就连这半句话一起删。
    """
    if not text or not titles:
        return text
    blob = "".join(titles)

    def _fix(match: re.Match[str]) -> str:
        head, body = match.group(1), match.group(2)
        items = [x.strip() for x in re.split(r"[、/]", body) if x.strip()]
        keep = [
            item
            for item in items
            if not (item[: min(3, len(item))] and item[: min(3, len(item))] in blob)
        ]
        if not keep:
            return ""
        return head + "、".join(keep)

    return AVOID_CLAIM.sub(_fix, text)


BUDGET_CLAIM = re.compile(r"控制在\s*[¥￥]?\s*[\d,]+(?:\.\d+)?\s*元?\s*(?:以内|内|左右|左右内)?")


def _drop_budget_claims(text: str) -> str:
    """删掉"总花费控制在 X 元内"这类话：真超预算时它就是个假承诺。

    只在撑不住预算的那一版调用——算下来确实没超，这句话反而是对的，删了可惜。
    """
    if not text:
        return text
    parts = re.split(r"([，,。；;])", text)
    kept: list[str] = []
    dropped = False
    for idx in range(0, len(parts), 2):
        seg = parts[idx]
        sep = parts[idx + 1] if idx + 1 < len(parts) else ""
        if BUDGET_CLAIM.search(seg):
            dropped = True
            continue
        kept.append(seg + sep)
    cleaned = "".join(kept).strip("，,；; ")
    if dropped and cleaned and not cleaned.endswith(("。", "！")):
        cleaned += "。"
    return cleaned


def _fallback_summary(days_out: list[dict[str, Any]]) -> str:
    """按真实排到的片区拼一句摘要，别让摘要栏空着。"""
    parts = [
        f"D{d.get('day')} {d.get('theme')}"
        for d in days_out
        if str(d.get("theme") or "") and d.get("theme") != "退房返程"
    ]
    if not parts:
        return "按你的节奏排好的行程，具体动线见下方每日安排。"
    return "按片区逐日推进：" + "；".join(parts[:4]) + "。"


def _sanitize_summary(summary: str, days_out: list[dict[str, Any]]) -> str:
    """删掉跟真实行程打架的句子：模型爱写"专程住沙溪一晚"（房还订在大理），
    也爱写"全程避开双廊"（结果当天就排了双廊）。"""
    text = str(summary or "").strip()
    if not text:
        return text
    # 住宿的实际规则是"跟着当天收尾的地方"，模型爱写"跟着次日游玩走"；
    # 两种说法在换宿那晚会差一个片区，质检会当成"说一套做一套"直接判 P0
    text = NEXT_DAY_STAY.sub("住宿跟当天收尾的地方走", text)
    # 先对账"避开"清单——这一步不依赖住宿信息
    titles = [
        str(a.get("title") or "")
        for d in days_out
        for a in (d.get("activities") or [])
        if a.get("kind") != "meal"
    ]
    text = re.sub(r"\s{2,}", " ", _drop_false_avoid(text, titles)).strip()

    stay_cities = {
        str((d.get("hotel") or {}).get("city") or "") for d in days_out if d.get("hotel")
    }
    if not stay_cities:
        return text
    parts = re.split(r"([，,。；;])", text)
    kept: list[str] = []
    dropped = False
    # 酒店名 + 地址拼起来：换宿声明里的地名（双廊/海东）得真的出现在某晚住宿里
    stay_blob = "".join(
        f"{str((d.get('hotel') or {}).get('name') or '')}{str((d.get('hotel') or {}).get('address') or '')}"
        for d in days_out
        if d.get("hotel")
    )
    stay_names = {
        str((d.get("hotel") or {}).get("name") or "") for d in days_out if d.get("hotel")
    } - {""}
    for idx in range(0, len(parts), 2):
        seg = parts[idx]
        sep = parts[idx + 1] if idx + 1 < len(parts) else ""
        # 真换宿了就不能再写"三晚统一住"：质检会拿这句和酒店字段对账，直接判 P0
        if len(stay_names) > 1 and UNIFIED_STAY_CLAIM.search(seg):
            dropped = True
            continue
        sw = SWITCH_STAY_CLAIM.search(seg)
        if sw:
            claimed = sw.group(2).strip()
            key = claimed[:2]
            if key and key not in stay_blob:
                dropped = True
                continue
        match = STAY_CLAIM.search(seg)
        if match:
            claimed = match.group(1).strip()
            matched = any(c and (claimed in c or c in claimed) for c in stay_cities)
            # city 粒度太粗（都叫"大理"）：再看酒店名/地址里有没有这个地名
            if not matched and stay_blob:
                matched = claimed[:2] in stay_blob
            if claimed and not matched:
                dropped = True
                continue
        kept.append(seg + sep)
    cleaned = "".join(kept).strip("，,。；; ")
    if dropped and cleaned and not cleaned.endswith(("。", "！")):
        cleaned += "。"
    return cleaned


def _budget_note(fit: dict[str, Any]) -> str:
    """超预算时给出可执行的三个选项；压不到预算内就别装作压到了。"""
    if not fit.get("over"):
        return ""
    total = float(fit.get("total") or 0)
    budget = float(fit.get("user_budget") or 0)
    if not budget:
        return ""
    gap = float(fit.get("gap") or (total - budget))
    pct = gap / budget * 100
    return (
        f"预算缺口 ¥{gap:.0f}（预计 ¥{total:.0f}，超出预算 {pct:.0f}%），当前方案压不到 ¥{budget:.0f} 以内。"
        f"可选：把预算提到 ¥{total:.0f} 左右 / 砍掉 1 天行程 / 换更近的目的地或错峰出行。"
    )


def _assumptions(req: dict[str, Any], research: dict[str, Any], over: bool, fit: dict[str, Any] | None = None) -> list[str]:
    items = [
        "机票/高铁票价为区间估算，出行前请在 12306、飞猪或航司官网按实际日期核实并锁价。",
        "门票、开放时间、预约要求来自公开信息与模型补充，最终以景区官方渠道为准。",
        "住宿价格为查询日参考价，节假日可能上浮，建议选择可免费取消的房型。",
        "行程按每日 09:00 前后开始排布，抵达日/返程日请按实际交通时间整体平移。",
    ]
    if req.get("cross_border"):
        countries = "、".join(req.get("countries") or []) or "目的地国家"
        items.insert(0, f"跨境行程：签证、入境与检疫政策未接入实时数据，请以{countries}驻华使领馆或移民局官网为准。")
        items.insert(1, "国际航班按距离估算时长与价格，未含中转与行李额差异，出票前需按实际班次核价。")
    if req.get("start_date") and not req.get("notes"):
        items.append(f"出发日期按 {req.get('start_date')} 计算，如日期变化需重新核对天气与票价。")
    if over:
        item = _budget_note(fit or {}) or "当前总预算高于用户预算 5% 以上，建议降档住宿或减少收费景点。"
        items.insert(0, item)
    if research.get("errors"):
        items.append("部分城市数据获取失败：" + "；".join(research["errors"][:3]))
    return items


def build_framework_draft(req: dict[str, Any], research: dict[str, Any]) -> dict[str, Any]:
    """跨境框架版行程：只排日期与城市，不编境外景点。

    境外城市没有接入 POI 数据源，硬凑景点就是编造。这里给出可直接拿去继续加工的骨架：
    日期、城市、国际交通口径、跨境清单，并明确标注 framework=True。
    """
    cities = [str(c) for c in (req.get("destinations") or [])]
    dates = trip_dates(str(req.get("start_date") or ""), int(req.get("days") or 3))
    days: list[dict[str, Any]] = []
    for idx, date_str in enumerate(dates):
        slot = min(len(cities) - 1, int(idx * len(cities) / max(1, len(dates)))) if cities else 0
        city = cities[slot] if cities else ""
        days.append(
            {
                "day": idx + 1,
                "date": date_str,
                "city": city,
                "theme": "跨境框架日",
                "weather": "境外天气未接入，出行前查询当地气象服务",
                "activities": [],
                "meals": [],
                "hotel": None,
                "notes": "境外城市：景点、餐厅与住宿待接入当地数据源后补排；先按本日城市安排交通与入住。",
                "day_cost": 0.0,
            }
        )

    long_transport: list[dict[str, Any]] = []
    origin = str(req.get("origin") or "")
    if cities:
        long_transport = [
            {
                "leg": f"{origin} → {cities[0]}",
                "mode": "国际航班（估算）",
                "detail": "按航线距离估算，需按实际航班核价",
                "price": "待核价",
                "note": "跨境需提前 3 小时到机场，含值机、出境边检与入境手续",
            },
            {
                "leg": f"{cities[-1]} → {origin}",
                "mode": "国际航班（估算）",
                "detail": "返程按去程同档估算，班次以出行日为准",
                "price": "待核价",
                "note": "预留入境与转机时间，跨时区注意到达日期",
            },
        ]

    data: dict[str, Any] = {
        "title": f"{'、'.join(cities) or '跨境'} {req.get('days')}天框架行程",
        "summary": "跨境框架版：城市与日期已定，景点与住宿待接入当地数据源补全。",
        "framework": True,
        "requirements": req,
        "days": days,
        "long_transport": long_transport,
        "local_transport": [],
        "budget": {},
        "total_cost": 0.0,
        "per_person": 0.0,
        "budget_fit": {"user_budget": req.get("budget"), "total": 0.0, "over": False, "gap": None},
        "tips": [],
        "packing": [],
        "pitfalls": [],
        "booking_checklist": [],
        "emergency": _emergency(research),
        "sources": ["跨境框架：未接入境外 POI 与航班实时数据"],
        "assumptions": _assumptions(req, research, False),
        "destination_names": cities,
        "data_quality": {"attractions": 0, "with_ticket": 0, "with_open_time": 0, "source": "跨境框架"},
    }
    try:
        validated = Itinerary.model_validate(data).model_dump()
        validated.update(
            {
                "per_person": 0.0,
                "budget_fit": data["budget_fit"],
                "destination_names": cities,
                "data_quality": data["data_quality"],
                "framework": True,
            }
        )
        return validated
    except Exception:  # noqa: BLE001 - 框架版字段缺失也不该让整条流水线挂掉
        return data


# ------------------------------------------------------------------ 节点入口
def _hotel_cap_for(req: dict[str, Any], draft: dict[str, Any]) -> float:
    """超预算时反算住宿每晚上限：把缺口摊到每间每晚，从当前均价里扣掉。

    不能一拍脑袋给个"经济型 ¥200"，得看这趟到底差多少——差 300 和差 3000，
    能承受的降幅完全不一样，降过头会把明明能住得舒服的行程压成青旅。
    """
    budget = float(req.get("budget") or 0)
    total = float(draft.get("total_cost") or 0)
    if not budget or total <= budget * 1.02:
        return 0.0
    days = draft.get("days") or []
    nights = int(req.get("nights") or 0) or max(1, len(days) - 1)
    rooms = max(1, math.ceil(int(req.get("people") or 2) / 2))
    prices = [_hotel_price(d.get("hotel")) for d in days if (d.get("hotel") or {}).get("price")]
    prices = [p for p in prices if p]
    if not prices:
        return 0.0
    avg = sum(prices) / len(prices)
    cap = avg - (total - budget * 0.98) / max(1, nights * rooms)
    if cap >= avg:
        return 0.0
    return round(max(120.0, cap), -1)


def _adapt_to_budget(
    req: dict[str, Any],
    research: dict[str, Any],
    assignment: dict[str, Any],
    day_plan: list[dict[str, Any]],
    draft: dict[str, Any],
    trace: list[str],
) -> dict[str, Any]:
    """按用户预算把方案降档重排；返回最终稿。

    降档顺序是"先动可逆的、再动体验的"：大交通（只是换成另一种走法）→ 住宿档次
    （同一片区换个更便宜的落脚点）。每一步都比上一版便宜才采纳，不便宜就保持原样，
    免得为了"看起来努力了"把行程改差。门票不在这里动——把用户想看的点砍掉，
    比多花两百块更伤人，那属于该在对话里问的事。
    """
    budget = float(req.get("budget") or 0)
    if not budget:
        return draft

    def _rework(req_next: dict[str, Any]) -> dict[str, Any] | None:
        next_draft = materialize(req_next, research, copy.deepcopy(assignment), day_plan)
        next_draft.pop("_route_trace", None)
        return next_draft

    levers: list[str] = []
    current = draft
    if float(current.get("total_cost") or 0) > budget * 1.05:
        mode, note = _budget_transport_mode(req, research)
        if mode:
            cheaper = _rework({**req, "_transport_mode": mode})
            if cheaper and float(cheaper.get("total_cost") or 0) < float(current.get("total_cost") or 0):
                current = cheaper
                levers.append(note)
                trace.append(f"[planner] 预算自适应：{note}")

    if float(current.get("total_cost") or 0) > budget * 1.05:
        cap = _hotel_cap_for(req, current)
        if cap:
            cheaper = _rework({**req, "_hotel_cap": cap})
            if cheaper and float(cheaper.get("total_cost") or 0) < float(current.get("total_cost") or 0):
                current = cheaper
                levers.append(f"住宿改到 ¥{cap:.0f}/晚以内")
                trace.append(f"[planner] 预算自适应：住宿改到 ¥{cap:.0f}/晚以内")

    if not levers:
        return current

    prefix = f"为贴合 ¥{budget:.0f} 预算：{'；'.join(levers)}。"
    current["summary"] = f"{prefix}{current.get('summary') or ''}"
    current["assumptions"] = [prefix, *(current.get("assumptions") or [])]
    current["budget_tradeoffs"] = levers
    total = float(current.get("total_cost") or 0)
    if total <= budget * 1.05:
        trace.append(f"[planner] 降档后总价 ¥{total:.0f}，落在预算内")
    else:
        trace.append(f"[planner] 降档后仍超预算 ¥{total - budget:.0f}，需要动天数或目的地")
    return current


def run(state: dict[str, Any]) -> dict[str, Any]:
    req = normalize_requirements(state.get("requirements") or {})
    research = state.get("research") or {}
    if not research.get("cities"):
        return {"trace": ["[planner] 缺少目的地数据，无法编排"], "requirements": req}

    if req.get("cross_border") and not any(
        c.get("attractions") for c in research.get("cities") or []
    ):
        draft = build_framework_draft(req, research)
        return {
            "draft": draft,
            "requirements": req,
            "trace": [
                "[planner] 境外目的地未接入 POI 数据源，输出跨境框架版（日期+城市+国际交通+清单）"
            ],
            # 框架版是"能力不足但仍有产出"，必须标降级：否则轨迹里它和正常出稿一样是 ok，
            # 回归时看不出跨境行程其实没排景点
            "degraded": True,
            "degraded_reason": "跨境目的地未接入境外 POI 数据源，只输出日期/城市/国际交通框架",
        }

    day_plan = allocate_days(req, research)
    candidates = build_candidates(req, research)
    feedback = (state.get("review") or {}).get("issues") or []
    previous = (state.get("draft") or {}).get("_assignment")

    frame_text = " / ".join(f"D{frame['day']} {city_short(frame['city'])}" for frame in day_plan)
    trace: list[str] = [f"[planner] 每日城市框架：{frame_text}"]

    assignment = call_planner(req, candidates, day_plan, feedback, previous)
    previous_draft = state.get("draft") or {}
    degraded_reason = ""
    if not assignment or not assignment.get("days"):
        if previous and previous_draft and feedback:
            day_plan = previous_draft.get("_day_plan") or day_plan
            assignment = repair_assignment(previous, previous_draft, feedback)
            trace.append("[planner] 模型修订不可用，按质检意见自动修复上一版（去重/减负/降住宿）")
            degraded_reason = "模型修订未返回可用排程，按质检意见自动修复上一版"
        else:
            assignment = fallback_assignment(req, research, day_plan)
            trace.append("[planner] 模型编排失败，使用确定性排程（高分景点就近分配）")
            degraded_reason = "模型编排未返回可用排程，改用确定性排程"

    # 校验并补齐日程
    assignment["days"] = _normalize_days(assignment.get("days") or [], day_plan, research, req)
    # 用户点名的"第 N 天去 X"优先级最高，覆盖模型排出来的结果
    assignment["days"] = apply_day_focus(assignment["days"], req)
    # 排之前先归片区：一天横跨两个湖岸的，点挪走或丢掉（点名的不动）
    assignment = _balance_districts(assignment, research, req)
    if assignment.get("_district_drops"):
        trace.append(
            f"[planner] 跨片区未排：{'、'.join(assignment['_district_drops'])}"
            "（同一天不安排隔湖/隔山的点）"
        )
    if req.get("_day_focus_names"):
        locked = "、".join(
            f"D{k} {v}" for k, v in (req.get("_day_focus_names") or {}).items()
        )
        trace.append(f"[planner] 按用户点名锁定：{locked}")
    draft = materialize(req, research, assignment, day_plan)
    trace.extend(draft.pop("_route_trace", []) or [])

    # -------- 预算自适应：超了就按"大交通 → 住宿"的顺序降一档，再落一次稿 --------
    # 为什么降完要重排而不是只改数字：换了交通方式会改当天到离时间，换了酒店会改
    # 当天收尾片区，费用必须由同一套排程规则重算，光改一行预算表就是假账。
    draft = _adapt_to_budget(req, research, assignment, day_plan, draft, trace)

    trace.append(
        f"[planner] 生成 {len(draft.get('days', []))} 天行程，总费用 ¥{draft.get('total_cost', 0):.0f}"
        f"（人均 ¥{draft.get('per_person', 0):.0f}）"
    )
    return {
        "draft": draft,
        "trace": trace,
        "degraded": bool(degraded_reason),
        "degraded_reason": degraded_reason,
    }


def _farthest_km(
    groups: dict[str, list[dict[str, Any]]], origin: tuple[float, float] | None
) -> float:
    if not origin:
        return 0.0
    distances = [
        haversine_km(origin, p.get("location"))
        for key in ("上午", "下午", "晚上")
        for p in groups.get(key) or []
        if parse_location(p.get("location"))
    ]
    return max(distances) if distances else 0.0


def _farthest_name(
    groups: dict[str, list[dict[str, Any]]], origin: tuple[float, float] | None
) -> str:
    best, best_km = "", 0.0
    if not origin:
        return best
    for key in ("上午", "下午", "晚上"):
        for p in groups.get(key) or []:
            point = parse_location(p.get("location"))
            if not point:
                continue
            km = haversine_km(origin, point)
            if km > best_km:
                best, best_km = str(p.get("name") or ""), km
    return best


def _prune_far_groups(
    groups: dict[str, list[dict[str, Any]]],
    city: dict[str, Any],
    hotel_point: tuple[float, float] | None,
    max_km: float = 55.0,
    pinned: set[str] | None = None,
    center_override: tuple[float, float] | None = None,
    keep_one: bool = True,
) -> dict[str, list[dict[str, Any]]]:
    """删除同一天里明显过远的景点（例如市区 1 天还想跑 70 km 外的石林）。

    用户点名的点不删——他就是想专程去一趟，剪掉等于没听指令。
    """
    pinned = pinned or set()
    center = center_override or parse_location(city.get("center")) or hotel_point
    total = sum(len(groups.get(k) or []) for k in ("上午", "下午", "晚上"))
    if total <= 1:
        return groups

    pruned: dict[str, list[dict[str, Any]]] = {"上午": [], "下午": [], "晚上": []}
    for period in ("上午", "下午", "晚上"):
        prev = (pruned["下午"] or pruned["上午"] or [None])[-1]
        prev_loc = parse_location(prev.get("location")) if prev else hotel_point
        for poi in groups.get(period) or []:
            locked = str(poi.get("id")) in pinned
            if not locked and center and haversine_km(center, poi.get("location")) > max_km:
                continue
            if period == "晚上" and total > 2 and prev_loc and not locked:
                if haversine_km(prev_loc, poi.get("location")) > 15:
                    continue
            pruned[period].append(poi)

    # 全被剪光说明这天本来就是远郊日（例如从敦煌市区去 70 km 外的玉门关）。
    # 宁可留一个远点，也不要交出一个"有主题、没活动"的空白日——
    # 评估里两次跑出空白天都是这个原因，用户看到的是"第 4 天什么都没有"。
    if total and keep_one and not any(pruned.values()):
        for period in ("上午", "下午", "晚上"):
            if groups.get(period):
                pruned["上午"] = [dict(groups[period][0])]
                break
    return pruned


_NEXT_REF = re.compile(r"(明天|次日|第二天)")


def _drop_false_next_claims(days: list[dict[str, Any]]) -> None:
    """次日并没有去 X，就别在今天的提示里写"明天去 X"。

    模型写 tips 是按"计划"写的；成排时那个点被片区/开放时间剔掉了，提示却留着，
    质检会当成"说了没做"直接判 P0（"摘要说第四天去双廊，实际没去"）。
    """
    for index, day in enumerate(days):
        text = str(day.get("notes") or "")
        if not text:
            continue
        later = " ".join(
            str(a.get("title") or "")
            for other in days[index + 1 :]
            for a in (other.get("activities") or [])
            if a.get("kind") != "meal"
        )
        kept: list[str] = []
        for sentence in re.split(r"(?<=[。；])", text):
            if _NEXT_REF.search(sentence):
                if not later:  # 后面几天什么都没排，谈不上"明天去"
                    continue
                names = re.findall(r"(?:去|到|前往|走)([\u4e00-\u9fa5]{2,6})", sentence)
                if names and not any(name[:2] in later for name in names):
                    continue
            kept.append(sentence)
        day["notes"] = "".join(kept).strip()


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


def _swap_overdue(
    activities: list[dict[str, Any]],
    groups: dict[str, list[dict[str, Any]]],
    city: dict[str, Any],
    used_attrs: set[str],
    hotel_point: Any,
    pace: str,
    people: int,
    travel_type: str,
    date_str: str,
) -> tuple[list[dict[str, Any]], float | None, str]:
    """排完发现有点已过闭馆时间：换一个同城候补点，换不掉就交给质检。

    为什么要在排程阶段处理：质检能把它升级成 P0，但重排走的是模型（`call_planner`
    拿到的是问题文本，看不到"这个点 18:00 关门"的原数据），模型很可能照排。
    宁可在这里先换掉，把 P0 消灭在产生之前。
    """
    bad = next(
        (
            a
            for a in activities
            if any(
                "已过开放结束" in str(w) or "距闭门不足" in str(w)
                for w in (a.get("schedule_warnings") or [])
            )
        ),
        None,
    )
    if not bad or not hotel_point:
        return activities, None, ""

    period = str(bad.get("period") or "下午")
    same_day = {
        p.get("name") for k in ("上午", "下午", "晚上") for p in (groups.get(k) or [])
    }
    anchor = parse_location(hotel_point)
    candidates = [
        p
        for p in (city.get("attractions") or [])
        if p.get("id") not in used_attrs
        and p.get("name") not in same_day
        and p.get("location")
        and anchor
        and haversine_km(anchor, parse_location(p.get("location"))) <= 25
    ]
    if not candidates:
        return activities, None, ""
    # 同片区优先：换个点在另一片，等于把"一天一片"又破了
    pledge_poi = next(
        (p for p in (groups.get(period) or []) if p.get("name") == bad.get("title")), None
    )
    home = str((pledge_poi or {}).get("district") or "")
    candidates.sort(
        key=lambda p: (str(p.get("district") or "") != home, -float(p.get("score") or 0))
    )

    pledge = groups.get(period) or []
    index = next(
        (i for i, p in enumerate(pledge) if p.get("name") == bad.get("title")), None
    )
    if index is None:
        return activities, None, ""

    new_groups = {k: list(groups.get(k) or []) for k in ("上午", "下午", "晚上")}
    replacement = candidates[0]
    new_groups[period][index] = replacement

    try:
        acts, cost = build_day_activities(
            {
                "morning": new_groups["上午"],
                "afternoon": new_groups["下午"],
                "evening": new_groups["晚上"],
            },
            hotel_point,
            pace,
            people,
            travel_type,
            date_str,
        )
    except Exception:  # noqa: BLE001 - 换点失败就当没换过
        return activities, None, ""

    # 换了还是超时就不要换：两个都去不了的话，留原来的更符合用户预期
    def _late(items: list[dict[str, Any]]) -> bool:
        return any(
            "已过开放结束" in str(w) or "距闭门不足" in str(w)
            for a in items
            for w in (a.get("schedule_warnings") or [])
        )

    if _late(acts):
        # 换进来的点同样装不下（下午尾巴就这么长）：这个时段留白，
        # 排一个"到了就关门"的点，不如让用户早点回酒店
        new_groups[period] = [
            p for p in new_groups[period] if p.get("name") != replacement.get("name")
        ]
        try:
            acts2, cost2 = build_day_activities(
                {
                    "morning": new_groups["上午"],
                    "afternoon": new_groups["下午"],
                    "evening": new_groups["晚上"],
                },
                hotel_point,
                pace,
                people,
                travel_type,
                date_str,
            )
        except Exception:  # noqa: BLE001
            return activities, None, ""
        for key in ("上午", "下午", "晚上"):
            groups[key] = new_groups[key]
        return acts2, cost2, f"「{bad.get('title')}」（换点也赶不上，已留白）"

    for key in ("上午", "下午", "晚上"):
        groups[key] = new_groups[key]
    used_attrs.add(str(replacement.get("id")))
    return acts, cost, f"「{bad.get('title')}」"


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
    by_title: dict[str, dict[str, Any]] = {}
    for d in draft.get("days", []):
        for a in d.get("activities", []):
            if a.get("poi_id"):
                info[str(a["poi_id"])] = a
            if a.get("title"):
                by_title.setdefault(str(a["title"]), a)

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

    # 4) 开放时间冲突（闭馆/已过闭馆时间）：直接剔掉这个点，别让用户白跑
    #    没有 poi_id 的点（语料补充点、框架点）按标题兜底，否则这类点永远剔不掉，
    #    质检每轮都报同一条 P0，直到撞上 max_revisions 上限。
    blocked_ids: set[str] = set()
    blocked_titles: set[str] = set()
    for d in draft.get("days", []):
        for a in d.get("activities", []):
            warned = any(
                k in str(w)
                for w in (a.get("schedule_warnings") or [])
                for k in ("已过开放结束", "固定闭馆日")
            )
            if not warned:
                continue
            if a.get("poi_id"):
                blocked_ids.add(str(a["poi_id"]))
            elif a.get("title"):
                blocked_titles.add(str(a["title"]))
    if blocked_ids or blocked_titles:

        def _blocked(pid: str) -> bool:
            if pid in blocked_ids or pid in blocked_titles:
                return True
            act = info.get(pid) or by_title.get(pid) or {}
            title = str(act.get("title") or "")
            return bool(title and title in blocked_titles)

        for d in days:
            for key in ("morning", "afternoon", "evening"):
                d[key] = [pid for pid in d.get(key) or [] if not _blocked(str(pid))]

    # 5) 预算超支：从景点最多的两天里，各去掉一个最贵的收费景点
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
