# -*- coding: utf-8 -*-
"""给 attractions / hotels 索引加 name.pinyin 子字段（整词拼音）。"""
import io
import json

BASE = "C:/Users/l/Downloads/agent-program-hbtest/agent-program-hbtest/travel-planner/docker/es/"
OUT = "D:/mysql-dev/idx/"

# 整词拼音分析器：关键字分词 + pinyin 过滤器，keep_joined_full_pinyin 输出 xihushidi
PINYIN_ANALYZER = {
    "type": "custom",
    "tokenizer": "keyword",
    "filter": ["lowercase", "pinyin_filter"],
}

for fname, index in [("attractions-index.json", "travel_attractions"),
                     ("hotels-index.json", "travel_hotels")]:
    path = BASE + fname
    with io.open(path, encoding="utf-8") as fh:
        d = json.load(fh)

    analysis = d["settings"]["index"]["analysis"]
    analysis["analyzer"]["pinyin_analyzer"] = PINYIN_ANALYZER

    props = d["mappings"]["properties"]
    name_field = props["name"]
    name_field.setdefault("fields", {})
    name_field["fields"]["pinyin"] = {
        "type": "text",
        "analyzer": "pinyin_analyzer",
        "search_analyzer": "pinyin_analyzer",
    }

    with io.open(path, "w", encoding="utf-8", newline="\n") as fh:
        json.dump(d, fh, ensure_ascii=False, indent=2)
        fh.write("\n")

    with io.open(OUT + index + "-body.json", "w", encoding="utf-8", newline="") as fh:
        fh.write(json.dumps(d, ensure_ascii=False))
    print("patched", fname, "name.fields =", list(name_field["fields"].keys()))
