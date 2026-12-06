"""在景点周围补高分酒店与餐厅，并把"人均 / 特色 / 口味 / 距离"写进节点。

为什么要单独一个脚本：
- enrich_cities.py 是「按城市」抓，取的是全市评分最高的一批，位置可能离景区很远，
  行程里排不开；
- 行程真正需要的是「这个景区旁边有什么能吃饭、能住」，所以这里反过来
  以景点为圆心做周边检索（/v3/place/around），只收半径内的点。

数据来源全部是高德开放平台 POI，字段对应关系：
- biz_ext.rating → 评分
- biz_ext.cost   → 人均（单位元，高德只对餐饮/酒店等类目返回）
- tag            → 特色标签（"川菜;火锅"、"经济型;连锁"），拆成 aliases
- type 末级      → 口味/业态兜底（"川菜""商务酒店"）
- distance       → 距该景区的直线距离，写成 NEAR 边的 km

不编造：高德没给的字段就不写，不会凭空补"人均 80"。

用法：
    python experiments/graphrag/enrich_near_sight.py --dry-run --cities 成都市
    python experiments/graphrag/enrich_near_sight.py --cities 成都市 大理
    python experiments/graphrag/enrich_near_sight.py            # 全国，每市前 2 个景点
"""

from __future__ import annotations

import argparse
import json
import math
import os
import re
import sys
import threading
import time
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import httpx
import psycopg
from dotenv import load_dotenv

BASE = Path(__file__).resolve().parent
DEFAULT_DSN = "postgresql://postgres@127.0.0.1:5434/tripstar_kg"
AMAP_AROUND = "https://restapi.amap.com/v3/place/around"
CACHE_PATH = BASE / "poi_city_cache.json"

# 停车场、售票处、厕所这类不进图
NOISE = re.compile(
    r"停车场|停车区|售票|入口|出口|检票|公厕|公共厕所|卫生间|警务|派出所|管理处|游客中心$|"
    r"充电站|加油站|ATM|自动取款|便利店$|快递|自动售货"
)

# 高德 050000/100000 大类会串味：餐馆大类里混进客栈，住宿大类里混进饭店
HOTEL_NAME = re.compile(r"客栈|酒店|民宿|宾馆|公寓|青旅|旅社|度假村|住宿")
FOOD_NAME = re.compile(r"餐厅|饭店|饭馆|菜馆|火锅|小吃|面馆|烧烤|咖啡|茶楼|餐吧|食堂|酒楼|大排档|西餐")

# 高德 type 末级经常是这种没有信息量的兜底词，拿来当"口味/类型"没意义
GENERIC = {
    "餐饮相关",
    "餐饮相关场所",
    "住宿服务相关",
    "住宿服务相关场所",
    "餐饮服务",
    "住宿服务",
    "中餐厅",
    "快餐厅",
    "外国餐厅",
    "休闲餐饮场所",
    "休闲场所",
    "购物相关场所",
    "其他",
}

# (高德 types, 节点类型, 半径米, 取几个)
PLAN = [
    ("050000", "餐饮", 1500, 3),
    ("100000", "住宿", 3000, 2),
]

UPSERT_NODE = """
INSERT INTO kg_node (node_key, name, type, province, city, district, lat, lng, degree, description, aliases, source)
VALUES (%(node_key)s, %(name)s, %(type)s, %(province)s, %(city)s, %(district)s, %(lat)s, %(lng)s,
        %(degree)s, %(description)s, %(aliases)s::jsonb, %(source)s)
ON CONFLICT (node_key) DO UPDATE SET
    type   = CASE WHEN kg_node.type IN ('未归类', '') THEN EXCLUDED.type ELSE kg_node.type END,
    lat    = COALESCE(kg_node.lat, EXCLUDED.lat),
    lng    = COALESCE(kg_node.lng, EXCLUDED.lng),
    city   = COALESCE(NULLIF(kg_node.city, ''), EXCLUDED.city),
    province = COALESCE(NULLIF(kg_node.province, ''), EXCLUDED.province),
    -- 只有新描述带了人均/特色这类更具体的信息时才覆盖，避免把 enrich_cities 的写法冲掉
    description = CASE
        WHEN kg_node.description IS NULL OR kg_node.description = '' THEN EXCLUDED.description
        WHEN EXCLUDED.description LIKE '%%人均%%' AND kg_node.description NOT LIKE '%%人均%%'
            THEN EXCLUDED.description
        ELSE kg_node.description END,
    aliases = CASE WHEN kg_node.aliases IS NULL OR kg_node.aliases = '[]'::jsonb
                   THEN EXCLUDED.aliases ELSE kg_node.aliases END,
    updated_at = now()
"""

UPSERT_EDGE = """
INSERT INTO kg_edge (edge_key, source_key, target_key, relation, weight, km, description, source)
VALUES (%(edge_key)s, %(source_key)s, %(target_key)s, %(relation)s, %(weight)s, %(km)s,
        %(description)s, %(source)s)
ON CONFLICT (edge_key) DO UPDATE SET
    relation = EXCLUDED.relation, km = EXCLUDED.km, description = EXCLUDED.description, updated_at = now()
"""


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


CACHE_LOCK = threading.Lock()

# 高德个人 key 有 QPS 上限，六路并发时必须全局限速，否则一片 CUQPS_HAS_EXCEEDED_THE_LIMIT
RATE_LOCK = threading.Lock()
_last_call = [0.0]
MIN_INTERVAL = 0.34  # 秒，约 3 QPS


def throttle() -> None:
    with RATE_LOCK:
        wait = _last_call[0] + MIN_INTERVAL - time.monotonic()
        if wait > 0:
            time.sleep(wait)
        _last_call[0] = time.monotonic()


def save_cache(cache: dict) -> None:
    # 多线程下不能边写边遍历：先拍快照再落盘
    with CACHE_LOCK:
        snap = dict(cache)
    CACHE_PATH.write_text(json.dumps(snap, ensure_ascii=False, indent=1), encoding="utf-8")


def parse_lnglat(raw) -> tuple[float, float] | None:
    if not raw or "," not in str(raw):
        return None
    try:
        lng, lat = str(raw).split(",", 1)
        return float(lng), float(lat)
    except ValueError:
        return None


def haversine_km(a: tuple[float, float], b: tuple[float, float]) -> float:
    lng1, lat1 = a
    lng2, lat2 = b
    r = 6371.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = p2 - p1
    dl = math.radians(lng2 - lng1)
    h = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(math.sqrt(h))


def around(
    client: httpx.Client,
    key: str,
    cache: dict,
    sight_key: str,
    point: tuple[float, float],
    types: str,
    radius: int,
) -> list[dict]:
    """以景点为圆心拉一页周边 POI，结果按景点落缓存，重跑不重复烧配额。"""
    cache_key = f"around|{sight_key}|{types}|{radius}"
    if cache_key in cache:
        return cache[cache_key]
    params = {
        "key": key,
        "location": f"{point[0]:.6f},{point[1]:.6f}",
        "types": types,
        "radius": str(radius),
        "offset": 25,
        "page": 1,
        "sortrule": "distance",  # 先按近的拉，再本地按评分挑
        "extensions": "all",
        "output": "json",
    }
    for attempt in range(4):
        throttle()
        try:
            data = client.get(AMAP_AROUND, params=params).json()
        except Exception as exc:  # noqa: BLE001
            print(f"    ! {sight_key} 周边检索失败：{exc}")
            time.sleep(1.2)
            continue
        if str(data.get("status")) == "1":
            pois = data.get("pois") or []
            with CACHE_LOCK:
                cache[cache_key] = pois
            # 缓存统一由 main 每 50 个任务落一次盘：几 MB 的 JSON 每次请求都写会拖成 3 秒一条
            return pois
        info = str(data.get("info") or "")
        if "QPS" in info.upper() or "LIMIT" in info.upper():
            # 个人 key 有 QPS 限制，退避后重试
            if attempt < 3:
                time.sleep(1.0 + attempt)
                continue
        print(f"    ! {sight_key} 返回错误：{info}")
        break
    return []


def num(raw) -> float | None:
    try:
        if raw in (None, "", [], {}):
            return None
        return float(raw)
    except (TypeError, ValueError):
        return None


def money(cost: float) -> str:
    return f"人均约{int(round(cost))}元"


def build_node(
    poi: dict, node_type: str, province: str, city: str
) -> tuple[dict, float] | None:
    """把一条高德 POI 变成节点 + 距离（公里）。返回 None 表示不要。"""
    name = str(poi.get("name") or "").strip()
    if not name or len(name) < 2 or NOISE.search(name):
        return None
    # 按名字纠一遍大类串味：客栈不要进餐饮，饭店不要进住宿
    if node_type == "餐饮" and HOTEL_NAME.search(name) and not FOOD_NAME.search(name):
        return None
    if node_type == "住宿" and FOOD_NAME.search(name) and not HOTEL_NAME.search(name):
        return None
    point = parse_lnglat(poi.get("location"))
    if not point:
        return None
    dist_m = num(poi.get("distance"))
    km = round(dist_m / 1000.0, 2) if dist_m is not None else None

    biz = poi.get("biz_ext") if isinstance(poi.get("biz_ext"), dict) else {}
    rating = num(biz.get("rating"))
    cost = num(biz.get("cost"))
    # 高德多个字段都用 ; | , 当分隔符，统一拆开
    tags = [t.strip() for t in re.split(r"[;|,、]", str(poi.get("tag") or "")) if t.strip()]
    type_last = [p.strip() for p in re.split(r"[;|]", str(poi.get("type") or "")) if p.strip()]
    # 从后往前找第一个有意义的分级："中餐厅;四川菜"→四川菜，"住宿服务相关"→空
    flavour = next((p for p in reversed(type_last) if p not in GENERIC), "")
    district = str(poi.get("adname") or "").strip()
    address = str(poi.get("address") if isinstance(poi.get("address"), str) else "").strip()
    tel = str(poi.get("tel") if isinstance(poi.get("tel"), str) else "").strip()

    parts: list[str] = []
    if rating:
        parts.append(f"评分{rating}")
    if cost:
        parts.append(money(cost))
    special = [t for t in tags if t != flavour][:3]
    if special:
        parts.append("特色：" + "、".join(special))
    if flavour:
        parts.append(("口味：" if node_type == "餐饮" else "类型：") + flavour)
    if km is not None:
        parts.append(f"距景区{int(round(dist_m))}米")
    where = f"{city}{district}" if province and province == city.rstrip("市") else (
        f"{province}{city}{district}" if province else f"{city}{district}"
    )
    if where:
        parts.append(f"位于{where}")
    if address:
        parts.append(f"地址：{address}")
    if tel:
        parts.append(f"电话{tel}")

    aliases = tags[:5] + ([flavour] if flavour and flavour not in tags else [])
    node = {
        "node_key": "poi:" + str(poi.get("id")),
        "name": name,
        "type": node_type,
        "province": province,
        "city": city,
        "district": district or None,
        "lat": point[1],
        "lng": point[0],
        "degree": 0,
        "description": "；".join(parts)[:500],
        "aliases": json.dumps(aliases, ensure_ascii=False),
        "source": "amap",
    }
    return node, (km if km is not None else 0.0)


def pick(cands: list[dict], node_type: str, want: int) -> list[dict]:
    """评分优先、距离次之；先只收 4.0 分以上的，不够再按评分补位。"""
    scored = []
    for poi in cands:
        name = str(poi.get("name") or "")
        if not name or NOISE.search(name):
            continue
        biz = poi.get("biz_ext") if isinstance(poi.get("biz_ext"), dict) else {}
        rating = num(biz.get("rating")) or 0.0
        dist = num(poi.get("distance"))
        scored.append((rating, -(dist or 999999), poi))
    scored.sort(key=lambda x: (x[0], x[1]), reverse=True)

    def take(min_rating: float, chosen: list[dict], seen: set[str]) -> None:
        for rating, _neg, poi in scored:
            if len(chosen) >= want:
                return
            if rating < min_rating:
                continue
            name = str(poi.get("name") or "").strip()
            if name in seen:
                continue
            seen.add(name)
            chosen.append(poi)

    out: list[dict] = []
    seen: set[str] = set()
    take(4.0, out, seen)  # 评分高的优先
    take(0.0, out, seen)  # 附近店少时放宽，仍然按评分从高到低
    return out


def backfill_from_cache(conn, cache: dict) -> int:
    """把缓存里的高德 POI 反补到已有餐饮/住宿节点。

    之前 enrich_cities 建的点描述里没有人均/特色；缓存里同一个 POI 其实带着
    biz_ext.cost 和 tag，这里不额外发请求，直接把更完整的描述写回去。
    """
    by_id: dict[str, dict] = {}
    for value in cache.values():
        if not isinstance(value, list):
            continue
        for poi in value:
            if isinstance(poi, dict) and poi.get("id"):
                by_id[str(poi["id"])] = poi

    with conn.cursor() as cur:
        cur.execute(
            """
            SELECT node_key, name, type, province, city
            FROM kg_node
            WHERE type IN ('餐饮', '住宿') AND (description IS NULL OR description NOT LIKE '%人均%')
              AND node_key LIKE 'poi:%'
            """
        )
        rows = cur.fetchall()

    updates = []
    for node_key, _name, node_type, province, city in rows:
        poi = by_id.get(node_key.split(":", 1)[1])
        if not poi:
            continue
        built = build_node(poi, node_type, province or "", city or "")
        if not built:
            continue
        node, _km = built
        if "人均" not in node["description"] and "特色" not in node["description"]:
            continue
        updates.append(
            {
                "node_key": node_key,
                "description": node["description"],
                "aliases": node["aliases"],
            }
        )
    if updates:
        with conn.cursor() as cur:
            cur.executemany(
                """
                UPDATE kg_node SET description = %(description)s,
                       aliases = CASE WHEN aliases IS NULL OR aliases = '[]'::jsonb
                                      THEN %(aliases)s::jsonb ELSE aliases END,
                       updated_at = now()
                WHERE node_key = %(node_key)s
                """,
                updates,
            )
    return len(updates)


def main() -> None:
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except Exception:  # noqa: BLE001
        pass

    parser = argparse.ArgumentParser()
    parser.add_argument("--dsn", default=DEFAULT_DSN)
    parser.add_argument("--cities", nargs="*", default=None, help="限定城市名（默认全国）")
    parser.add_argument("--sights-per-city", type=int, default=2, help="每市取几个头部景点")
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--backfill", action="store_true", help="只用缓存反补已有节点的描述，不发请求")
    args = parser.parse_args()

    key = load_key()
    cache = load_cache()

    conn = psycopg.connect(args.dsn)
    if args.backfill:
        n = backfill_from_cache(conn, cache)
        conn.commit()
        conn.close()
        print(f"从缓存反补了 {n} 个餐饮/住宿节点的描述")
        return
    with conn.cursor() as cur:
        # 每市度数最高的几个有坐标景点当圆心
        cur.execute(
            """
            SELECT province, city, node_key, name, lat, lng, degree, source, description
            FROM kg_node
            WHERE type = '景点' AND lat IS NOT NULL AND lng IS NOT NULL
              AND city IS NOT NULL AND city <> ''
            """
        )
        rows = cur.fetchall()
        # 城市枢纽节点，给新增的餐厅/酒店挂 LOCATED_IN
        cur.execute("SELECT name, node_key FROM kg_node WHERE node_key LIKE 'city:%'")
        hub = {name: node_key for name, node_key in cur.fetchall()}

    by_city: dict[str, list[tuple]] = defaultdict(list)
    for row in rows:
        by_city[row[1]].append(row)

    def sight_rank(row: tuple) -> float:
        """头部景点排序：5A 名单 > 高德评分 > 连边数。
        只看 degree 会把同名同分的冷门点顶上来（成都全城景点度都是 13）。"""
        province, city, node_key, name, lat, lng, degree, source, desc = row
        rating = 0.0
        m = re.search(r"评分(\d+(?:\.\d+)?)", desc or "")
        if m:
            rating = float(m.group(1))
        return (100.0 if source == "mct-5a" else 0.0) + rating + (degree or 0) * 0.01

    targets: list[tuple] = []
    for city, items in by_city.items():
        if args.cities and city not in args.cities:
            continue
        items.sort(key=sight_rank, reverse=True)
        targets.extend(items[: args.sights_per_city])

    print(f"目标景点：{len(targets)} 个，覆盖 {len({t[1] for t in targets})} 个城市")

    nodes: dict[str, dict] = {}
    edges: list[dict] = []
    lock = threading.Lock()

    def work(task: tuple) -> tuple[int, int, list[dict], list[dict]]:
        """一个（景点 × 类目）任务：拉周边、挑点、造节点和边。"""
        row, types, node_type, radius, want = task
        province, city, sight_key, sight_name, lat, lng = row[:6]
        point = (float(lng), float(lat))
        hub_key = hub.get(city)
        with httpx.Client(timeout=20, headers={"User-Agent": "TripPlannerKG/1.0"}) as client:
            pois = around(client, key, cache, sight_key, point, types, radius)
        if not pois:
            return 0, 0, [], []
        got_nodes: list[dict] = []
        got_edges: list[dict] = []
        for poi in pick(pois, node_type, want):
            built = build_node(poi, node_type, province or "", city)
            if not built:
                continue
            node, km = built
            got_nodes.append(node)
            got_edges.append(
                {
                    "edge_key": f"{node['node_key']}|{sight_key}",
                    "source_key": node["node_key"],
                    "target_key": sight_key,
                    "relation": "NEAR",
                    "weight": 1.0,
                    "km": km,
                    "description": f"{node['name']}距{sight_name}约{int(round(km * 1000))}米",
                    "source": "amap",
                }
            )
            if hub_key and hub_key != sight_key:
                got_edges.append(
                    {
                        "edge_key": f"{node['node_key']}|{hub_key}",
                        "source_key": node["node_key"],
                        "target_key": hub_key,
                        "relation": "LOCATED_IN",
                        "weight": 1.0,
                        "km": None,
                        "description": f"{node['name']}位于{city}",
                        "source": "amap",
                    }
                )
        return 1 if node_type == "餐饮" else 0, 1 if node_type == "住宿" else 0, got_nodes, got_edges

    tasks = [(row, types, node_type, radius, want) for row in targets for types, node_type, radius, want in PLAN]
    done = 0
    # 高德单 key 并发别开太大，6 路刚好把 1.5s 左右的往返压下去
    with ThreadPoolExecutor(max_workers=6) as pool:
        for c_food, c_hotel, got_nodes, got_edges in pool.map(work, tasks):
            with lock:
                for node in got_nodes:
                    nodes[node["node_key"]] = node
                edges.extend(got_edges)
                done += 1
                if done % 50 == 0:
                    save_cache(cache)
                    print(f"    …已处理 {done}/{len(tasks)}")

    stat = {"餐饮": sum(1 for n in nodes.values() if n["type"] == "餐饮"), "住宿": sum(1 for n in nodes.values() if n["type"] == "住宿")}
    print(f"抓到餐饮 {stat['餐饮']}、住宿 {stat['住宿']}，边 {len(edges)}")

    if args.dry_run:
        sample = list(nodes.values())[:5]
        for n in sample:
            print(f"  [{n['type']}] {n['name']} — {n['description'][:110]}")
        conn.close()
        return

    with conn.cursor() as cur:
        cur.executemany(UPSERT_NODE, list(nodes.values()))
        cur.executemany(UPSERT_EDGE, edges)
        # 度数重算：图上节点大小、按度截断都依赖它
        cur.execute(
            """
            UPDATE kg_node n SET degree = d.cnt
            FROM (
                SELECT key, count(*) AS cnt FROM (
                    SELECT source_key AS key FROM kg_edge
                    UNION ALL
                    SELECT target_key AS key FROM kg_edge
                ) t GROUP BY key
            ) d
            WHERE n.node_key = d.key AND n.degree <> d.cnt
            """
        )
    conn.commit()
    conn.close()
    print("已写入，度数已重算")


if __name__ == "__main__":
    main()
