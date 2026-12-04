"""抓官方来源页，洗成纯文本，落到 official/raw/<source_id>.txt。

只抓 sources.json 里登记过的链接——加一条源必须同时登记 issuer / tier，
避免"随手搜到的攻略"混进官方层。

用法：python official/fetch_official.py [--force]
输出：official/raw/*.txt、official/fetch_report.json
"""

from __future__ import annotations

import json
import re
import sys
from datetime import datetime
from pathlib import Path

import requests

BASE = Path(__file__).parent
ROOT = BASE.parent
sys.path.insert(0, str(ROOT))

from clean_corpus import clean  # noqa: E402

RAW = BASE / "raw"
REPORT = BASE / "fetch_report.json"
SOURCES = json.loads((BASE / "sources.json").read_text(encoding="utf-8"))

HEADERS = {
    "User-Agent": (
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
        "(KHTML, like Gecko) Chrome/124.0 Safari/537.36"
    ),
    "Accept-Language": "zh-CN,zh;q=0.9",
}
# 政府站正文常有大量导航，清洗后仍可能留一堆"当前位置"；这些短行对事实校验无害
MIN_CHARS = 200


def fetch(url: str) -> str:
    resp = requests.get(url, headers=HEADERS, timeout=25)
    resp.raise_for_status()
    # 部分政府站按 GBK 返回
    if not resp.encoding or resp.encoding.lower() in ("iso-8859-1", "ascii"):
        resp.encoding = resp.apparent_encoding or "utf-8"
    return resp.text


def main() -> None:
    force = "--force" in sys.argv
    RAW.mkdir(exist_ok=True)
    report: dict[str, dict] = {}
    for sid, meta in SOURCES.items():
        out = RAW / f"{sid}.txt"
        if out.exists() and not force:
            text = out.read_text(encoding="utf-8")
            report[sid] = {"status": "cached", "chars": len(text)}
            print(f"[cached] {sid}  {len(text)} 字")
            continue
        try:
            html = fetch(meta["url"])
            text = clean(html)
            text = re.sub(r"\n{2,}", "\n", text).strip()
            if len(text) < MIN_CHARS:
                report[sid] = {"status": "too_short", "chars": len(text)}
                print(f"[short ] {sid}  只有 {len(text)} 字，可能被反爬")
                continue
            out.write_text(text, encoding="utf-8")
            report[sid] = {
                "status": "ok",
                "chars": len(text),
                "url": meta["url"],
                "fetched_at": datetime.now().isoformat(timespec="seconds"),
            }
            print(f"[ok    ] {sid}  {len(text)} 字")
        except Exception as exc:  # noqa: BLE001 - 单源失败不影响其他源
            report[sid] = {"status": "error", "error": f"{type(exc).__name__}: {exc}"}
            print(f"[error ] {sid}  {type(exc).__name__}: {exc}")
    REPORT.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\n报告：{REPORT}")


if __name__ == "__main__":
    main()
