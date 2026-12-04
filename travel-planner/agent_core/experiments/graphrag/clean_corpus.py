"""把抓下来的 HTML 洗成纯文本，供 GraphRAG 索引。

只做"把页面噪声去掉、把正文留下来"这一件事，不用 readability 之类的
正文抽取库：这批页面（飞猪/去哪儿/新浪）正文都在 SSR 出来的 HTML 里，
粗暴去标签比通用抽取更稳，也不会把表格状的门票信息吃掉。

用法：python clean_corpus.py
"""

from __future__ import annotations

import html
import re
from pathlib import Path

RAW = Path(__file__).parent / "raw"
OUT = Path(__file__).parent / "corpus"

# 这些块整段丢：脚本、样式、注释、图片占位
DROP_BLOCKS = re.compile(
    r"<(script|style|noscript|svg)\b.*?</\1>|<!--.*?-->|<img\b[^>]*>", re.S | re.I
)
TAG = re.compile(r"<[^>]+>")
# 连续空白压成一个空格；但保留换行边界
SPACES = re.compile(r"[ \t\u3000]+")
BLANK = re.compile(r"\n{2,}")
# 纯符号/导航行（| · > 之类），对建模没帮助
NOISE_LINE = re.compile(r"^[\s\W_]{0,8}$")
# 页脚法务/客服块：去哪儿每篇都带一大坨，留着只会污染实体抽取
NOISE_KEYWORDS = (
    "反舞弊举报",
    "客服电话",
    "公司地址",
    "投诉邮箱",
    "邮编",
    "传真",
    "ICP",
    "增值电信业务",
    "Copyright",
    "版权所有",
    "京公网安备",
)

MIN_CHARS = 600


def clean(text: str) -> str:
    text = DROP_BLOCKS.sub("\n", text)
    text = re.sub(r"</(p|div|h\d|li|tr|section|article)>", "\n", text, flags=re.I)
    text = re.sub(r"<br\s*/?>", "\n", text, flags=re.I)
    text = TAG.sub("", text)
    text = html.unescape(text)
    lines = []
    for line in text.split("\n"):
        line = SPACES.sub(" ", line).strip()
        if not line or NOISE_LINE.match(line):
            continue
        if any(key in line for key in NOISE_KEYWORDS):
            continue
        lines.append(line)
    return BLANK.sub("\n\n", "\n".join(lines)).strip()


def main() -> None:
    OUT.mkdir(exist_ok=True)
    for old in OUT.glob("*.txt"):
        old.unlink()
    rows = []
    for src in sorted(RAW.glob("*.html")):
        raw = src.read_text(encoding="utf-8", errors="ignore")
        body = clean(raw)
        # 中文页面按"汉字数"判长度，比字符数靠谱
        han = len(re.findall(r"[\u4e00-\u9fa5]", body))
        rows.append((src.stem, han, body))
        if han < MIN_CHARS:
            print(f"skip {src.stem}: 汉字 {han} < {MIN_CHARS}")
            continue
        (OUT / f"{src.stem}.txt").write_text(body, encoding="utf-8")

    print(f"\n保留 {len(list(OUT.glob('*.txt')))}/{len(rows)} 篇")
    for stem, han, _ in sorted(rows, key=lambda r: -r[1]):
        print(f"  {stem}  {han:>6} 汉字")


if __name__ == "__main__":
    main()
