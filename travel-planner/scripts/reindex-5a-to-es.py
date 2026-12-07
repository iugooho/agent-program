#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把全国 5A 景区库（sc_national_5a.scenic_spot）灌进 Elasticsearch。

用途有三：
  1. 首次建索引并全量导入（Canal 只负责后续增量）。
  2. Canal 断链时做一次全量校准（--recreate 会删索引重建）。
  3. 补算语义向量的离线兜底（ES 本机模型不可用时由 --embed-with 计算）。

用法：
  python reindex-5a-to-es.py                    # 增量覆盖写，保留已有文档
  python reindex-5a-to-es.py --recreate          # 删索引重建后全量导入
  python reindex-5a-to-es.py --embed-with LOCAL  # 用本地模型算向量（需装 sentence-transformers）
  python reindex-5a-to-es.py --embed-with REMOTE --endpoint URL --api-key KEY --model NAME

依赖：requests（或 urllib，本脚本用标准库 urllib，零依赖）、pymysql、pypinyin。
"""

from __future__ import annotations

import argparse
import base64
import json
import math
import os
import sys
import time
import urllib.error
import urllib.request
from typing import Iterable

ES_INDEX = "travel_attractions_n5a"
VECTOR_DIMS = 384
VECTOR_FIELD = "embedding"

INDEX_BODY = {
    "settings": {
        "number_of_shards": 1,
        "number_of_replicas": 0,
        "analysis": {
            "filter": {
                "pinyin_filter": {
                    "type": "pinyin",
                    "keep_first_letter": True,
                    "keep_separate_first_letter": True,
                    "keep_full_pinyin": True,
                    "keep_original": True,
                    "limit_first_letter_length": 16,
                    "lowercase": True,
                    "remove_duplicated_term": True,
                },
                "edge_ngram_filter": {
                    "type": "edge_ngram",
                    "min_gram": 1,
                    "max_gram": 20,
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
            "fullName": {
                "type": "text",
                "analyzer": "cn_index_analyzer",
                "search_analyzer": "cn_search_analyzer",
            },
            "province": {"type": "keyword"},
            "city": {
                "type": "text",
                "analyzer": "cn_index_analyzer",
                "search_analyzer": "cn_search_analyzer",
                "fields": {"keyword": {"type": "keyword", "ignore_above": 128}},
            },
            "district": {"type": "keyword"},
            "level": {"type": "keyword"},
            "ratedYear": {"type": "integer"},
            "latitude": {"type": "double"},
            "longitude": {"type": "double"},
            "alias": {"type": "keyword"},
            "fullPinyin": {"type": "text", "analyzer": "keyword"},
            "address": {
                "type": "text",
                "analyzer": "cn_index_analyzer",
                "search_analyzer": "cn_search_analyzer",
            },
            "summary": {
                "type": "text",
                "analyzer": "cn_index_analyzer",
                "search_analyzer": "cn_search_analyzer",
            },
            "sourceName": {"type": "keyword"},
            "createTime": {"type": "date", "format": "yyyy-MM-dd'T'HH:mm:ss||strict_date_optional_time"},
            "text": {
                "type": "text",
                "analyzer": "cn_index_analyzer",
                "search_analyzer": "cn_search_analyzer",
            },
            VECTOR_FIELD: {
                "type": "dense_vector",
                "dims": VECTOR_DIMS,
                "index": True,
                "similarity": "cosine",
            },
            "suggest": {
                "type": "completion",
                "analyzer": "keyword",
                "preserve_separators": True,
                "preserve_position_increments": True,
                "max_input_length": 100,
            },
        }
    },
}


def http(method: str, url: str, body=None, timeout: float = 30.0):
    data = None
    headers = {"Content-Type": "application/json"}
    if body is not None:
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(url, data=data, method=method, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8", "replace")
            return resp.status, (json.loads(raw) if raw.strip() else {})
    except urllib.error.HTTPError as exc:
        raw = exc.read().decode("utf-8", "replace")
        return exc.code, (json.loads(raw) if raw.strip() else {"error": raw})


def es_root(host: str) -> str:
    return host.rstrip("/")


def build_search_text(row: dict) -> str:
    """拼一段给语义向量与全文共用的自然语言描述。"""
    parts = []
    for key in ("name", "fullName", "province", "city", "district", "level"):
        value = row.get(key)
        if value:
            parts.append(str(value))
    summary = (row.get("summary") or "").strip()
    if summary:
        parts.append(summary)
    return " ".join(parts)


def local_embedder(model_name: str):
    """本地句向量模型，首次调用会下载权重。"""
    from sentence_transformers import SentenceTransformer  # noqa: PLC0415

    model = SentenceTransformer(model_name)

    def embed(texts: list[str]) -> list[list[float]]:
        vectors = model.encode(texts, normalize_embeddings=True, show_progress_bar=False)
        return [v.tolist() for v in vectors]

    return embed, len(model.encode(["probe"], normalize_embeddings=True)[0])


def remote_embedder(endpoint: str, api_key: str, model: str, dims: int):
    """远程 embedding 接口（OpenAI 兼容 /v1/embeddings）。"""
    url = endpoint.rstrip("/") + "/embeddings"

    def embed(texts: list[str]) -> list[list[float]]:
        payload = {"model": model, "input": texts}
        req = urllib.request.Request(
            url,
            data=json.dumps(payload).encode("utf-8"),
            method="POST",
            headers={
                "Content-Type": "application/json",
                "Authorization": "Bearer " + api_key,
            },
        )
        with urllib.request.urlopen(req, timeout=60) as resp:
            data = json.loads(resp.read().decode("utf-8"))
        return [item["embedding"] for item in data["data"]]

    return embed, dims


# ---------------------------------------------------------------------------
# 本地确定性编码：必须与 Java EmbeddingEncoder#encodeLocal 逐位一致
# ---------------------------------------------------------------------------
# 为什么必须在 Python 里复刻一份：索引用 Python 脚本回填、查询用 Java 现场编码，
# 两侧算法只要差一个符号位，余弦相似度就完全失真（表现为「语义搜索什么也搜不到」）。
# 下面常量与 NGRAM_SIZES / MAX_CHARS / FNV 偏移量必须与 Java 侧保持同步。

NGRAM_SIZES = (1, 2, 3, 4)
MAX_CHARS = 120
HASH_PROJECTIONS = 6
FNV_OFFSET = 0xCBF29CE484222325
FNV_PRIME = 0x100000001B3
MASK64 = (1 << 64) - 1


def fnv1a(text: str) -> int:
    """与 Java 的 long 同语义：每步运算后截断到 64 位。"""
    h = FNV_OFFSET
    for ch in text:
        h ^= ord(ch)
        h = (h * FNV_PRIME) & MASK64
    return h


def local_hash_embed(texts: list[str], dims: int = VECTOR_DIMS) -> list[list[float]]:
    """字符 n-gram 哈希投影 + L2 归一化，逐位对齐 Java 实现。

    每个 gram 投影到 HASH_PROJECTIONS 个维度（gram、gram#1 … gram#5），
    各带独立符号位。单点投影在 384 维对短中文词太稀疏（「西湖」只占 6/384），
    6 点让向量稠密度落到 20% 以上，相似度才平滑可用。
    """
    out: list[list[float]] = []
    for raw in texts:
        normalized = " ".join(raw.strip().split(" ")).strip().lower()
        if len(normalized) > MAX_CHARS:
            normalized = normalized[:MAX_CHARS]
        compact = normalized.replace(" ", "")
        vector = [0.0] * dims
        if compact:
            for n in NGRAM_SIZES:
                for i in range(0, len(compact) - n + 1):
                    gram = compact[i : i + n]
                    weight = 1.0 / n
                    for proj in range(HASH_PROJECTIONS):
                        h = fnv1a(gram if proj == 0 else gram + "#" + str(proj))
                        idx = h % dims
                        sign = 1.0 if ((h >> 33) & 1) == 0 else -1.0
                        vector[idx] += sign * weight
        norm = math.sqrt(sum(v * v for v in vector))
        if norm > 1e-9:
            vector = [v / norm for v in vector]
        out.append(vector)
    return out


def local_embedder_hash(dims: int = VECTOR_DIMS):
    """包成与其它 embedder 相同的签名，方便 --embed-with hash 直接选用。"""

    def embed(texts: list[str]) -> list[list[float]]:
        return local_hash_embed(texts, dims)

    return embed, dims


def es_native_text_embedding(es: str, texts: list[str]) -> list[list[float]] | None:
    """尝试用 ES 内置的 text_embedding processor，本机模型不存在时返回 None。"""
    body = {
        "docs": [{"_index": ES_INDEX, "text": t} for t in texts],
        "field_map": {"text": VECTOR_FIELD},
    }
    status, resp = http("POST", es + "/_plugins/_text_embedding/processor/inference", body)
    if status not in (200, 201):
        status, resp = http("POST", es + "/_plugins/_inference_service/_internal/connector/_text_embedding/infer", body)
    if status >= 400:
        return None
    return [d.get(VECTOR_FIELD) for d in resp.get("docs", [])]


def load_rows(host: str, port: int, user: str, password: str, database: str, table: str):
    import pymysql  # noqa: PLC0415

    conn = pymysql.connect(
        host=host,
        port=port,
        user=user,
        password=password,
        database=database,
        charset="utf8mb4",
        cursorclass=pymysql.cursors.DictCursor,
    )
    sql = (
        "SELECT id, name, full_name AS fullName, province, city, district, level, "
        "rated_year AS ratedYear, latitude, longitude, alias, full_pinyin AS fullPinyin, "
        "summary, DATE_FORMAT(create_time, '%Y-%m-%dT%H:%i:%s') AS createTime "
        f"FROM {table} ORDER BY id"
    )
    with conn.cursor() as cur:
        cur.execute(sql)
        rows = list(cur.fetchall())
    conn.close()
    return rows


def to_doc(row: dict, embedding: list[float] | None) -> dict:
    doc = {
        "id": row["id"],
        "name": row.get("name") or "",
        "fullName": row.get("fullName") or "",
        "province": row.get("province") or "",
        "city": row.get("city") or "",
        "district": row.get("district") or "",
        "level": row.get("level") or "5A",
        "ratedYear": row.get("ratedYear"),
        "latitude": float(row["latitude"]) if row.get("latitude") is not None else None,
        "longitude": float(row["longitude"]) if row.get("longitude") is not None else None,
        "alias": row.get("alias") or "",
        "fullPinyin": row.get("fullPinyin") or "",
        "address": " ".join(
            v for v in (row.get("province"), row.get("city"), row.get("district")) if v
        ),
        "summary": row.get("summary") or "",
        "sourceName": "全国5A级景区库",
        "text": build_search_text(row),
        "suggest": {
            "input": [x for x in (row.get("name"), row.get("fullName")) if x],
            "weight": int(row.get("ratedYear") or 2000),
        },
    }
    if row.get("createTime"):
        doc["createTime"] = row["createTime"]
    if embedding:
        doc[VECTOR_FIELD] = embedding
    return doc


def bulk_index(es: str, docs: Iterable[dict], batch: int = 300) -> tuple[int, int]:
    ok = 0
    fail = 0
    buffer: list[dict] = []
    for doc in docs:
        buffer.append(doc)
        if len(buffer) >= batch:
            o, f = _flush(es, buffer)
            ok += o
            fail += f
            buffer = []
    if buffer:
        o, f = _flush(es, buffer)
        ok += o
        fail += f
    return ok, fail


def _flush(es: str, docs: list[dict]) -> tuple[int, int]:
    lines: list[str] = []
    for doc in docs:
        lines.append(json.dumps({"index": {"_index": ES_INDEX, "_id": doc["id"]}}))
        lines.append(json.dumps(doc, ensure_ascii=False))
    payload = "\n".join(lines) + "\n"
    req = urllib.request.Request(
        es + "/_bulk?refresh=true",
        data=payload.encode("utf-8"),
        method="POST",
        headers={"Content-Type": "application/x-ndjson"},
    )
    with urllib.request.urlopen(req, timeout=120) as resp:
        data = json.loads(resp.read().decode("utf-8"))
    if data.get("errors"):
        failed = [i for i in data["items"] if i.get("index", {}).get("status", 200) >= 300]
        for item in failed[:3]:
            print("[bulk] error:", json.dumps(item, ensure_ascii=False)[:300], file=sys.stderr)
        return len(docs) - len(failed), len(failed)
    return len(docs), 0


def main() -> int:
    global ES_INDEX, VECTOR_DIMS
    parser = argparse.ArgumentParser(description="把 5A 景区库灌进 Elasticsearch")
    parser.add_argument("--es", default=os.getenv("ES_URL", "http://localhost:9200"))
    parser.add_argument("--index", default=ES_INDEX)
    parser.add_argument("--mysql-host", default=os.getenv("DB_HOST", "127.0.0.1"))
    parser.add_argument("--mysql-port", type=int, default=int(os.getenv("DB_PORT", "3306")))
    parser.add_argument("--mysql-user", default=os.getenv("DB_USERNAME", "root"))
    parser.add_argument("--mysql-password", default=os.getenv("DB_PASSWORD", "123456"))
    parser.add_argument("--database", default="sc_national_5a")
    parser.add_argument("--table", default="scenic_spot")
    parser.add_argument("--recreate", action="store_true", help="删索引重建后全量导入")
    parser.add_argument(
        "--embed-with",
        choices=["none", "es", "local", "hash", "remote"],
        default="none",
        help="语义向量来源：none 不算 / es 用 ES 内置模型 / local 本地句向量模型 / "
        "hash 本地确定性哈希（与 Java EmbeddingEncoder 逐位一致）/ remote 远程接口",
    )
    parser.add_argument("--local-model", default="shibing624/text2vec-base-chinese")
    parser.add_argument("--endpoint", default=os.getenv("EMBED_ENDPOINT", ""))
    parser.add_argument("--api-key", default=os.getenv("EMBED_API_KEY", ""))
    parser.add_argument("--model", default=os.getenv("EMBED_MODEL", "text-embedding-3-small"))
    parser.add_argument("--dims", type=int, default=VECTOR_DIMS)
    args = parser.parse_args()

    ES_INDEX = args.index
    VECTOR_DIMS = args.dims
    INDEX_BODY["mappings"]["properties"][VECTOR_FIELD]["dims"] = VECTOR_DIMS

    es = es_root(args.es)
    status, health = http("GET", es + "/_cluster/health")
    if status >= 400:
        print("ES 不可达:", health, file=sys.stderr)
        return 1
    print(f"[es] status={health.get('status')} url={es}")

    if args.recreate:
        http("DELETE", es + "/" + ES_INDEX)
        status, resp = http("PUT", es + "/" + ES_INDEX, INDEX_BODY)
        print(f"[es] create index {ES_INDEX} -> {status}")
        if status >= 400:
            print(resp, file=sys.stderr)
            return 1
        time.sleep(1)

    rows = load_rows(
        args.mysql_host,
        args.mysql_port,
        args.mysql_user,
        args.mysql_password,
        args.database,
        args.table,
    )
    print(f"[mysql] rows={len(rows)}")

    embed = None
    if args.embed_with == "local":
        embed, dims = local_embedder(args.local_model)
        if dims != VECTOR_DIMS:
            print(f"[warn] 本地模型维度 {dims} 与索引 {VECTOR_DIMS} 不一致", file=sys.stderr)
    elif args.embed_with == "hash":
        embed, _ = local_embedder_hash(VECTOR_DIMS)
        print(f"[embed] 使用本地哈希编码 (dims={VECTOR_DIMS})，与 Java 侧逐位一致")
    elif args.embed_with == "remote":
        if not args.endpoint or not args.api_key:
            print("[error] remote 模式需要 --endpoint 与 --api-key", file=sys.stderr)
            return 1
        embed, _ = remote_embedder(args.endpoint, args.api_key, args.model, args.dims)

    docs = []
    if args.embed_with == "es":
        texts = [build_search_text(r) for r in rows]
        vectors = es_native_text_embedding(es, texts)
        if vectors is None:
            print("[warn] ES 内置推理不可用，本次不写向量（可用 --embed-with local）", file=sys.stderr)
        for row, vec in zip(rows, vectors or [None] * len(rows)):
            docs.append(to_doc(row, vec))
    elif embed is not None:
        batch = 32
        for start in range(0, len(rows), batch):
            chunk = rows[start : start + batch]
            vecs = embed([build_search_text(r) for r in chunk])
            for row, vec in zip(chunk, vecs):
                docs.append(to_doc(row, vec))
            print(f"[embed] {start + len(chunk)}/{len(rows)}", end="\r")
        print()
    else:
        docs = [to_doc(r, None) for r in rows]

    ok, fail = bulk_index(es, docs)
    print(f"[bulk] success={ok} failed={fail}")

    status, count = http("GET", es + "/" + ES_INDEX + "/_count")
    print(f"[es] docs.count={count.get('count')}")
    return 0 if fail == 0 else 2


if __name__ == "__main__":
    raise SystemExit(main())
