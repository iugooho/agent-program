"""按大理的子图范式，用高德 POI 补全其他城市的节点与边。

大理那 806 个节点长这样（也是本脚本要对齐的范式）：
- 节点带真实坐标 lat/lng、片区 district、一句话 description、aliases
- 每个点一条 LOCATED_IN 指回「大理」城市枢纽节点（所以大理度数 162）
- 同城近距离点之间一条 NEAR，带 km（261 条）
- 同片区/同类的点之间一条 RELATED，供"上午 A 下午 B"串联（1021 条）

其他城市目前只有 5A 景区节点：没有坐标、没有片区、没有指回城市枢纽的边，
在图上是一堆孤岛。本脚本给它们补齐上面四样。

数据来源：高德开放平台 POI 检索（/v3/place/text），全部真实可核。
不吃 LLM、不编造，抓不到就只有 5A 那几条，不会凭空补描述。

用法（PG 起在 5434）：
    python experiments/graphrag/enrich_cities.py --dry-run
    python experiments/graphrag/enrich_cities.py
    python experiments/graphrag/enrich_cities.py --cities 北京市 上海市 --pages 2
"""

from __future__ import annotations

import argparse
import json
import math
import os
import re
import sys
import time
from collections import defaultdict
from pathlib import Path

import httpx
import psycopg
from dotenv import load_dotenv

BASE = Path(__file__).resolve().parent
DEFAULT_DSN = "postgresql://postgres@127.0.0.1:5434/tripstar_kg"
AMAP_TEXT = "https://restapi.amap.com/v3/place/text"
CACHE_PATH = BASE / "poi_city_cache.json"

# 默认补这几座：知识图谱里已有节点但很薄，或者本身是热门目的地
DEFAULT_CITIES = [
    "北京市",
    "上海市",
    "西安市",
    "重庆市",
    "三亚市",
    "苏州市",
    "无锡市",
    "杭州市",
    "丽江市",
    "成都市",
    "厦门市",
    "洛阳市",
    "延安市",
    "宜昌市",
    "保定市",
    "上饶市",
    "长春市",
]

# (types, 节点类型, 页数权重) —— 三个大类各取一页，景点多取几页
QUERY_PLAN = [
    ("110000", "景点", 3),  # 风景名胜
    ("050000", "餐饮", 1),  # 餐饮服务
    ("100000", "住宿", 1),  # 住宿服务
    ("150000", "地点", 1),  # 交通设施服务：机场/火车站/长途站，进图当"地点"
]

# 停车场、售票处、厕所这类不是目的地，进图只会让搜索变脏
NOISE = re.compile(
    r"停车场|停车区|售票|入口|出口|检票|公厕|公共厕所|卫生间|警务|派出所|管理处|游客中心$|"
    r"充电站|加油站|ATM|自动取款|便利店$|快递"
)

NEAR_KM = 15.0  # 超过这个距离就不算"顺路"
NEAR_PER_NODE = 4
RELATED_PER_NODE = 3

# 每城每类取多少：景点给多，餐饮住宿交通各留一档，够串出 3 天行程
QUOTA = {"景点": 55, "餐饮": 20, "住宿": 15, "地点": 15}


# ----------------------------------------------------------------------
def load_key() -> str:
    load_dotenv(BASE.parent.parent / ".env")
    key = os.getenv("AMAP_API_KEY", "").strip()
    if not key:
        raise SystemExit("缺少 AMAP_API_KEY（agent_core/.env）")
    return key


def load_cache() -> dict:
    if CACHE_PATH.exists():
        try:
            return json.loads(CACHE_PATH.read_text(encoding="utf-8"))
        except json.JSONDecodeError:
            return {}
    return {}


def save_cache(cache: dict) -> None:
    CACHE_PATH.write_text(json.dumps(cache, ensure_ascii=False, indent=1), encoding="utf-8")


def text_search(client: httpx.Client, key: str, cache: dict, city: str, types: str, pages: int) -> list[dict]:
    """分页拉一类 POI。结果按 city+types 落本地缓存，重跑不重复烧配额。"""
    cache_key = f"{city}|{types}|{pages}"
    if cache_key in cache:
        return cache[cache_key]
    out: list[dict] = []
    for page in range(1, pages + 1):
        params = {
            "key": key,
            "types": types,
            "city": city,
            "citylimit": "true",
            "offset": 25,
            "page": page,
            "extensions": "all",
            "output": "json",
        }
        try:
            resp = client.get(AMAP_TEXT, params=params)
            resp.raise_for_status()
            data = resp.json()
        except Exception as exc:  # noqa: BLE001
            print(f"    ! {city} {types} 第{page}页失败：{exc}")
            break
        if str(data.get("status")) != "1":
            print(f"    ! {city} {types} 返回错误：{data.get('info')}")
            break
        pois = data.get("pois") or []
        out.extend(pois)
        if len(pois) < 25:
            break
        time.sleep(0.15)
    cache[cache_key] = out
    save_cache(cache)
    return out


def parse_lnglat(raw: str | None) -> tuple[float, float] | None:
    if not raw or "," not in str(raw):
        return None
    try:
        lng, lat = str(raw).split(",", 1)
        return float(lng), float(lat)
    except ValueError:
        return None


def geocode(
    client: httpx.Client, key: str, cache: dict, name: str, city: str
) -> tuple[tuple[float, float], str] | None:
    """按名字+城市查一次坐标。库里已有的 5A 景区都没坐标，这一步把它们点亮。"""
    cache_key = f"geo|{city}|{name}"
    if cache_key in cache:
        hit = cache[cache_key]
        if not hit:
            return None
        return (float(hit[0]), float(hit[1])), hit[2]
    try:
        resp = client.get(
            "https://restapi.amap.com/v3/geocode/geo",
            params={"key": key, "address": name, "city": city, "output": "json"},
        )
        data = resp.json()
    except Exception as exc:  # noqa: BLE001
        print(f"     ! 地理编码失败 {name}: {exc}")
        cache[cache_key] = None
        save_cache(cache)
        return None
    geos = data.get("geocodes") or []
    if str(data.get("status")) != "1" or not geos:
        cache[cache_key] = None
        save_cache(cache)
        return None
    first = geos[0]
    point = parse_lnglat(first.get("location"))
    got_city = str(first.get("city") or "").strip()
    district = str(first.get("district") or "").strip()
    # 编到别的城市说明查错了，宁可不填
    bad_city = got_city and city.rstrip("市") not in got_city and got_city not in city
    if not point or bad_city:
        cache[cache_key] = None
        save_cache(cache)
        return None
    cache[cache_key] = [point[0], point[1], district]
    save_cache(cache)
    time.sleep(0.1)
    return point, district


def haversine_km(a: tuple[float, float], b: tuple[float, float]) -> float:
    lng1, lat1 = a
    lng2, lat2 = b
    r = 6371.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = p2 - p1
    dl = math.radians(lng2 - lng1)
    h = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(math.sqrt(h))


def clean_type_path(raw: str) -> str:
    """高德的 type 是 "风景名胜;公园广场;公园"，取最后一级更接近人话。"""
    parts = [p for p in str(raw or "").split(";") if p.strip()]
    return parts[-1] if parts else ""


def build_node(poi: dict, city: str, province: str, node_type: str) -> dict | None:
    name = str(poi.get("name") or "").strip()
    if not name or len(name) < 2 or NOISE.search(name):
        return None
    point = parse_lnglat(poi.get("location"))
    if not point:
        return None
    lng, lat = point
    district = str(poi.get("adname") or "").strip()
    label = clean_type_path(poi.get("type"))
    biz = poi.get("biz_ext")
    rating = biz.get("rating") if isinstance(biz, dict) else None
    try:
        rating_num = float(rating) if rating not in (None, "", []) else None
    except (TypeError, ValueError):
        rating_num = None

    desc_parts = [f"高德地图收录的{label or node_type}"]
    # 直辖市会出现"北京北京市"，省份和城市重名时只留城市
    where = f"{city}{district}" if province and province == city.rstrip("市") else (
        f"{province}{city}{district}" if province else f"{city}{district}"
    )
    desc_parts.append(f"位于{where}")
    address = str(poi.get("address") if isinstance(poi.get("address"), str) else "").strip()
    if address:
        desc_parts.append(f"地址：{address}")
    if rating_num:
        desc_parts.append(f"评分{rating}")
    tel = str(poi.get("tel") if isinstance(poi.get("tel"), str) else "").strip()
    if tel:
        desc_parts.append(f"电话{tel}")

    return {
        "node_key": "poi:" + str(poi.get("id")),
        "name": name,
        "type": node_type,
        "province": province,
        "city": city,
        "district": district or None,
        "lat": lat,
        "lng": lng,
        "degree": 0,
        "description": "；".join(desc_parts)[:500],
        "aliases": "[]",
        "source": "amap",
        "typecode": str(poi.get("typecode") or ""),
        "point": point,
        "rating": rating_num,
    }


UPSERT_NODE = """
INSERT INTO kg_node (node_key, name, type, province, city, district, lat, lng, degree, description, aliases, source)
VALUES (%(node_key)s, %(name)s, %(type)s, %(province)s, %(city)s, %(district)s, %(lat)s, %(lng)s,
        %(degree)s, %(description)s, %(aliases)s::jsonb, %(source)s)
ON CONFLICT (node_key) DO UPDATE SET
    district    = COALESCE(kg_node.district, EXCLUDED.district),
    lat         = COALESCE(kg_node.lat, EXCLUDED.lat),
    lng         = COALESCE(kg_node.lng, EXCLUDED.lng),
    province    = COALESCE(NULLIF(kg_node.province, ''), EXCLUDED.province),
    description = CASE WHEN kg_node.description IS NULL OR kg_node.description = ''
                       THEN EXCLUDED.description ELSE kg_node.description END,
    source      = kg_node.source,
    updated_at  = now()
"""

# 已有节点（5A 景区等）只补坐标和片区，名字/类型/来源都不动
ENRICH_EXISTING = """
UPDATE kg_node SET
    lat        = COALESCE(lat, %(lat)s),
    lng        = COALESCE(lng, %(lng)s),
    district   = COALESCE(district, %(district)s),
    province   = COALESCE(NULLIF(province, ''), %(province)s),
    updated_at = now()
WHERE node_key = %(node_key)s
"""

UPSERT_EDGE = """
INSERT INTO kg_edge (edge_key, source_key, target_key, relation, weight, km, description, source)
VALUES (%(edge_key)s, %(source_key)s, %(target_key)s, %(relation)s, %(weight)s, %(km)s,
        %(description)s, %(source)s)
ON CONFLICT (edge_key) DO UPDATE SET
    relation = EXCLUDED.relation, km = EXCLUDED.km, description = EXCLUDED.description, updated_at = now()
"""


def main() -> None:
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except Exception:  # noqa: BLE001
        pass

    parser = argparse.ArgumentParser()
    parser.add_argument("--dsn", default=DEFAULT_DSN)
    parser.add_argument("--cities", nargs="*", default=DEFAULT_CITIES)
    parser.add_argument("--pages", type=int, default=0, help="覆盖景点页数（默认按 QUERY_PLAN）")
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()

    key = load_key()
    cache = load_cache()

    with psycopg.connect(args.dsn, autocommit=False) as conn:
        with conn.cursor() as cur:
            # 城市枢纽节点：city:<省>:<市>
            cur.execute(
                "SELECT name, node_key, province FROM kg_node WHERE node_key LIKE 'city:%'"
            )
            hub = {name: (node_key, province) for name, node_key, province in cur.fetchall()}
            # 已有节点按 (名字, 城市) 建索引，撞上就复用，不新建重复点
            cur.execute("SELECT node_key, name, city FROM kg_node")
            by_name_city: dict[tuple[str, str], str] = {}
            for node_key, name, city in cur.fetchall():
                if name and city:
                    by_name_city.setdefault((name, city), node_key)

        summary: list[tuple[str, int, int, int, int]] = []
        with httpx.Client(timeout=20, headers={"User-Agent": "TripPlannerKG/1.0"}) as client:
            for city in args.cities:
                if city not in hub:
                    print(f"  - {city}：库里没有城市枢纽节点，跳过")
                    continue
                city_key, province = hub[city]
                print(f"  -> {city}（{province}）")

                nodes: list[dict] = []
                reused: list[dict] = []
                seen_keys: set[str] = set()

                # 先把这座城已有的节点（5A 景区、旧 graphrag 点）接进来：
                # 有坐标的直接参与连边，没坐标的按名字走地理编码补一次
                with conn.cursor() as cur:
                    cur.execute(
                        """
                        SELECT node_key, name, lat, lng, district, type
                        FROM kg_node
                        WHERE city = %s AND node_key NOT LIKE 'city:%%'
                        ORDER BY node_key
                        """,
                        (city,),
                    )
                    existing_rows = cur.fetchall()
                geo_added = 0
                existing_geo: dict[str, dict] = {}
                for node_key, name, lat, lng, district, node_type in existing_rows:
                    point = (float(lng), float(lat)) if lat is not None and lng is not None else None
                    if not point:
                        geo = geocode(client, key, cache, name, city)
                        if geo:
                            point, district = geo
                            geo_added += 1
                    if not point:
                        continue
                    existing_geo[node_key] = {
                        "node_key": node_key,
                        "lat": point[1],
                        "lng": point[0],
                        "district": district,
                        "province": province,
                        "point": point,
                        "name": name,
                        "type": node_type,
                    }
                print(f"     已有节点 {len(existing_rows)}（现有/补齐坐标 {len(existing_geo)}，本次补 {geo_added}）")

                for types, node_type, default_pages in QUERY_PLAN:
                    pages = args.pages or default_pages
                    raw = text_search(client, key, cache, city, types, pages)
                    cand: list[dict] = []
                    for poi in raw:
                        node = build_node(poi, city, province, node_type)
                        if node:
                            cand.append(node)
                    # 高德默认按相关度排，会把教堂、小遗址排在故宫前面。
                    # 先按评分降序，让"真值得去"的排前面，再按每城配额截断。
                    cand.sort(key=lambda n: (n.get("rating") or 0.0), reverse=True)
                    quota = QUOTA.get(node_type, 20)
                    kept = 0
                    for node in cand:
                        if kept >= quota:
                            break
                        existing_key = by_name_city.get((node["name"], city))
                        if existing_key:
                            # 复用已有节点（典型是 5A 景区），只补坐标/片区。
                            # 命中过的也算一个名额，否则重跑会从第 56 名往后继续补，越跑越多
                            if existing_key in seen_keys:
                                continue
                            seen_keys.add(existing_key)
                            reused.append(
                                {
                                    "node_key": existing_key,
                                    "lat": node["lat"],
                                    "lng": node["lng"],
                                    "district": node["district"],
                                    "province": province,
                                    "point": node["point"],
                                    "name": node["name"],
                                    "type": node["type"],
                                }
                            )
                        else:
                            if node["node_key"] in seen_keys:
                                continue
                            seen_keys.add(node["node_key"])
                            nodes.append(node)
                        kept += 1
                    print(f"     {types} {node_type}: 拉到 {len(raw)}，可用 {len(cand)}，取 {kept}")

                # 候选里没出现的老节点（5A 里高德没收录的、旧 graphrag 点）也要进图连边，
                # 否则它们依旧悬空；但只做连边，不改名不增点
                leftover = 0
                for node_key, info in existing_geo.items():
                    if node_key in seen_keys:
                        continue
                    seen_keys.add(node_key)
                    reused.append(info)
                    leftover += 1
                if leftover:
                    print(f"     另接进 {leftover} 个候选里没有的老节点")

                # 连边：新节点 + 复用节点一起，按坐标算
                all_points = [
                    {"node_key": n["node_key"], "name": n["name"], "point": n["point"], "type": n["type"],
                     "district": n["district"]}
                    for n in nodes
                ] + [
                    {"node_key": r["node_key"], "name": r["name"], "point": r["point"],
                     "type": r.get("type") or "景点", "district": r["district"]}
                    for r in reused
                ]

                edges: list[dict] = []
                seen_edge: set[str] = set()

                def add_edge(src: str, dst: str, relation: str, desc: str, km: float | None = None) -> None:
                    if src == dst:
                        return
                    ek = f"{src}|{dst}"
                    if ek in seen_edge:
                        return
                    seen_edge.add(ek)
                    edges.append(
                        {
                            "edge_key": ek,
                            "source_key": src,
                            "target_key": dst,
                            "relation": relation,
                            "weight": 1.0,
                            "km": km,
                            "description": desc,
                            "source": "amap",
                        }
                    )

                # 1) 每个点一条 LOCATED_IN 指回城市枢纽（大理范式）
                for item in all_points:
                    add_edge(item["node_key"], city_key, "LOCATED_IN", f"{item['name']}位于{city}")

                # 2) NEAR：每个点连最近的几个，<=15km，带实际公里数
                for item in all_points:
                    dists = []
                    for other in all_points:
                        if other["node_key"] == item["node_key"]:
                            continue
                        km = haversine_km(item["point"], other["point"])
                        if km <= NEAR_KM:
                            dists.append((km, other))
                    dists.sort(key=lambda x: x[0])
                    for km, other in dists[:NEAR_PER_NODE]:
                        add_edge(
                            item["node_key"], other["node_key"], "NEAR",
                            f"{item['name']}距{other['name']}约{km:.1f}公里", round(km, 2),
                        )

                # 3) RELATED：同片区同类互连，便于串成半日线路
                buckets: dict[tuple[str, str], list[dict]] = defaultdict(list)
                for item in all_points:
                    if item["district"]:
                        buckets[(item["district"], item["type"])].append(item)
                for (district, _t), group in buckets.items():
                    for item in group:
                        peers = sorted(
                            (g for g in group if g["node_key"] != item["node_key"]),
                            key=lambda g: haversine_km(item["point"], g["point"]),
                        )
                        for peer in peers[:RELATED_PER_NODE]:
                            add_edge(
                                item["node_key"], peer["node_key"], "RELATED",
                                f"同在{city}{district}的{_t}",
                            )

                print(f"     节点 新建 {len(nodes)} / 复用 {len(reused)}，边 {len(edges)}")
                summary.append((city, len(nodes), len(reused), len(edges), len(all_points)))

                if args.dry_run:
                    continue

                with conn.cursor() as cur:
                    cur.executemany(UPSERT_NODE, nodes)
                    cur.executemany(ENRICH_EXISTING, reused)
                    cur.execute("SELECT node_key FROM kg_node")
                    alive = {r[0] for r in cur.fetchall()}
                    cur.executemany(
                        UPSERT_EDGE,
                        [e for e in edges if e["source_key"] in alive and e["target_key"] in alive],
                    )
                conn.commit()

        # 重算度数：全库一次性，和 import_to_pg / import_5a 的口径一致
        if not args.dry_run:
            with conn.cursor() as cur:
                cur.execute(
                    """
                    UPDATE kg_node n SET degree = COALESCE(d.cnt, 0)
                    FROM (
                        SELECT k.node_key, COUNT(g.id) AS cnt
                        FROM kg_node k
                        LEFT JOIN kg_edge g ON g.source_key = k.node_key OR g.target_key = k.node_key
                        GROUP BY k.node_key
                    ) d
                    WHERE d.node_key = n.node_key AND n.degree <> COALESCE(d.cnt, 0)
                    """
                )
            conn.commit()

    print("\n城市                 新建  复用    边   覆盖点")
    for city, n_new, n_reuse, n_edge, total in summary:
        print(f"{city:<10} {n_new:>8} {n_reuse:>6} {n_edge:>6} {total:>7}")

    if args.dry_run:
        print("\n[dry-run] 未写入数据库")
        return

    with psycopg.connect(args.dsn) as conn, conn.cursor() as cur:
        cur.execute("SELECT count(*) FROM kg_node")
        n = cur.fetchone()[0]
        cur.execute("SELECT count(*) FROM kg_edge")
        e = cur.fetchone()[0]
        cur.execute("SELECT count(*) FROM kg_node WHERE lat IS NOT NULL")
        with_coord = cur.fetchone()[0]
        cur.execute("SELECT count(*) FROM kg_node WHERE degree > 0")
        linked = cur.fetchone()[0]
    print(f"\n库内现有：节点 {n} / 边 {e}；有坐标 {with_coord}；有连边 {linked}")


if __name__ == "__main__":
    main()
