"""片区标签：从高德地址里抽"XX镇 / XX乡 / XX街道"，没有就按就近景点归属。

排期要求"一天只在一个片区"，但候选里只有门牌号（"环海东路368号"），
模型只能凭名字猜双廊在湖的哪一边——猜错就是上午西岸、下午东岸折返。
高德地址通常带乡镇名（"双廊镇大建旁村"），这是最便宜的片区信号：
零额外请求、可解释、错了也能在成稿里看到片名。

最后还会把重心相距不到 5 公里的片区并成一个（"大理镇"和"市区"其实是古城同一片，
不并的话一天的行程会被拆成两片，住宿也跟着来回搬）。
"""

from __future__ import annotations

import re
from typing import Any

from app.utils.geo import haversine_km, parse_location

_DISTRICT_RE = re.compile(r"([\u4e00-\u9fa5]{2,4}(?:镇|乡|街道))")

CITY_CORE = "市区"  # 抽不到乡镇名的点（古城、市区）统一归这一片
MERGE_KM = 5.0  # 两个片区重心不到这个距离就是同一片


def district_of(poi: dict[str, Any]) -> str:
    """门牌地址优先（乡镇名最规范），其次高德商圈，最后才是名字。

    名字里的"双廊古镇"会被切成"双廊古镇"，和地址里的"双廊镇"对不上，
    所以命中名字时把"古"字去掉。
    """
    address = str(poi.get("address") or "")
    match = _DISTRICT_RE.search(address)
    if match:
        return match.group(1)
    for text in (poi.get("business_area"), poi.get("name")):
        match = _DISTRICT_RE.search(str(text or ""))
        if match:
            return match.group(1).replace("古镇", "镇")
    return ""


def _centroid(pois: list[dict[str, Any]]) -> tuple[float, float] | None:
    points = [p for p in (parse_location(x.get("location")) for x in pois) if p]
    if not points:
        return None
    return (
        sum(p[0] for p in points) / len(points),
        sum(p[1] for p in points) / len(points),
    )


def _merge_close(pois: list[dict[str, Any]], near_km: float) -> None:
    """重心挨在一起的片区合并，保留点数多的那个名字。"""
    groups: dict[str, list[dict[str, Any]]] = {}
    for poi in pois:
        groups.setdefault(str(poi.get("district") or ""), []).append(poi)
    names = [n for n in groups if n]
    centers = {n: _centroid(groups[n]) for n in names}
    parent = {n: n for n in names}

    def find(n: str) -> str:
        while parent[n] != n:
            parent[n] = parent[parent[n]]
            n = parent[n]
        return n

    for i, a in enumerate(names):
        for b in names[i + 1 :]:
            ca, cb = centers.get(a), centers.get(b)
            if ca and cb and haversine_km(ca, cb) < near_km:
                ra, rb = find(a), find(b)
                if ra != rb:
                    parent[rb] = ra

    # 每个簇保留成员最多的名字
    best: dict[str, str] = {}
    for n in names:
        root = find(n)
        if root not in best or len(groups[n]) > len(groups[best[root]]):
            best[root] = n
    rename = {n: best[find(n)] for n in names}
    for poi in pois:
        name = str(poi.get("district") or "")
        if name in rename:
            poi["district"] = rename[name]


def assign_districts(
    pois: list[dict[str, Any]],
    refs: list[dict[str, Any]] | None = None,
    near_km: float = 6.0,
    fallback: str = CITY_CORE,
    merge_km: float = MERGE_KM,
    prefer_refs: bool = False,
) -> list[dict[str, Any]]:
    """就地写 `district` 字段并返回原列表。

    没有乡镇名的点（酒店、餐厅最常见）先找 `near_km` 内有乡镇名的点跟着走；
    周围也没有的就归 `fallback`（市区）。片区宁少勿滥——把两个名字不同的镇
    误并成一片，只是少一次拆分；把一个镇拆成两片，会让住宿跟着乱搬。

    `prefer_refs=True` 给酒店/餐厅用：它们自己的门牌地址常写"大理镇"，
    而景点那边统一叫"市区"，两套名字对不上就永远匹配不到房源。
    所以先按"最近的景点在哪片"归属，只有离景点都远时才用自己的乡镇名。
    """
    pool = [p for p in (refs or []) if p.get("district")]
    labeled: list[dict[str, Any]] = []
    for poi in pois:
        point = parse_location(poi.get("location"))
        if prefer_refs and pool and point:
            best, best_km = "", near_km
            for other in pool:
                other_point = parse_location(other.get("location"))
                if not other_point:
                    continue
                km = haversine_km(point, other_point)
                if km < best_km:
                    best, best_km = str(other["district"]), km
            if best:
                poi["district"] = best
                continue
        name = district_of(poi)
        poi["district"] = name
        if name:
            labeled.append(poi)

    for poi in pois:
        if poi.get("district"):
            continue
        point = parse_location(poi.get("location"))
        best, best_km = "", near_km
        for other in labeled + pool:
            other_point = parse_location(other.get("location"))
            if not point or not other_point:
                continue
            km = haversine_km(point, other_point)
            if km < best_km:
                best, best_km = str(other["district"]), km
        poi["district"] = best or fallback

    if merge_km > 0:
        _merge_close(pois, merge_km)
    return pois
