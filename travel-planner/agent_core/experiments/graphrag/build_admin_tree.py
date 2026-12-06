"""把行政区划补成完整的三层树，并给每个市补一批热门景点。

现状问题：库里 219 个城市节点是从 5A 名单里"顺带"建出来的，只有出过 5A 的市，
省和市之间也没有边；区和市一样是空的。图谱上有省、有零散的点，中间那层是断的。

这个脚本做三件事：
1. 从高德行政区划接口拿全国 省 → 市 → 区县 的完整树（含 adcode、中心点）
2. 建节点 / 建边：省 CONTAINS 市，市 CONTAINS 区，都复用已有的节点不重复建
3. 每个市按高德 POI 抓一页热门景点，按评分取前几名，挂 LOCATED_IN 到市

命名和已有的 5A / city-backfill 节点对齐：
- 省节点 key 沿用 prov:<省简称>
- 市节点 key 沿用 city:<省简称>:<市名>，靠"名干"前缀匹配去认领已有节点，
  免得"巴州"和"巴音郭楞蒙古自治州"建出两个
- 区县节点用 dist:<adcode>，adcode 全国唯一，重名区不会打架

用法：
    python experiments/graphrag/build_admin_tree.py --dry-run
    python experiments/graphrag/build_admin_tree.py
    python experiments/graphrag/build_admin_tree.py --skip-poi      # 只建行政树
"""

from __future__ import annotations

import argparse
import json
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
TREE_CACHE = BASE / "admin_tree.json"
POI_CACHE = BASE / "poi_city_cache.json"

PROV_SUFFIX = ["壮族自治区", "回族自治区", "维吾尔自治区", "自治区", "特别行政区", "省", "市"]

# 民族名，用于把"大理白族自治州"削成"大理"
ETHNIC = re.compile(
    r"(蒙古|藏|回|壮|苗|侗|土家|彝|白|傣|景颇|傈僳|哈尼|朝鲜|哈萨克|柯尔克孜|维吾尔|羌|布依|"
    r"水|仡佬|黎|瑶|畲|纳西|拉祜|佤|德昂|阿昌|普米|怒|独龙|基诺|门巴|珞巴|土|达斡尔|"
    r"鄂温克|鄂伦春|赫哲|满|锡伯|裕固|保安|撒拉|东乡|塔吉克|乌孜别克|俄罗斯|塔塔尔)族?"
)


def load_key() -> str:
    load_dotenv(BASE.parent.parent / ".env")
    key = os.getenv("AMAP_API_KEY", "").strip()
    if not key:
        raise SystemExit("缺少 AMAP_API_KEY（agent_core/.env）")
    return key


def prov_short(name: str) -> str:
    for suf in PROV_SUFFIX:
        if name.endswith(suf):
            return name[: -len(suf)]
    return name


def suffix_of(name: str) -> str:
    """行政区末字类型，用于避免"新竹市"误认到"新竹县"。"""
    for suf in ("地区", "市", "县", "区", "州", "盟"):
        if name.endswith(suf):
            return suf
    return ""


def stem(name: str) -> str:
    """市名名干：削掉 市/州/盟/地区 和民族名，"大理白族自治州"→"大理"。"""
    s = name
    for suf in ("自治州", "地区", "市", "盟", "州"):
        if s.endswith(suf):
            s = s[: -len(suf)]
            break
    s = ETHNIC.sub("", s)
    return s or name


def city_key_of(province: str, name: str) -> str:
    """新市的 key。市→带市；自治州→X州；地区→X地区；盟→X盟。"""
    if name.endswith("市"):
        return f"city:{province}:{name}"
    base = stem(name)
    if name.endswith("地区"):
        return f"city:{province}:{base}地区"
    if name.endswith("盟"):
        return f"city:{province}:{base}盟"
    if name.endswith("自治州"):
        return f"city:{province}:{base}州"
    return f"city:{province}:{base}"


def fetch_tree(client: httpx.Client, key: str) -> list[dict]:
    if TREE_CACHE.exists():
        try:
            return json.loads(TREE_CACHE.read_text(encoding="utf-8"))
        except json.JSONDecodeError:
            pass
    resp = client.get(
        "https://restapi.amap.com/v3/config/district",
        params={"key": key, "keywords": "中国", "subdistrict": 3, "extensions": "base"},
    )
    data = resp.json()
    if str(data.get("status")) != "1":
        raise SystemExit(f"行政区划接口失败：{data.get('info')}")
    provinces = (data.get("districts") or [{}])[0].get("districts") or []
    TREE_CACHE.write_text(json.dumps(provinces, ensure_ascii=False), encoding="utf-8")
    return provinces


def center_of(district: dict) -> tuple[float, float] | None:
    raw = district.get("center")
    if not raw or "," not in str(raw):
        return None
    try:
        lng, lat = str(raw).split(",", 1)
        return float(lng), float(lat)
    except ValueError:
        return None


UPSERT_NODE = """
INSERT INTO kg_node (node_key, name, type, province, city, district, lat, lng, degree, description, aliases, source)
VALUES (%(node_key)s, %(name)s, %(type)s, %(province)s, %(city)s, %(district)s, %(lat)s, %(lng)s,
        %(degree)s, %(description)s, %(aliases)s::jsonb, %(source)s)
ON CONFLICT (node_key) DO UPDATE SET
    lat         = COALESCE(kg_node.lat, EXCLUDED.lat),
    lng         = COALESCE(kg_node.lng, EXCLUDED.lng),
    province    = COALESCE(NULLIF(kg_node.province, ''), EXCLUDED.province),
    description = CASE WHEN kg_node.description IS NULL OR kg_node.description = ''
                       THEN EXCLUDED.description ELSE kg_node.description END,
    updated_at  = now()
"""

UPSERT_EDGE = """
INSERT INTO kg_edge (edge_key, source_key, target_key, relation, weight, km, description, source)
VALUES (%(edge_key)s, %(source_key)s, %(target_key)s, %(relation)s, %(weight)s, %(km)s,
        %(description)s, %(source)s)
ON CONFLICT (edge_key) DO NOTHING
"""


def main() -> None:
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except Exception:  # noqa: BLE001
        pass

    parser = argparse.ArgumentParser()
    parser.add_argument("--dsn", default=DEFAULT_DSN)
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--skip-poi", action="store_true", help="只建行政树，不抓景点")
    parser.add_argument("--poi-per-city", type=int, default=8)
    args = parser.parse_args()

    key = load_key()
    with httpx.Client(timeout=30, headers={"User-Agent": "TripPlannerKG/1.0"}) as client:
        provinces = fetch_tree(client, key)
        print(f"行政区划：{len(provinces)} 个省级单位")

        conn = psycopg.connect(args.dsn)
        with conn.cursor() as cur:
            cur.execute("SELECT node_key, name, type, province, city FROM kg_node WHERE node_key LIKE 'city:%'")
            existing_city: dict[str, list[tuple[str, str]]] = defaultdict(list)
            key_name: dict[str, str] = {}
            for node_key, name, _t, prov, _c in cur.fetchall():
                existing_city[prov].append((name, node_key))
                key_name[node_key] = name
            cur.execute("SELECT node_key FROM kg_node WHERE node_key LIKE 'prov:%'")
            existing_prov = {r[0] for r in cur.fetchall()}
            cur.execute("SELECT count(*) FROM kg_node WHERE node_key LIKE 'dist:%'")
            print(f"库内已有：省 {len(existing_prov)}，市 {sum(len(v) for v in existing_city.values())}，区县 {cur.fetchone()[0]}")

        nodes: list[dict] = []
        edges: list[dict] = []
        seen_edge: set[str] = set()
        city_index: list[dict] = []  # 供抓景点用：{node_key, name, province, amap_name}
        claimed_city: set[str] = set()
        stat = {"prov_new": 0, "city_new": 0, "city_matched": 0, "dist_new": 0}

        def add_edge(src: str, dst: str, relation: str, desc: str) -> None:
            ek = f"{src}|{dst}"
            if src == dst or ek in seen_edge:
                return
            seen_edge.add(ek)
            edges.append(
                {
                    "edge_key": ek,
                    "source_key": src,
                    "target_key": dst,
                    "relation": relation,
                    "weight": 1.0,
                    "km": None,
                    "description": desc,
                    "source": "amap-admin",
                }
            )

        for prov in provinces:
            p_name = str(prov.get("name") or "")
            p_short = prov_short(p_name)
            p_key = f"prov:{p_short}"
            if p_key not in existing_prov:
                stat["prov_new"] += 1
                nodes.append(
                    {
                        "node_key": p_key,
                        "name": p_name,
                        "type": "地点",
                        "province": p_short,
                        "city": p_short,
                        "district": None,
                        "lat": (center_of(prov) or (None, None))[1],
                        "lng": (center_of(prov) or (None, None))[0],
                        "degree": 0,
                        "description": f"{p_name}，省级行政区，adcode={prov.get('adcode')}",
                        "aliases": "[]",
                        "source": "amap-admin",
                    }
                )

            subs = prov.get("districts") or []
            # 直辖市：下面直接就是区，市这一层要自己补一个
            if subs and all(str(s.get("level")) == "district" for s in subs):
                cities = [{"name": p_name, "adcode": prov.get("adcode"), "center": prov.get("center"), "districts": subs}]
            else:
                cities = [s for s in subs if str(s.get("level")) in ("city", "district")]

            for city in cities:
                c_name = str(city.get("name") or "")
                # 高德给直辖市造了"北京城区/重庆郊县"这类中间层，统一挂回直辖市本身
                if c_name.startswith(p_short) and c_name.endswith(("城区", "郊县")):
                    c_name = p_name
                candidates = existing_city.get(p_short, [])
                target_stem = stem(c_name)
                matched = None
                best_len = 0
                for old_name, old_key in candidates:
                    if old_key in claimed_city:
                        continue
                    old_stem = stem(old_name)
                    if not old_stem or not target_stem:
                        continue
                    if old_stem == target_stem or target_stem.startswith(old_stem) or old_stem.startswith(target_stem):
                        s_old, s_new = suffix_of(old_name), suffix_of(c_name)
                        if s_old and s_new and s_old != s_new:
                            continue
                        if len(old_stem) > best_len:
                            matched, best_len = old_key, len(old_stem)
                if matched:
                    c_key = matched
                    claimed_city.add(c_key)
                    stat["city_matched"] += 1
                else:
                    c_key = city_key_of(p_short, c_name)
                    stat["city_new"] += 1
                    lat, lng = (center_of(city) or (None, None))
                    nodes.append(
                        {
                            "node_key": c_key,
                            "name": c_name,
                            "type": "城市",
                            "province": p_short,
                            "city": c_name,
                            "district": None,
                            "lat": lat,
                            "lng": lng,
                            "degree": 0,
                            "description": f"{c_name}，{p_name}下辖，adcode={city.get('adcode')}",
                            "aliases": "[]",
                            "source": "amap-admin",
                        }
                    )
                add_edge(p_key, c_key, "CONTAINS", f"{c_name}隶属{p_name}")
                c_label = key_name.setdefault(c_key, c_name)
                city_index.append(
                    {
                        "node_key": c_key,
                        "name": c_name,
                        "province": p_short,
                        "adcode": str(city.get("adcode") or ""),
                        "city_label": c_label,
                    }
                )

                for dist in city.get("districts") or []:
                    d_name = str(dist.get("name") or "")
                    d_code = str(dist.get("adcode") or "")
                    if not d_name or not d_code:
                        continue
                    d_key = f"dist:{d_code}"
                    stat["dist_new"] += 1
                    lat, lng = (center_of(dist) or (None, None))
                    nodes.append(
                        {
                            "node_key": d_key,
                            "name": d_name,
                            "type": "区县",
                            "province": p_short,
                            "city": c_label,
                            "district": d_name,
                            "lat": lat,
                            "lng": lng,
                            "degree": 0,
                            "description": f"{d_name}，{c_name}下辖区县，adcode={d_code}",
                            "aliases": "[]",
                            "source": "amap-admin",
                        }
                    )
                    add_edge(c_key, d_key, "CONTAINS", f"{d_name}隶属{c_name}")

        print(
            f"行政树：新建省 {stat['prov_new']}、市 {stat['city_new']}（认领已有 {stat['city_matched']}）、"
            f"区县 {stat['dist_new']}；边 {len(edges)}"
        )

        if not args.dry_run:
            with conn.cursor() as cur:
                cur.executemany(UPSERT_NODE, nodes)
                cur.execute("SELECT node_key FROM kg_node")
                alive = {r[0] for r in cur.fetchall()}
                cur.executemany(UPSERT_EDGE, [e for e in edges if e["source_key"] in alive and e["target_key"] in alive])
            conn.commit()
            print("行政树已写入")

        # ---------------- 每个市补景点 ----------------
        if args.skip_poi:
            conn.close()
            return

        with conn.cursor() as cur:
            cur.execute(
                """
                SELECT city, count(*) FROM kg_node
                WHERE type = '景点' AND city IS NOT NULL AND city <> ''
                GROUP BY city
                """
            )
            have = {city: n for city, n in cur.fetchall()}

        poi_cache = json.loads(POI_CACHE.read_text(encoding="utf-8")) if POI_CACHE.exists() else {}
        targets = [c for c in city_index if have.get(c["name"], 0) < 10]
        print(f"\n需要补景点的市：{len(targets)} 个（已有 ≥10 个景点的市跳过）")

        poi_nodes: list[dict] = []
        poi_edges: list[dict] = []
        done = 0
        for item in targets:
            city_name = item["name"]
            city_label = item.get("city_label") or city_name
            cache_key = f"{city_name}|110000|1"
            raw = poi_cache.get(cache_key)
            if raw is None:
                region = item.get("adcode") or city_name
                try:
                    resp = client.get(
                        "https://restapi.amap.com/v3/place/text",
                        params={
                            "key": key,
                            "types": "110000",
                            "city": region,
                            "citylimit": "true",
                            "offset": 25,
                            "page": 1,
                            "extensions": "all",
                            "output": "json",
                        },
                    )
                    data = resp.json()
                except Exception as exc:  # noqa: BLE001
                    print(f"    ! {city_name} 抓取失败：{exc}")
                    continue
                if str(data.get("status")) != "1":
                    print(f"    ! {city_name} 返回错误：{data.get('info')}")
                    continue
                raw = data.get("pois") or []
                poi_cache[cache_key] = raw
                if done % 20 == 0:
                    POI_CACHE.write_text(json.dumps(poi_cache, ensure_ascii=False), encoding="utf-8")
                time.sleep(0.12)

            cand = []
            for poi in raw:
                name = str(poi.get("name") or "").strip()
                loc = str(poi.get("location") or "")
                if not name or "," not in loc or len(name) < 2:
                    continue
                if re.search(r"停车场|售票|入口|出口|公厕|卫生间|游客中心$", name):
                    continue
                biz = poi.get("biz_ext") if isinstance(poi.get("biz_ext"), dict) else {}
                try:
                    rating = float(biz.get("rating")) if biz.get("rating") else 0.0
                except (TypeError, ValueError):
                    rating = 0.0
                lng, lat = loc.split(",", 1)
                cand.append((rating, poi, name, float(lng), float(lat)))
            cand.sort(key=lambda x: x[0], reverse=True)
            for rating, poi, name, lng, lat in cand[: args.poi_per_city]:
                nk = "poi:" + str(poi.get("id"))
                adname = str(poi.get("adname") or "").strip()
                poi_nodes.append(
                    {
                        "node_key": nk,
                        "name": name,
                        "type": "景点",
                        "province": item["province"],
                        "city": city_label,
                        "district": adname or None,
                        "lat": lat,
                        "lng": lng,
                        "degree": 0,
                        "description": f"高德地图收录的景点，位于{city_label}{adname}；评分{rating or '暂无'}",
                        "aliases": "[]",
                        "source": "amap",
                    }
                )
                ek = f"{nk}|{item['node_key']}"
                poi_edges.append(
                    {
                        "edge_key": ek,
                        "source_key": nk,
                        "target_key": item["node_key"],
                        "relation": "LOCATED_IN",
                        "weight": 1.0,
                        "km": None,
                        "description": f"{name}位于{city_label}",
                        "source": "amap",
                    }
                )
            done += 1
            if done % 25 == 0:
                print(f"    …已处理 {done}/{len(targets)}")
        POI_CACHE.write_text(json.dumps(poi_cache, ensure_ascii=False), encoding="utf-8")
        print(f"景点：新节点 {len(poi_nodes)}，LOCATED_IN 边 {len(poi_edges)}")

        if args.dry_run:
            print("\n[dry-run] 未写入数据库")
            conn.close()
            return

        with conn.cursor() as cur:
            cur.executemany(UPSERT_NODE, poi_nodes)
            cur.execute("SELECT node_key FROM kg_node")
            alive = {r[0] for r in cur.fetchall()}
            cur.executemany(UPSERT_EDGE, [e for e in poi_edges if e["source_key"] in alive and e["target_key"] in alive])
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

        with conn.cursor() as cur:
            cur.execute("SELECT count(*) FROM kg_node")
            n = cur.fetchone()[0]
            cur.execute("SELECT count(*) FROM kg_edge")
            e = cur.fetchone()[0]
            cur.execute("SELECT count(*) FROM kg_node WHERE node_key LIKE 'dist:%'")
            d = cur.fetchone()[0]
            cur.execute("SELECT count(*) FROM kg_node WHERE type='城市'")
            c = cur.fetchone()[0]
        print(f"\n库内：节点 {n} / 边 {e}；城市 {c}，区县 {d}")
        conn.close()


if __name__ == "__main__":
    main()
