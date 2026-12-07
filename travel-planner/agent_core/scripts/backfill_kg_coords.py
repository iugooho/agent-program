"""给知识图谱里缺坐标的节点补经纬度。

为什么单独跑一遍：图谱早期是从攻略文本里抽的，"晋祠景区""二毛饭店"这类名字有了，
坐标却漏了。行程要在地图上落点，就得把 POI 坐标回填进 kg_node。

取值顺序（先准后全）：
1) 高德 POI 文本检索：按名称 + 城市搜，名称相似度过关才认（避免"上合组织"搜出一栋写字楼）；
2) 高德地理编码：省市区 + 名称，级别在"区县"以粗的不要，除非节点本身就是城市；
3) 都拿不到就跳过，写进报告，不编坐标。

用法：
    python scripts/backfill_kg_coords.py            # 只补 景点/餐饮/住宿
    python scripts/backfill_kg_coords.py --all      # 连同 城市/地点/活动/村落 一起补
    python scripts/backfill_kg_coords.py --dry-run  # 只查不写库
"""
from __future__ import annotations

import argparse
import difflib
import json
import re
import sys
import time
from pathlib import Path

import psycopg

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from app.tools.amap import AmapClient  # noqa: E402

KG_DSN = "postgresql://postgres@127.0.0.1:5434/tripstar_kg"
CACHE = Path(__file__).with_name(".kg_coords_cache.json")
CORE_TYPES = ("景点", "餐饮", "住宿")
EXTRA_TYPES = ("城市", "地点", "活动", "村落", "未归类")
# 地理编码的粒度：比"区县"更粗的坐标对行程没意义（整座城市都落一个点）
COARSE_LEVELS = {"国家", "省", "市", "区县", "开发区"}

_PUNCT = re.compile(r"[\s·・,，.。()（）\[\]【】\-—_/、]+")


def _norm(name: str) -> str:
    return _PUNCT.sub("", str(name or ""))


def _similar(a: str, b: str) -> float:
    a, b = _norm(a), _norm(b)
    if not a or not b:
        return 0.0
    if a == b:
        return 1.0
    if a in b or b in a:
        return 0.95
    return difflib.SequenceMatcher(None, a, b).ratio()


def _loc(raw: dict) -> tuple[float, float] | None:
    """高德 POI 给字符串 'lng,lat'，geocode 给 (lng, lat) 元组，两种都收。"""
    loc = raw.get("location")
    if isinstance(loc, (tuple, list)) and len(loc) >= 2:
        lng, lat = float(loc[0]), float(loc[1])
        return round(lat, 6), round(lng, 6)
    text = str(loc or "")
    if not text or "," not in text:
        return None
    lng, lat = text.split(",")[:2]
    try:
        return round(float(lat), 6), round(float(lng), 6)
    except ValueError:
        return None


def _pick(pois: list[dict], name: str) -> dict | None:
    best, score = None, 0.0
    for poi in pois or []:
        s = _similar(name, poi.get("name") or "")
        if s > score:
            best, score = poi, s
    return best if score >= 0.62 else None


def _retry(fn, *a, **kw):
    """高德的个人 key 限流很硬（CUQPS_HAS_EXCEEDED_THE_LIMIT），撞上了退一步再试。"""
    last = None
    for attempt in range(3):
        try:
            return fn(*a, **kw)
        except Exception as exc:  # noqa: BLE001
            last = exc
            time.sleep(1.2 + attempt)
    raise last  # type: ignore[misc]


def resolve(client: AmapClient, row: dict, cache: dict) -> tuple[tuple[float, float] | None, str]:
    """返回 ((lat, lng), 来源)；拿不到就是 (None, 原因)。"""
    name = str(row["name"] or "").strip()
    city = str(row.get("city") or row.get("province") or "").replace("市", "") or None
    ck = f"{name}|{city or ''}"
    if ck in cache:
        hit = cache[ck]
        return (tuple(hit["coord"]), hit["via"]) if hit.get("coord") else (None, hit.get("via") or "未找到")

    coord, via = None, "未找到"
    try:
        poi = _pick(_retry(client.text_search, name, city=city, citylimit=bool(city)), name)
        if poi:
            coord = _loc(poi)
            via = "poi"
    except Exception as exc:  # 网络抖动/限流都继续走下一步
        via = f"poi失败:{type(exc).__name__}"
    time.sleep(0.34)

    if not coord:
        addr = f"{row.get('province') or ''}{row.get('city') or ''}{row.get('district') or ''}{name}"
        try:
            geo = _retry(client.geocode, addr, city=city)
        except Exception as exc:
            geo = None
            via = f"geocode失败:{type(exc).__name__}"
        if geo:
            level = str(geo.get("level") or "")
            if row["type"] == "城市" or level not in COARSE_LEVELS:
                coord = _loc(geo)
                via = f"geocode:{level}"
            else:
                via = f"geocode太粗:{level}"
        time.sleep(0.34)

    cache[ck] = {"coord": list(coord) if coord else None, "via": via}
    return coord, via


# 这些名字是抽取时从攻略里顺手抓进来的房型、随身物品、泛指词，不是地点，
# 硬给坐标只会在地图上多出一个"住宿"点，不如留在报告里
NOT_A_PLACE = re.compile(
    r"(指南|攻略|推荐|周边|附近|特色|房$|房型|海景房|亲子房|大床|双床|标间|榻榻米|"
    r"婴儿床|电热毯|外套|雨伞|行李|停车场$|门票|价格|费用|预算|餐厅$|美食$|小吃$)"
)


def _looks_junk(name: str) -> bool:
    text = str(name or "").strip()
    if len(text) <= 2:
        return True
    return bool(NOT_A_PLACE.search(text))


def _second_pass(client: AmapClient, rows: list[dict], cache: dict, dry_run: bool) -> int:
    """第一轮失败的，改用"景点周边搜"再试一次。

    很多失败的名字是景区里的殿、廊、桥（千佛廊、护法殿），高德能按名称搜到，
    但带"城市限定 + 全城排序"时被同名景区挤掉了；限定在区县锚点 20 公里内搜就稳。
    """
    fixed = 0
    for i, row in enumerate(rows, 1):
        name = str(row["name"] or "").strip()
        if _looks_junk(name):
            continue
        city = str(row.get("city") or row.get("province") or "").replace("市", "") or None
        anchor = None
        try:
            geo = client.geocode(f"{row.get('city') or row.get('province') or ''}{row.get('district') or ''}")
            anchor = _loc(geo) if geo else None
        except Exception:
            anchor = None
        time.sleep(0.34)
        if not anchor:
            continue
        try:
            pois = client.around_search(f"{anchor[1]},{anchor[0]}", name, radius=20000, offset=25)
        except Exception:
            pois = []
        time.sleep(0.34)
        best, score = None, 0.0
        for poi in pois or []:
            # 周边搜按距离排序，名字不像的邻居一大堆，必须自己把关
            s = _similar(name, poi.get("name") or "")
            if s > score:
                best, score = poi, s
        if best and score >= 0.7:
            coord = _loc(best)
            if coord and not dry_run:
                with psycopg.connect(KG_DSN) as conn, conn.cursor() as cur:
                    cur.execute("UPDATE kg_node SET lat=%s, lng=%s WHERE node_key=%s", (coord[0], coord[1], row["node_key"]))
                    conn.commit()
            if coord:
                fixed += 1
                cache[f"{name}|{city or ''}"] = {"coord": list(coord), "via": f"around:{score:.2f}"}
        if i % 10 == 0:
            CACHE.write_text(json.dumps(cache, ensure_ascii=False), "utf-8")
            print(f"  周边搜 {i}/{len(rows)} 新补 {fixed}", flush=True)
    return fixed


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--all", action="store_true", help="连城市/地点/活动/村落一起补")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--limit", type=int, default=0)
    ap.add_argument("--types", default="", help="只补指定类型，逗号分隔")
    ap.add_argument("--second-pass", action="store_true", help="对上次没找到的节点做区县锚点周边搜")
    ap.add_argument("--retry-errors", action="store_true", help="清掉上次因限流/网络失败而记空的缓存，重查")
    args = ap.parse_args()

    types = tuple(t.strip() for t in args.types.split(",") if t.strip()) or (
        CORE_TYPES + EXTRA_TYPES if args.all else CORE_TYPES
    )
    cache: dict = json.loads(CACHE.read_text("utf-8")) if CACHE.exists() else {}
    if args.retry_errors:
        stale = [k for k, v in cache.items() if "失败" in str(v.get("via") or "")]
        for k in stale:
            cache.pop(k)
        print(f"清掉 {len(stale)} 条上次失败缓存", flush=True)
    client = AmapClient()
    if not client.key:
        raise SystemExit("没配 AMAP_API_KEY")

    with psycopg.connect(KG_DSN) as conn:
        with conn.cursor() as cur:
            cur.execute(
                """
                SELECT node_key, name, type, province, city, district
                FROM kg_node
                WHERE (lat IS NULL OR lng IS NULL) AND type = ANY(%s)
                ORDER BY type, node_key
                """,
                (list(types),),
            )
            rows = [
                dict(node_key=r[0], name=r[1], type=r[2], province=r[3], city=r[4], district=r[5])
                for r in cur.fetchall()
            ]
    if args.limit:
        rows = rows[: args.limit]
    print(f"待补 {len(rows)} 个节点：{ {t: sum(1 for r in rows if r['type'] == t) for t in types} }", flush=True)

    if args.second_pass:
        started = time.time()
        fixed = _second_pass(client, rows, cache, args.dry_run)
        CACHE.write_text(json.dumps(cache, ensure_ascii=False), "utf-8")
        print(f"周边搜完成：新补 {fixed} / 待试 {len(rows)}，用时 {time.time()-started:.0f}s")
        print(f"仍未定位 {len(rows) - fixed} 个（含非地点节点），见 kg_coords_report.json")
        return

    ok, miss = 0, []
    started = time.time()
    for i, row in enumerate(rows, 1):
        coord, via = resolve(client, row, cache)
        if coord and not args.dry_run:
            with psycopg.connect(KG_DSN) as conn, conn.cursor() as cur:
                cur.execute("UPDATE kg_node SET lat=%s, lng=%s WHERE node_key=%s", (coord[0], coord[1], row["node_key"]))
                conn.commit()
        if coord:
            ok += 1
        else:
            miss.append({**row, "via": via})
        if i % 20 == 0 or i == len(rows):
            CACHE.write_text(json.dumps(cache, ensure_ascii=False), "utf-8")
            print(f"  {i}/{len(rows)} 成功 {ok} 用时 {time.time()-started:.0f}s", flush=True)

    CACHE.write_text(json.dumps(cache, ensure_ascii=False), "utf-8")
    report = Path(__file__).with_name("kg_coords_report.json")
    report.write_text(json.dumps({"filled": ok, "missing": miss}, ensure_ascii=False, indent=1), "utf-8")
    print(f"完成：补上 {ok}，未找到 {len(miss)}，报告 {report}")


if __name__ == "__main__":
    main()
