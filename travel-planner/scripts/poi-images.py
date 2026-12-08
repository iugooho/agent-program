"""抓取 POI 缩略图并写回 Elasticsearch。

数据源：百度图片搜索的 JSON 结果页（image.baidu.com/search/acjson），
只取每个名称的第一张缩略图，按热度从高到低抓，抓不到的回退前端渐变封面。

用法：
    python scripts/poi-images.py --limit 200          # 先跑头部 200 条验收
    python scripts/poi-images.py --limit 0            # 全量
    python scripts/poi-images.py --workers 4 --delay 0.6
"""

from __future__ import annotations

import argparse
import json
import math
import random
import re
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import http.cookiejar
from concurrent.futures import ThreadPoolExecutor, as_completed
from typing import Any

ES_URL = "http://127.0.0.1:9200"
INDEX = "travel_poi"
PG_DSN = "postgresql://postgres:travelplanner-pg@127.0.0.1:5434/tripstar_kg"

UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
)

# 只接受这些图床域名，避免把乱七八糟的站外链接塞进库里
ALLOWED_HOSTS = ("img0.baidu.com", "img1.baidu.com", "img2.baidu.com",
                 "img9.baidu.com", "gimg1.baidu.com", "gimg2.baidu.com",
                 "gimg3.baidu.com", "gimg4.baidu.com", "bkimg.cdn.bcebos.com",
                 "hiphotos.baidu.com", "img.php.cn")


_local = threading.local()


def _session() -> urllib.request.OpenerDirector:
    """每线程一个带 cookie 的 opener。

    百度图片的 JSON 接口对「无 cookie 直连」会直接返回 Forbid spider access，
    先访问一次 www.baidu.com 拿到 BAIDUID，之后再请求就正常了。
    """
    opener = getattr(_local, "opener", None)
    if opener is not None:
        return opener
    jar = http.cookiejar.CookieJar()
    opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))
    opener.addheaders = [("User-Agent", UA), ("Accept-Language", "zh-CN,zh;q=0.9")]
    try:
        opener.open("https://www.baidu.com/", timeout=10).read()
    except (urllib.error.URLError, TimeoutError, OSError):
        pass
    _local.opener = opener
    return opener


def http_get(url: str, referer: str = "https://image.baidu.com/", timeout: int = 15) -> bytes:
    req = urllib.request.Request(url)
    req.add_header("Referer", referer)
    req.add_header("Accept", "text/html,application/json,image/*,*/*")
    with _session().open(req, timeout=timeout) as resp:
        return resp.read()


def es_request(method: str, path: str, body: Any | None = None) -> Any:
    data = None if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(f"{ES_URL}{path}", data=data, method=method,
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=60) as resp:
        raw = resp.read().decode("utf-8")
    return json.loads(raw) if raw else None


def ensure_mapping() -> None:
    """增量补两个字段，不动已有数据。"""
    body = {"properties": {
        "imageUrl": {"type": "keyword", "index": False, "ignore_above": 512},
        "imageSource": {"type": "keyword", "index": False},
    }}
    es_request("PUT", f"/{INDEX}/_mapping", body)
    print("mapping 已就绪：imageUrl / imageSource")


def load_targets(limit: int) -> list[dict[str, Any]]:
    import psycopg

    sql = """
        select id, name, city, type, degree
          from kg_node
         where type in ('景点', '餐饮', '住宿')
           and name is not null and btrim(name) <> ''
         order by degree desc nulls last, id
    """
    if limit:
        sql += f" limit {int(limit)}"
    with psycopg.connect(PG_DSN) as conn, conn.cursor() as cur:
        cur.execute(sql)
        cols = [c.name for c in cur.description]
        return [dict(zip(cols, row)) for row in cur]


def search_image(word: str) -> str | None:
    """取百度图片第一条结果的中等尺寸 URL。"""
    q = urllib.parse.quote(word)
    url = (
        "https://image.baidu.com/search/acjson?tn=resultjson_com&ipn=rj"
        "&ct=201326592&is=&fp=result&cl=2&lm=-1&ie=utf-8&oe=utf-8&st=-1"
        f"&word={q}&queryWord={q}&pn=0&rn=8&gsm=1e"
    )
    try:
        text = http_get(url).decode("utf-8", "ignore")
    except (urllib.error.URLError, TimeoutError, OSError):
        return None
    # 百度返回的 JSON 里偶有非法控制字符，正则兜底比整体 json.loads 稳
    try:
        payload = json.loads(text)
    except json.JSONDecodeError:
        text = text.replace("\\'", "'")
        try:
            payload = json.loads(text)
        except json.JSONDecodeError:
            return None
    for item in payload.get("data") or []:
        if not isinstance(item, dict):
            continue
        for key in ("middleURL", "thumbURL", "hoverURL"):
            candidate = (item.get(key) or "").strip()
            if not candidate.startswith("http"):
                continue
            host = urllib.parse.urlparse(candidate).netloc
            if not any(host.endswith(h) for h in ALLOWED_HOSTS):
                continue
            width = item.get("width") or 0
            height = item.get("height") or 0
            # 太小的图放卡片上会糊，直接跳过
            try:
                if int(width) and int(width) < 300:
                    continue
                if int(height) and int(height) < 180:
                    continue
            except (TypeError, ValueError):
                pass
            return candidate
    return None


def build_query(row: dict[str, Any]) -> str:
    """搜索词：名称 + 城市，避免重名景点串到别的城市去。"""
    name = re.sub(r"[（(].*?[)）]", "", str(row["name"])).strip()
    city = str(row.get("city") or "").strip()
    if city and city not in name:
        return f"{city} {name} 风景"
    return f"{name} 风景"


def fetch_one(row: dict[str, Any], delay: float) -> tuple[int, str | None]:
    time.sleep(delay * random.uniform(0.7, 1.3))
    return int(row["id"]), search_image(build_query(row))


def flush(updates: list[tuple[int, str]]) -> int:
    if not updates:
        return 0
    lines: list[str] = []
    for doc_id, url in updates:
        lines.append(json.dumps({"update": {"_index": INDEX, "_id": str(doc_id)}}))
        lines.append(json.dumps(
            {"doc": {"imageUrl": url, "imageSource": "百度图片"}}, ensure_ascii=False))
    payload = ("\n".join(lines) + "\n").encode("utf-8")
    req = urllib.request.Request(f"{ES_URL}/_bulk?refresh=false", data=payload, method="POST",
                                 headers={"Content-Type": "application/x-ndjson"})
    with urllib.request.urlopen(req, timeout=120) as resp:
        result = json.loads(resp.read().decode("utf-8"))
    if result.get("errors"):
        bad = [i for i in result["items"] if i["update"].get("error")][:2]
        print("部分写入失败：", json.dumps(bad, ensure_ascii=False)[:400])
    return len(updates)


def main() -> int:
    parser = argparse.ArgumentParser(description="POI 缩略图抓取")
    parser.add_argument("--limit", type=int, default=200, help="只抓热度前 N 条，0 表示全量")
    parser.add_argument("--workers", type=int, default=4, help="并发线程数")
    parser.add_argument("--delay", type=float, default=0.8, help="每次请求前的随机延迟基数（秒）")
    parser.add_argument("--dry-run", action="store_true", help="只打印不写 ES")
    args = parser.parse_args()

    if not args.dry_run:
        ensure_mapping()
    targets = load_targets(args.limit)
    print(f"目标 {len(targets)} 条，并发 {args.workers}，延迟基数 {args.delay}s")

    batch: list[tuple[int, str]] = []
    hit = 0
    done = 0
    saved = 0
    started = time.time()
    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        futures = {pool.submit(fetch_one, row, args.delay): row for row in targets}
        for future in as_completed(futures):
            row = futures[future]
            done += 1
            try:
                doc_id, url = future.result()
            except Exception as exc:  # noqa: BLE001
                print(f"  异常 {row['name']}: {exc}")
                continue
            if url:
                hit += 1
                if args.dry_run:
                    print(f"  {row['name']} -> {url}")
                else:
                    batch.append((doc_id, url))
            if len(batch) >= 200:
                saved += flush(batch)
                batch = []
            if done % 100 == 0:
                rate = hit / done * 100
                speed = done / max(1.0, time.time() - started)
                print(f"进度 {done}/{len(targets)} 命中 {hit} ({rate:.0f}%) "
                      f"{speed:.1f} 条/秒 已写 {saved}")

    if not args.dry_run:
        saved += flush(batch)
        es_request("POST", f"/{INDEX}/_refresh")
        count = es_request("POST", f"/{INDEX}/_count",
                           {"query": {"exists": {"field": "imageUrl"}}})["count"]
        print(f"完成：命中 {hit}/{len(targets)}，写入 {saved} 条，索引内带图 {count} 条")
    else:
        print(f"dry-run 结束：命中 {hit}/{len(targets)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())