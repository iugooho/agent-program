# -*- coding: utf-8 -*-
"""给 name 增加 initials 子字段：拼音首字母 + edge_ngram 前缀。

目的：suggest?q=xh 能命中「西溪湿地」（x + i 的首字母 x、x）。
实现：新过滤器 first_letter_only —— 复用 pinyin 插件但只保留首字母，
      再串 edge_ngram 生成 x / xx / xx... 的前缀集合。
"""
import io
import json

BASE = "C:/Users/l/Downloads/agent-program-hbtest/agent-program-hbtest/travel-planner/docker/es/"
OUT = "D:/mysql-dev/idx/"

for fname, index in [("attractions-index.json", "travel_attractions"),
                     ("hotels-index.json", "travel_hotels")]:
    path = BASE + fname
    with io.open(path, encoding="utf-8") as fh:
        d = json.load(fh)

    analysis = d["settings"]["index"]["analysis"]

    # 只保留首字母的 pinyin 过滤器
    analysis["filter"]["initials_filter"] = {
        "type": "pinyin",
        "keep_first_letter": True,
        "keep_separate_first_letter": True,
        "keep_full_pinyin": False,
        "keep_joined_full_pinyin": False,
        "keep_original": False,
        "limit_first_letter_length": 32,
        "lowercase": True,
        "remove_duplicated_term": False,
    }
    analysis["analyzer"]["initials_index_analyzer"] = {
        "type": "custom",
        "tokenizer": "keyword",
        "filter": ["lowercase", "initials_filter", "edge_ngram_filter"],
    }
    analysis["analyzer"]["initials_search_analyzer"] = {
        "type": "custom",
        "tokenizer": "keyword",
        "filter": ["lowercase", "initials_filter"],
    }

    props = d["mappings"]["properties"]
    props["name"]["fields"]["initials"] = {
        "type": "text",
        "analyzer": "initials_index_analyzer",
        "search_analyzer": "initials_search_analyzer",
    }

    with io.open(path, "w", encoding="utf-8", newline="\n") as fh:
        json.dump(d, fh, ensure_ascii=False, indent=2)
        fh.write("\n")
    with io.open(OUT + index + "-body.json", "w", encoding="utf-8", newline="") as fh:
        fh.write(json.dumps(d, ensure_ascii=False))
    print("patched", fname, "name.fields =", list(props["name"]["fields"].keys()))
