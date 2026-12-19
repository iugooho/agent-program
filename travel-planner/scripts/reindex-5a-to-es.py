#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
全国 5A 景区库 -> Elasticsearch 全量重建 / 一致性巡检脚本。

数据链路：
  MySQL sc_national_5a.scenic_spot  --(本脚本，全量)-->  ES travel_attractions_n5a
  MySQL binlog                      --(canal-adapter，增量)--> ES travel_attractions_n5a

两种用法：
  # 巡检：比对 DB 与 ES 的 id 集合（不写数据，用于定时一致性检查）
  python reindex-5a-to-es.py --check

  # 全量重建：按当前 mapping 删索引、建索引、灌入全部文档（含向量）
  python reindex-5a-to-es.py --recreate \\
      --es http://127.0.0.1:9200 --index travel_attractions_n5a \\
      --mysql-host 127.0.0.1 --mysql-port 3306 --mysql-user root --mysql-password 123456 \\
      --database sc_national_5a --table scenic_spot \\
      --embed-endpoint http://127.0.0.1:8101/v1/embeddings --model BAAI/bge-small-zh-v1.5 --dims 512

依赖：pymysql、pypinyin；向量可由本地 BGE 服务（scripts/embed-server.py）提供。
"""
from __future__ import annotations

import argparse
import json
import os
import sys
import urllib.error
import urllib.request

try:
    import pymysql
except ImportError:  # pragma: no cover
    pymysql = None

try:
    from pypinyin import Style, lazy_pinyin
except ImportError:  # pragma: no cover
    lazy_pinyin = None

DEFAULT_DIMS = int(os.getenv("EMBED_DIMS", "512"))
DEFAULT_MODEL = os.getenv("EMBED_MODEL", "BAAI/bge-small-zh-v1.5")
POPULARITY_5A = 100


def build_index_body(dims: int) -> dict:
    """索引定义：分词器选型 + 字段映射，与后端 ElasticsearchSearchFacade 的 DSL 一一对应。"""
    return {
        "settings": {
            "number_of_shards": 1,
            "number_of_replicas": 0,
            "analysis": {
                "filter": {
                    # 拼音过滤器：整词拼音 + 首字母，供 name.pinyin / name.initials 使用
                    "pinyin_filter": {
                        "type": "pinyin",
                        "keep_first_letter": True,
                        "keep_separate_first_letter": False,
                        "keep_full_pinyin": True,
                        "keep_original": True,
                        "limit_first_letter_length": 16,
                        "lowercase": True,
                        "remove_duplicated_term": True,
                    },
                    "edge_ngram_filter": {"type": "edge_ngram", "min_gram": 1, "max_gram": 20},
                    "asciifolding_filter": {"type": "asciifolding", "preserve_original": False},
                },
                "tokenizer": {
                    # zh_idx 用的中文 1~2 字 ngram，保证拼音/子串都能命中
                    "cjk_gram": {
                        "type": "ngram",
                        "min_gram": 1,
                        "max_gram": 2,
                        "token_chars": ["letter", "digit"],
                    },
                },
                "analyzer": {
                    "cn_index_analyzer": {
                        "type": "custom",
                        "tokenizer": "ik_max_word",
                        "filter": ["lowercase", "pinyin_filter"],
                    },
                    "cn_search_analyzer": {
                        "type": "custom",
                        "tokenizer": "ik_smart",
                        "filter": ["lowercase"],
                    },
                    "prefix_index_analyzer": {
                        "type": "custom",
                        "tokenizer": "keyword",
                        "filter": ["lowercase", "edge_ngram_filter"],
                    },
                    "prefix_search_analyzer": {
                        "type": "custom",
                        "tokenizer": "keyword",
                        "filter": ["lowercase"],
                    },
                    "pinyin_analyzer": {
                        "type": "custom",
                        "tokenizer": "keyword",
                        "filter": ["pinyin_filter"],
                    },
                    "initials_index_analyzer": {
                        "type": "custom",
                        "tokenizer": "keyword",
                        "filter": ["pinyin_filter", "edge_ngram_filter"],
                    },
                    "initials_search_analyzer": {
                        "type": "custom",
                        "tokenizer": "keyword",
                        "filter": ["lowercase"],
                    },
                    "zh_idx": {
                        "type": "custom",
                        "tokenizer": "cjk_gram",
                        "filter": ["lowercase", "asciifolding_filter"],
                    },
                },
            },
        },
        "mappings": {
            "properties": {
                "id": {"type": "long"},
                "name": {
                    "type": "text",
                    "analyzer": "cn_index_analyzer",
                    "search_analyzer": "cn_search_analyzer",
                    "fields": {
                        "keyword": {"type": "keyword", "ignore_above": 256},
                        "exact": {"type": "text", "analyzer": "standard"},
                        "prefix": {
                            "type": "text",
                            "analyzer": "prefix_index_analyzer",
                            "search_analyzer": "prefix_search_analyzer",
                        },
                        "pinyin": {"type": "text", "analyzer": "pinyin_analyzer"},
                        "initials": {
                            "type": "text",
                            "analyzer": "initials_index_analyzer",
                            "search_analyzer": "initials_search_analyzer",
                        },
                    },
                },
                "fullName": {"type": "text", "analyzer": "cn_index_analyzer",
                             "search_analyzer": "cn_search_analyzer"},
                "province": {"type": "keyword"},
                "city": {
                    "type": "text",
                    "analyzer": "cn_index_analyzer",
                    "search_analyzer": "cn_search_analyzer",
                    "fields": {"keyword": {"type": "keyword", "ignore_above": 256}},
                },
                "district": {"type": "keyword"},
                "level": {"type": "keyword"},
                "ratedYear": {"type": "integer"},
                "latitude": {"type": "double"},
                "longitude": {"type": "double"},
                "alias": {"type": "keyword"},
                "fullPinyin": {"type": "text", "analyzer": "keyword"},
                "namePinyin": {"type": "text", "analyzer": "zh_idx"},
                "nameInitials": {"type": "keyword"},
                "popularity": {"type": "integer"},
                "address": {"type": "text", "analyzer": "cn_index_analyzer",
                            "search_analyzer": "cn_search_analyzer"},
                "summary": {"type": "text", "analyzer": "cn_index_analyzer",
                            "search_analyzer": "cn_search_analyzer"},
                "sourceName": {"type": "keyword"},
                "category": {"type": "keyword"},
                "createTime": {"type": "date", "format": "yyyy-MM-dd'T'HH:mm:ss"},
                "text": {"type": "text", "analyzer": "cn_index_analyzer",
                         "search_analyzer": "cn_search_analyzer"},
                "embedding": {
                    "type": "dense_vector",
                    "dims": dims,
                    "index": True,
                    "similarity": "cosine",
                    "index_options": {"type": "int8_hnsw", "m": 16, "ef_construction": 100},
                },
                "suggest": {"type": "completion", "analyzer": "keyword"},
            }
        },
    }


def http_json(method: str, url: str, body=None, content_type="application/json"):
    data = None
    if body is not None:
        data = body if isinstance(body, bytes) else json.dumps(body, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", content_type)
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            raw = resp.read()
            return json.loads(raw.decode("utf-8")) if raw else {}
    except urllib.error.HTTPError as exc:
        detail = exc.read().decode("utf-8", "replace")
        raise SystemExit(f"HTTP {exc.code} {method} {url}: {detail[:500]}")


def es_request(args, method: str, path: str, body=None, content_type="application/json"):
    return http_json(method, args.es.rstrip("/") + path, body, content_type=content_type)


def pinyin_of(text: str, style) -> str:
    if not text or lazy_pinyin is None:
        return ""
    return "".join(lazy_pinyin(text, style=style, errors="ignore")).lower()


def load_db_rows(args):
    if pymysql is None:
        raise SystemExit("缺少 pymysql：pip install pymysql")
    conn = pymysql.connect(
        host=args.mysql_host, port=args.mysql_port, user=args.mysql_user,
        password=args.mysql_password, database=args.database, charset="utf8mb4",
    )
    try:
        with conn.cursor(pymysql.cursors.DictCursor) as cur:
            cur.execute(
                f"SELECT id, name, full_name, province, city, district, level, rated_year, "
                f"latitude, longitude, alias, full_pinyin, summary, source, create_time "
                f"FROM `{args.table}` ORDER BY id"
            )
            return list(cur.fetchall())
    finally:
        conn.close()


def build_doc(row: dict) -> dict:
    name = (row.get("name") or "").strip()
    full_name = (row.get("full_name") or "").strip()
    alias = (row.get("alias") or "").strip()
    province = row.get("province") or ""
    city = row.get("city") or ""
    district = row.get("district") or ""
    full_pinyin = (row.get("full_pinyin") or "").strip().lower()
    name_pinyin = full_pinyin or pinyin_of(name, Style.NORMAL)
    initials = alias or pinyin_of(name, Style.FIRST_LETTER)
    address = " ".join(p for p in (province, city, district) if p)
    create_time = row.get("create_time")
    if create_time is not None:
        create_time = create_time.strftime("%Y-%m-%dT%H:%M:%S")
    summary = (row.get("summary") or "").strip()
    text = " ".join(p for p in [name, full_name, initials, full_pinyin, name_pinyin,
                                province, city, district, summary] if p)
    return {
        "id": int(row["id"]),
        "name": name,
        "fullName": full_name,
        "province": province,
        "city": city,
        "district": district,
        "level": row.get("level") or "5A",
        "ratedYear": int(row.get("rated_year") or 0),
        "latitude": float(row["latitude"]) if row.get("latitude") is not None else None,
        "longitude": float(row["longitude"]) if row.get("longitude") is not None else None,
        "alias": initials,
        "fullPinyin": full_pinyin,
        "namePinyin": name_pinyin,
        "nameInitials": "".join(lazy_pinyin(alias, style=Style.FIRST_LETTER)).lower()
                          if alias and alias.isascii() else initials,
        "popularity": POPULARITY_5A,
        "address": address,
        "summary": summary,
        "sourceName": row.get("source") or "全国5A级景区库",
        "category": "attraction",
        "createTime": create_time,
        "text": text,
        "suggest": {"input": [name, full_name], "weight": int(row.get("rated_year") or 0)},
    }


def embed(args, texts: list[str]) -> list[list[float]]:
    if not args.embed_endpoint:
        return []
    payload = {"model": args.model, "input": texts}
    data = http_json("POST", args.embed_endpoint, payload)
    items = sorted(data.get("data", []), key=lambda item: item.get("index", 0))
    return [item["embedding"] for item in items]


def existing_ids(args) -> set[int]:
    ids: set[int] = set()
    body = {"_source": False, "query": {"match_all": {}}, "size": 500, "sort": ["id"]}
    while True:
        resp = es_request(args, "POST", f"/{args.index}/_search", body)
        hits = resp.get("hits", {}).get("hits", [])
        if not hits:
            break
        for hit in hits:
            try:
                ids.add(int(hit["_id"]))
            except (KeyError, ValueError):
                continue
        if len(hits) < 500:
            break
        body = {"_source": False, "query": {"match_all": {}}, "size": 500, "sort": ["id"],
                "search_after": hits[-1]["sort"]}
    return ids


def check(args) -> int:
    rows = load_db_rows(args)
    db_ids = {int(row["id"]) for row in rows}
    es_ids = existing_ids(args)
    missing = sorted(db_ids - es_ids)
    extra = sorted(es_ids - db_ids)
    print(json.dumps({
        "db": len(db_ids), "es": len(es_ids),
        "missingInEs": missing[:50], "missingCount": len(missing),
        "extraInEs": extra[:50], "extraCount": len(extra),
        "consistent": not missing and not extra,
    }, ensure_ascii=False))
    return 0 if not missing and not extra else 1


def reindex(args) -> int:
    rows = load_db_rows(args)
    if args.recreate:
        try:
            es_request(args, "DELETE", f"/{args.index}")
        except SystemExit as exc:
            # 索引本来就不存在（404）时直接忽略，继续创建
            if "status\":404" not in str(exc) and "404" not in str(exc):
                raise
        es_request(args, "PUT", f"/{args.index}", build_index_body(args.dims))
    docs = [build_doc(row) for row in rows]
    if args.embed_endpoint:
        vectors = embed(args, [doc["text"] for doc in docs])
        if len(vectors) != len(docs):
            raise SystemExit(f"向量条数不匹配：docs={len(docs)} vectors={len(vectors)}")
        for doc, vec in zip(docs, vectors):
            doc["embedding"] = vec
    lines: list[str] = []
    for doc in docs:
        lines.append(json.dumps({"index": {"_index": args.index, "_id": doc["id"]}}, ensure_ascii=False))
        lines.append(json.dumps(doc, ensure_ascii=False))
    if lines:
        es_request(args, "POST", "/_bulk?refresh=true",
                   ("\n".join(lines) + "\n").encode("utf-8"),
                   content_type="application/x-ndjson")
    es_request(args, "POST", f"/{args.index}/_refresh")
    count = es_request(args, "GET", f"/{args.index}/_count").get("count", 0)
    print(json.dumps({"indexed": len(docs), "esCount": count, "dims": args.dims,
                      "embedded": bool(args.embed_endpoint)}, ensure_ascii=False))
    return 0


def main() -> int:
    p = argparse.ArgumentParser(description="5A 景区库 -> ES 全量重建 / 一致性巡检")
    p.add_argument("--es", default="http://127.0.0.1:9200")
    p.add_argument("--index", default="travel_attractions_n5a")
    p.add_argument("--mysql-host", default="127.0.0.1")
    p.add_argument("--mysql-port", type=int, default=3306)
    p.add_argument("--mysql-user", default="root")
    p.add_argument("--mysql-password", default=os.getenv("DB_PASSWORD", ""))
    p.add_argument("--database", default="sc_national_5a")
    p.add_argument("--table", default="scenic_spot")
    p.add_argument("--embed-endpoint", default="http://127.0.0.1:8101/v1/embeddings")
    p.add_argument("--model", default=DEFAULT_MODEL)
    p.add_argument("--dims", type=int, default=DEFAULT_DIMS)
    p.add_argument("--recreate", action="store_true", help="删索引并按当前 mapping 重建")
    p.add_argument("--check", action="store_true", help="只比对 DB/ES 的 id 集合")
    args = p.parse_args()
    if args.check:
        return check(args)
    return reindex(args)


if __name__ == "__main__":
    sys.exit(main())
