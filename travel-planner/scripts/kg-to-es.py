"""知识图谱 → Elasticsearch 灌数脚本（景点 / 餐饮 / 住宿 三类）。

数据源是业务库 `tripstar_kg` 的 `kg_node`，不依赖高德 Key，也不爬第三方站点：
里面已经有几千条真实 POI（景点 4400+、餐饮 2000+、住宿 1500+），
字段够做检索——名称、城市、区县、省、经纬度、描述（含评分/特色/地址/电话）、别名。

索引设计要点：
- 中文用内置 ngram（1~2 字）做分析，不依赖 ik 插件，联想、高亮、模糊都能用；
- `name.prefix` / `name.pinyin` / `name.initials` 是后端 `ElasticsearchSearchFacade`
  写死的字段名，必须建出来，否则联想那几路召回会静默返回 0；
- `embedding` 必须与后端 `EmbeddingEncoder.encodeLocal` 完全一致（FNV-1a 哈希投影
  + L2 归一化），否则 kNN 语义检索一条都命中不了；
- `_id` 用 kg_node.id，重跑即覆盖，不会灌重复。

用法：
    python scripts/kg-to-es.py                  # 全量重建
    python scripts/kg-to-es.py --drop           # 先删索引再建
    python scripts/kg-to-es.py --limit 500      # 只灌 500 条，快速验链路
"""
from __future__ import annotations

import argparse
import json
import os
import re
import sys
import urllib.request
from typing import Any, Iterable

try:  # 可选依赖：装了拼音，联想能支持全拼与首字母
    from pypinyin import Style, lazy_pinyin
except Exception:  # noqa: BLE001
    lazy_pinyin = None
    Style = None

ES_URL = os.getenv("ES_URL", "http://127.0.0.1:9200").rstrip("/")
INDEX = os.getenv("ES_INDEX", "travel_poi")
PG_DSN = os.getenv(
    "KG_PG_DSN",
    "postgresql://postgres:travelplanner-pg@127.0.0.1:5434/tripstar_kg",
)

# 与后端 EmbeddingEncoder 保持一致的常量
EMBEDDING_DIMS = int(os.getenv("ES_EMBEDDING_DIMS", "384"))
NGRAM_SIZES = (1, 2, 3, 4)
HASH_PROJECTIONS = 6
MAX_CHARS = 120
FNV_OFFSET = 0xCBF29CE484222325
FNV_PRIME = 0x100000001B3
MASK64 = (1 << 64) - 1

# kg_node.type → 检索层的分类
CATEGORY = {"景点": "attraction", "餐饮": "restaurant", "住宿": "hotel"}
CATEGORY_LABEL = {"attraction": "景点", "restaurant": "餐厅", "hotel": "酒店"}

INDEX_BODY = {
    "settings": {
        "number_of_shards": 1,
        "number_of_replicas": 0,
        "analysis": {
            "tokenizer": {
                "cjk_gram": {
                    "type": "ngram",
                    "min_gram": 1,
                    "max_gram": 2,
                    "token_chars": ["letter", "digit"],
                }
            },
            "analyzer": {
                # 索引与查询用同一套分析器：查询串同样切成 1~2 字 gram，
                # 保证「西」「西湖」这类长短输入都能命中索引里的 token
                "zh_idx": {
                    "type": "custom",
                    "tokenizer": "cjk_gram",
                    "filter": ["lowercase", "asciifolding"],
                }
            },
        },
    },
    "mappings": {
        "properties": {
            "name": {
                "type": "text",
                "analyzer": "zh_idx",
                "search_analyzer": "zh_idx",
                "fields": {
                    # 后端 suggest 直接打这几个子字段，缺一个就少一路召回
                    "prefix": {"type": "text", "analyzer": "zh_idx"},
                    "keyword": {"type": "keyword", "ignore_above": 256},
                    # 逐字切分（不做 ngram），给错别字 fuzzy 用：
                    # ngram 上开 fuzziness 会把「西胡」放大成上千条噪声，standard 不会
                    "exact": {"type": "text", "analyzer": "standard"},
                    "pinyin": {"type": "text", "analyzer": "zh_idx"},
                    "initials": {"type": "text", "analyzer": "zh_idx"},
                },
            },
            # 拼音独立成顶层字段：ES 的多字段子字段只能继承主字段值（中文），
            # 想让 pinyin 子字段真的存拼音，只能单独建字段
            "namePinyin": {"type": "text", "analyzer": "zh_idx"},
            "nameInitials": {"type": "keyword", "ignore_above": 128},
            "fullName": {"type": "text", "analyzer": "zh_idx"},
            "fullPinyin": {"type": "keyword"},
            "address": {"type": "text", "analyzer": "zh_idx"},
            "city": {
                "type": "text",
                "analyzer": "zh_idx",
                "fields": {"keyword": {"type": "keyword", "ignore_above": 64}},
            },
            "province": {"type": "keyword"},
            "district": {"type": "keyword"},
            "summary": {"type": "text", "analyzer": "zh_idx"},
            # 详情页用的长文本：只存不索引，检索用 summary 就够，避免把索引撑大
            "detail": {"type": "text", "index": False},
            "category": {"type": "keyword"},
            "tagsFlat": {"type": "text", "analyzer": "zh_idx"},
            "ticket": {"type": "double"},
            "pricePerNight": {"type": "double"},
            "avgPrice": {"type": "double"},
            "rating": {"type": "double"},
            "degree": {"type": "integer"},
            # 热度：相当于 degree 的对数压缩，用来给同分结果排序兜底
            "popularity": {"type": "integer"},
            "sourceName": {"type": "keyword"},
            "location": {"type": "geo_point"},
            "embedding": {
                "type": "dense_vector",
                "dims": EMBEDDING_DIMS,
                "index": True,
                "similarity": "cosine",
            },
        }
    },
}


# ---------- 向量：逐行复刻后端 EmbeddingEncoder ----------


def _fnv1a(text: str) -> int:
    h = FNV_OFFSET
    for ch in text:
        h ^= ord(ch)
        h = (h * FNV_PRIME) & MASK64
    return h


def _normalize(text: str) -> str:
    collapsed = re.sub(r"\s+", " ", text.strip())
    lowered = collapsed.lower()
    return lowered[:MAX_CHARS]


def encode(text: str) -> list[float]:
    """本地确定性编码：n-gram + 多组哈希投影 + L2 归一化。"""
    compact = _normalize(text or "").replace(" ", "")
    vector = [0.0] * EMBEDDING_DIMS
    if not compact:
        return vector
    for n in NGRAM_SIZES:
        for i in range(len(compact) - n + 1):
            gram = compact[i : i + n]
            weight = 1.0 / n
            for p in range(HASH_PROJECTIONS):
                h = _fnv1a(gram if p == 0 else f"{gram}#{p}")
                index = h % EMBEDDING_DIMS
                sign = 1.0 if ((h >> 33) & 1) == 0 else -1.0
                vector[index] += sign * weight
    norm = sum(v * v for v in vector) ** 0.5
    if norm > 1e-9:
        vector = [v / norm for v in vector]
    return vector


def document_text(name: str, address: str, summary: str) -> str:
    """与后端 EmbeddingEncoder.documentText 一致：名称权重最高，重复三次。"""
    parts = [name, name, name, address, summary]
    return " ".join(p.strip() for p in parts if p and p.strip())


# ---------- 描述解析 ----------


def _first(pattern: str, text: str, cast=float) -> Any:
    match = re.search(pattern, text or "")
    if not match:
        return None
    try:
        return cast(match.group(1))
    except (TypeError, ValueError):
        return None


def parse_rating(desc: str) -> float | None:
    return _first(r"评分\s*([0-9]+(?:\.[0-9])?)", desc)


def parse_grade(desc: str) -> int:
    """景区等级：5A/4A/3A。名称里带等级说明的（如「国家5A级旅游景区」）用来做权威度加权。"""
    text = desc or ""
    for level in (5, 4, 3, 2, 1):
        if re.search(rf"{level}\s*A\s*级", text, re.IGNORECASE):
            return level
    return 0


def parse_price(desc: str, category: str) -> tuple[float | None, float | None]:
    """从描述里抽价格：酒店取「150-300元/晚」的区间中值，餐厅取人均。"""
    if category == "hotel":
        span = re.search(r"([0-9]{2,5})\s*[-~到]\s*([0-9]{2,5})\s*元", desc or "")
        if span:
            low, high = float(span.group(1)), float(span.group(2))
            return None, round((low + high) / 2, 2)
        single = _first(r"([0-9]{2,5})\s*元\s*/?\s*晚", desc)
        return None, single
    per_person = _first(r"人均\s*([0-9]{1,4})\s*元", desc)
    return per_person, None


def parse_tags(desc: str) -> list[str]:
    tags: list[str] = []
    for match in re.finditer(r"特色[：:]\s*([^；;。]+)", desc or ""):
        tags.extend(t.strip() for t in re.split(r"[、,，/]", match.group(1)) if t.strip())
    for keyword in ("火锅", "川菜", "湘菜", "烧烤", "小吃", "面食", "咖啡", "茶馆", "海鲜", "素食", "清真"):
        if keyword in (desc or "") and keyword not in tags:
            tags.append(keyword)
    return tags[:8]


def parse_address(desc: str, city: str, district: str) -> str:
    match = re.search(r"地址[：:]\s*([^；;。]+)", desc or "")
    if match:
        return match.group(1).strip()
    parts = [p for p in (city, district) if p]
    return "".join(parts)


def clean_summary(desc: str) -> str:
    """去掉评分/电话这类结构化噪声，留一段可读的摘要。"""
    text = desc or ""
    text = re.sub(r"电话\s*[0-9\-]{6,}", "", text)
    text = re.sub(r"评分\s*[0-9]+(?:\.[0-9])?", "", text)
    text = re.sub(r"[；;]\s*[；;]", "；", text)
    return text.strip(" ；;。")[:300]


def clean_detail(desc: str) -> str:
    """详情页展示用的完整描述：清洗规则同上，但保留更长篇幅并整理空白。"""
    text = clean_summary(desc)
    if len(desc or "") > 300:
        text = (desc or "")
        text = re.sub(r"电话\s*[0-9\-]{6,}", "", text)
        text = re.sub(r"评分\s*[0-9]+(?:\.[0-9])?", "", text)
        text = text.strip(" ；;。")[:1200]
    text = re.sub(r"\s*\n\s*", "\n", text)
    text = re.sub(r"[ \t]{2,}", " ", text)
    return text.strip()


def pinyin_of(name: str) -> tuple[str, str]:
    if not lazy_pinyin or not name:
        return "", ""
    try:
        syllables = lazy_pinyin(name)
        initials = lazy_pinyin(name, style=Style.FIRST_LETTER)
        return "".join(syllables), "".join(initials)
    except Exception:  # noqa: BLE001
        return "", ""


# ---------- ES 交互 ----------


def request(method: str, path: str, body: Any | None = None) -> Any:
    data = None if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(
        f"{ES_URL}{path}", data=data, method=method,
        headers={"Content-Type": "application/json"},
    )
    with urllib.request.urlopen(req, timeout=60) as response:
        raw = response.read().decode("utf-8")
    return json.loads(raw) if raw else None


def recreate_index(drop: bool) -> None:
    if drop:
        try:
            request("DELETE", f"/{INDEX}")
            print(f"已删除索引 {INDEX}")
        except urllib.error.HTTPError as exc:
            if exc.code != 404:
                raise
    exists = False
    try:
        with urllib.request.urlopen(f"{ES_URL}/{INDEX}", timeout=10) as response:
            exists = response.status == 200
    except urllib.error.HTTPError as exc:
        if exc.code != 404:
            raise
    if exists:
        print(f"索引 {INDEX} 已存在，直接追加写入（--drop 可重建）")
        return
    request("PUT", f"/{INDEX}", INDEX_BODY)
    print(f"已建索引 {INDEX}（ngram 分析器，{EMBEDDING_DIMS} 维向量）")


def load_rows(limit: int | None) -> Iterable[dict[str, Any]]:
    import psycopg

    sql = """
        select id, node_key, name, type, city, district, province,
               lat, lng, degree, description, aliases, source
          from kg_node
         where type in ('景点', '餐饮', '住宿')
           and name is not null and btrim(name) <> ''
         order by degree desc, id
    """
    if limit:
        sql += f" limit {int(limit)}"
    with psycopg.connect(PG_DSN) as conn, conn.cursor() as cur:
        cur.execute(sql)
        columns = [c.name for c in cur.description]
        for row in cur:
            yield dict(zip(columns, row))


def to_document(row: dict[str, Any]) -> dict[str, Any] | None:
    category = CATEGORY.get(str(row.get("type") or ""))
    if not category:
        return None
    name = str(row.get("name") or "").strip()
    desc = str(row.get("description") or "")
    city = str(row.get("city") or "").strip()
    district = str(row.get("district") or "").strip()
    address = parse_address(desc, city, district)
    summary = clean_summary(desc)
    ticket, price_per_night = parse_price(desc, category)
    full_pinyin, initials = pinyin_of(name)

    doc: dict[str, Any] = {
        "name": name,
        "fullName": name,
        "city": city,
        "province": row.get("province"),
        "district": district,
        "address": address,
        "summary": summary,
        "detail": clean_detail(desc),
        "category": category,
        "tagsFlat": " ".join(parse_tags(desc)),
        "rating": parse_rating(desc),
        "degree": row.get("degree") or 0,
        "sourceName": f"知识图谱·{CATEGORY_LABEL[category]}",
        "fullPinyin": full_pinyin,
        "namePinyin": full_pinyin,
        "nameInitials": initials,
        "popularity": int(row.get("degree") or 0),
        "embedding": encode(document_text(name, address, summary)),
    }
    if category == "attraction":
        doc["ticket"] = ticket
    elif category == "hotel":
        doc["pricePerNight"] = price_per_night
    else:
        doc["pricePerNight"] = price_per_night
    if row.get("lat") and row.get("lng"):
        doc["location"] = {"lat": float(row["lat"]), "lon": float(row["lng"])}
    if category == "restaurant":
        doc["avgPrice"] = doc.pop("pricePerNight", None)
    return doc


def flush(batch: list[dict[str, Any]]) -> int:
    if not batch:
        return 0
    lines: list[str] = []
    for doc in batch:
        source = {k: v for k, v in doc.items() if k != "_kg_id"}
        lines.append(
            json.dumps({"index": {"_index": INDEX, "_id": str(doc["_kg_id"])}}, ensure_ascii=False)
        )
        lines.append(json.dumps(source, ensure_ascii=False))
    payload = ("\n".join(lines) + "\n").encode("utf-8")
    req = urllib.request.Request(
        f"{ES_URL}/_bulk?refresh=false", data=payload, method="POST",
        headers={"Content-Type": "application/x-ndjson"},
    )
    with urllib.request.urlopen(req, timeout=120) as response:
        result = json.loads(response.read().decode("utf-8"))
    if result.get("errors"):
        failed = [i for i in result["items"] if i["index"].get("error")][:3]
        print("写入有失败：", json.dumps(failed, ensure_ascii=False)[:600])
    return len(batch)


def main() -> int:
    parser = argparse.ArgumentParser(description="知识图谱灌入 Elasticsearch")
    parser.add_argument("--drop", action="store_true", help="先删除索引再重建")
    parser.add_argument("--limit", type=int, default=None, help="只灌前 N 条，用于验链路")
    args = parser.parse_args()

    recreate_index(args.drop)
    total = 0
    batch: list[dict[str, Any]] = []
    stats: dict[str, int] = {}
    for row in load_rows(args.limit):
        doc = to_document(row)
        if not doc:
            continue
        doc["_kg_id"] = row["id"]
        batch.append(doc)
        stats[doc["category"]] = stats.get(doc["category"], 0) + 1
        if len(batch) >= 500:
            total += flush(batch)
            batch = []
    total += flush(batch)

    request("POST", f"/{INDEX}/_refresh")
    count = request("GET", f"/{INDEX}/_count")["count"]
    print(f"写入完成：本次提交 {total} 条，索引内共 {count} 条")
    print("分类统计：", json.dumps(stats, ensure_ascii=False))
    if not lazy_pinyin:
        print("提示：未安装 pypinyin，拼音联想（xixi / xh）不可用；pip install pypinyin 后重跑即可")
    return 0


if __name__ == "__main__":
    sys.exit(main())
