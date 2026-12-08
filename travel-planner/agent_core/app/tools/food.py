"""美食与体验推荐：顺路、按口味偏好过滤。"""

from __future__ import annotations

from typing import Any

from app.utils.geo import haversine_km

SPICY_MARKERS = ("川菜", "湘菜", "火锅", "麻辣", "串串", "烧烤", "干锅", "江湖菜", "辛")
VEG_MARKERS = ("素", "斋", "蔬", "轻食", "沙拉")
HALAL_MARKERS = ("清真", "回民", "兰州拉面", "牛肉面")


def score_food(
    poi: dict[str, Any],
    anchor: tuple[float, float] | None,
    requirements: dict[str, Any],
    meal_budget: tuple[float, float] | None = None,
) -> float:
    rating = float(poi.get("rating") or 4.0)
    score = (rating / 5.0) * 35
    text = " ".join(str(poi.get(k) or "") for k in ("name", "type", "tag", "business_area"))
    taboos = " ".join(requirements.get("dietary") or [])

    if "不吃辣" in taboos or "清淡" in taboos:
        if any(m in text for m in SPICY_MARKERS):
            score -= 22
    # 反向偏好：说了"想吃辣"就得把川湘火锅往前提，否则重排还是原来那批清淡馆子
    wants_spicy = any(
        k in taboos for k in ("吃辣", "爱吃辣", "能吃辣", "无辣不欢", "重辣", "重口", "麻辣")
    )
    if wants_spicy and "不吃辣" not in taboos and "清淡" not in taboos:
        score += 26 if any(m in text for m in SPICY_MARKERS) else -12
    elif "微辣" in taboos and "不吃辣" not in taboos:
        score += 12 if any(m in text for m in SPICY_MARKERS) else -4
    if "素食" in taboos:
        score += 8 if any(m in text for m in VEG_MARKERS) else -25
    if "清真" in taboos:
        score += 10 if any(m in text for m in HALAL_MARKERS) else -30

    if anchor:
        dist = haversine_km(anchor, poi.get("location"))
        poi["distance_km_anchor"] = round(dist, 1)
        score += max(0, 20 - dist * 2.2)

    cost = poi.get("cost")
    if cost and meal_budget:
        if meal_budget[0] <= cost <= meal_budget[1]:
            score += 18
        elif cost > meal_budget[1]:
            score += max(0, 18 - (cost - meal_budget[1]) / max(meal_budget[1], 1) * 10)

    # 本地特色优先：名字含本地菜系/小吃
    local_markers = ("小吃", "米线", "火锅", "面", "私房菜", "老字号", "本地", "特色", "烧烤", "夜市")
    hits = [m for m in local_markers if m in text]
    poi["local_tags"] = hits[:3]
    score += min(12, len(hits) * 4)
    return score


def rank_foods(
    foods: list[dict[str, Any]],
    anchor: tuple[float, float] | None,
    requirements: dict[str, Any],
    limit: int = 6,
) -> list[dict[str, Any]]:
    from app.config import settings

    travel_type = requirements.get("travel_type", "自由行")
    style = settings.styles.get(travel_type) or settings.styles.get("_default") or {}
    meal_budget = tuple(style.get("meal_budget") or [60, 110])
    scored = []
    for poi in foods:
        if not poi.get("name"):
            continue
        item = dict(poi)
        item["score"] = round(score_food(item, anchor, requirements, meal_budget), 1)
        scored.append(item)
    scored.sort(key=lambda x: x.get("score", 0), reverse=True)
    out = scored[:limit]
    for item in out:
        item["reason"] = _food_reason(item, requirements)
    return out


def _food_reason(item: dict[str, Any], requirements: dict[str, Any]) -> str:
    bits = []
    if item.get("rating"):
        bits.append(f"评分 {item['rating']}")
    if item.get("cost"):
        bits.append(f"人均 ¥{item['cost']:.0f}")
    if item.get("local_tags"):
        bits.append("本地特色：" + "、".join(item["local_tags"]))
    if item.get("distance_km_anchor") is not None:
        bits.append(f"距当前景点约 {item['distance_km_anchor']:.1f} km")
    taboos = requirements.get("dietary") or []
    if taboos:
        bits.append("已考虑口味偏好：" + "、".join(taboos))
    return "；".join(bits)


def brand_of(name: str) -> str:
    """餐厅品牌（去掉门店后缀），用于避免同一品牌重复出现。"""
    text = str(name or "")
    for sep in ("·", "(", "（", "-", " "):
        text = text.split(sep)[0]
    return text.strip() or str(name or "")


def choose_meals(
    foods: list[dict[str, Any]],
    anchor: tuple[float, float] | None,
    requirements: dict[str, Any],
    used_names: set[str] | None = None,
) -> list[dict[str, Any]]:
    """按午餐/晚餐挑选两家不重复的餐厅，优先当天景点步行/短途可达。"""
    used = used_names or set()
    ranked = rank_foods(foods, anchor, requirements, limit=10)
    near = [
        item
        for item in ranked
        if (item.get("distance_km_anchor") is None or item.get("distance_km_anchor") <= 6)
    ]
    pool = near if len(near) >= 2 else ranked
    picked: list[dict[str, Any]] = []
    for item in pool:
        if brand_of(item["name"]) in used:
            continue
        picked.append(item)
        used.add(brand_of(item["name"]))
        if len(picked) >= 2:
            break
    if len(picked) < 2:
        for item in ranked:
            if brand_of(item["name"]) in used:
                continue
            picked.append(item)
            used.add(brand_of(item["name"]))
            if len(picked) >= 2:
                break
    return picked
