"""住宿智能推荐：按预算、位置、偏好打分。"""

from __future__ import annotations

import math
from typing import Any

from app.utils.geo import haversine_km


def _style_band(requirements: dict[str, Any]) -> tuple[float, float]:
    from app.config import settings

    travel_type = requirements.get("travel_type", "自由行")
    style = settings.styles.get(travel_type) or settings.styles.get("_default") or {}
    band = style.get("hotel_band") or [280, 650]
    budget = requirements.get("budget")
    people = max(1, int(requirements.get("people") or 2))
    nights = max(1, int(requirements.get("nights") or 1))
    if budget:
        # 住宿占预算 25%-35% 为合理区间
        per_night_cap = float(budget) * 0.3 / nights
        rooms = max(1, math.ceil(people / 2))
        return (min(band[0], per_night_cap * 0.55 / rooms), min(band[1], per_night_cap / rooms))
    return float(band[0]), float(band[1])


def _pref_keywords(text: str) -> list[str]:
    mapping = {
        "近地铁": ["地铁", "轻轨", "地铁站"],
        "近景区": ["景区", "古城", "公园"],
        "亲子": ["亲子", "儿童", "乐园"],
        "带早餐": ["早餐", "含早"],
        "停车": ["停车", "车位"],
        "民宿": ["民宿", "客栈", "庭院"],
        "性价比": ["经济", "连锁"],
        "安静": ["安静", "庭院", "度假"],
        "高端": ["五星", "度假", "酒店", "精品"],
    }
    hits: list[str] = []
    for key, words in mapping.items():
        if key in text:
            hits.extend(words)
    for w in text.replace("，", ",").replace("、", ",").split(","):
        w = w.strip()
        if 1 < len(w) <= 6:
            hits.append(w)
    return list(dict.fromkeys(hits))


def score_hotel(
    poi: dict[str, Any],
    anchor: tuple[float, float] | None,
    band: tuple[float, float],
    pref_text: str,
    travel_type: str,
) -> float:
    rating = float(poi.get("rating") or 4.0)
    score = (rating / 5.0) * 32

    price = poi.get("nightly_price") or poi.get("cost")
    if price:
        lo, hi = band
        if lo <= price <= hi:
            score += 30
        elif price < lo:
            score += 24
        else:
            over = (price - hi) / max(hi, 1)
            score += max(0, 26 - over * 20)
    else:
        score += 20

    if anchor:
        dist = haversine_km(anchor, poi.get("location"))
        poi["distance_km_anchor"] = round(dist, 1)
        score += max(0, 22 - dist * 1.6)

    text = " ".join(
        str(poi.get(k) or "") for k in ("name", "type", "tag", "business_area", "address")
    )
    words = _pref_keywords(pref_text) + _pref_keywords(travel_type)
    matched = [w for w in words if w and w in text]
    poi["matched"] = matched[:4]
    score += min(16, len(matched) * 4)
    return score


def rank_hotels(
    hotels: list[dict[str, Any]],
    anchor: tuple[float, float] | None,
    requirements: dict[str, Any],
    limit: int = 6,
) -> list[dict[str, Any]]:
    band = _style_band(requirements)
    pref_text = " ".join(
        [str(requirements.get("hotel_preference") or ""), " ".join(requirements.get("taboos") or [])]
    )
    scored = []
    for poi in hotels:
        if not poi.get("name"):
            continue
        score = score_hotel(dict(poi), anchor, band, pref_text, requirements.get("travel_type", "自由行"))
        item = dict(poi)
        item["score"] = round(score, 1)
        item["nightly_price"] = float(item.get("nightly_price") or item.get("cost") or (band[0] + band[1]) / 2)
        scored.append(item)
    scored.sort(key=lambda x: x.get("score", 0), reverse=True)
    # 有足够 4 分以上房源时，过滤掉评分偏低的选项
    good = [x for x in scored if float(x.get("rating") or 0) >= 4.0]
    if len(good) >= 3:
        scored = good
    out = scored[:limit]
    for item in out:
        item["reason"] = _hotel_reason(item, band, requirements)
    return out


def _hotel_reason(item: dict[str, Any], band: tuple[float, float], requirements: dict[str, Any]) -> str:
    bits: list[str] = []
    if item.get("district"):
        # 写上片区：质检看到"位于喜洲镇"，就不会凭店名猜"这家在古城"
        bits.append(f"位于{item['district']}")
    if item.get("rating"):
        bits.append(f"评分 {item['rating']}")
    if item.get("nightly_price"):
        price = item["nightly_price"]
        if band[1] and price > band[1]:
            bits.append(f"¥{price:.0f}/晚，略高于预算带的 ¥{band[1]:.0f}")
        else:
            bits.append(f"¥{price:.0f}/晚，落在预算带")
    if item.get("distance_km_anchor") is not None:
        bits.append(f"距主景区约 {item['distance_km_anchor']:.1f} km")
    if item.get("matched"):
        bits.append("匹配偏好：" + "、".join(item["matched"]))
    if item.get("address"):
        # 质检看不到地址就会凭店名猜片区（"北风摩旅驿站"被当成古城），把门牌写进说明
        bits.append(f"地址：{item['address']}")
    return "；".join(bits)


def choose_hotel(
    hotels: list[dict[str, Any]],
    anchor: tuple[float, float] | None,
    requirements: dict[str, Any],
) -> dict[str, Any] | None:
    ranked = rank_hotels(hotels, anchor, requirements, limit=4)
    return ranked[0] if ranked else None
