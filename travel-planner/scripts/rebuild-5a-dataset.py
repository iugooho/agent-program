# -*- coding: utf-8 -*-
"""从搜狐文章的 5A 名单表格重建 sc_national_5a.scenic_spot。

关键点
------
1. 表格是「残缺 HTML」：每个省的**首行** 4 列（省份/数量/名称/年份），
   其余行只有 **2 列**（名称/年份）。旧解析脚本假设每行都是 4 列，
   于是把「名称」当成了「省份」，继而在剥离行政区前缀时把名字切坏，
   造成「青海湖风景区」变成「湖风景区」这类残缺 name。
2. 省份要用「向后继承」：遇到 4 列行才更新当前省份，2 列行沿用上一个。
3. name / full_name 的关系固定为：
   - full_name = 表格里的原始名称
   - name      = 剥离行政区前缀后的景区名

用法
----
    python travel-planner/scripts/rebuild-5a-dataset.py --html sohu-raw.html
    python travel-planner/scripts/rebuild-5a-dataset.py --html sohu-raw.html --apply

不带 --apply 时只打印统计与前 20 条，不写库。
"""

from __future__ import annotations

import argparse
import io
import re
import sys
from typing import Iterable

# 括号占位符：str.format 会把 {} 当占位符，所以一律用 %%s 而不是 f-string/format

PROVINCES = [
    "北京市", "天津市", "河北省", "山西省", "内蒙古自治区",
    "辽宁省", "吉林省", "黑龙江省", "上海市", "江苏省",
    "浙江省", "安徽省", "福建省", "江西省", "山东省",
    "河南省", "湖北省", "湖南省", "广东省", "广西壮族自治区",
    "海南省", "重庆市", "四川省", "贵州省", "云南省",
    "西藏自治区", "陕西省", "甘肃省", "青海省", "宁夏回族自治区",
    "新疆维吾尔自治区", "新疆生产建设兵团", "香港特别行政区", "澳门特别行政区", "台湾省",
]

# 景区名里常见、但不该被当成行政区前缀吃掉的词，用于兜底校验
KEEP = ("古城", "故里", "古镇", "古街", "古村")

# 省级简称，用于「山东沂蒙山旅游区」「河南嵩山」这类不带「省」字的写法
PROVINCE_ALIASES = (
    "内蒙古", "黑龙江", "北京", "天津", "上海", "重庆", "河北", "山西", "辽宁", "吉林",
    "江苏", "浙江", "安徽", "福建", "江西", "山东", "河南", "湖北", "湖南", "广东",
    "广西", "海南", "四川", "贵州", "云南", "西藏", "陕西", "甘肃", "青海", "宁夏",
    "新疆", "香港", "澳门", "台湾",
)

# 直辖市 / 特别行政区：城市级就是它自己
MUNICIPALITIES = (
    "北京市", "天津市", "上海市", "重庆市", "香港特别行政区", "澳门特别行政区",
)

# 真实景区名常见后缀，用于「剥过头」兜底判断
SITE_SUFFIX = re.compile(
    r"(景区|旅游区|风景区|风景名胜区|度假区|度假世界|游览区|博览区|风光带|繁育研究基地|影视城|公园|故里|古城|古镇|古街|古村|博物院|博物馆|遗址|寺|宫|湖|山|岛|沟|洞|塔|园)"
)
# 以景区类词收尾，用于判断「剥掉这一段之后，剩下的仍像一个完整景区名」：
# 要求地名段本身有 2 个字以上（如「沂蒙山」），避免把「青海湖风景区」的
# 「青海」当成省名剥掉而留下「湖风景区」。
SITE_TAILS = (
    "景区", "旅游区", "风景区", "风景名胜区", "度假区", "度假世界", "游览区",
    "博览区", "风光带", "繁育研究基地", "影视城", "公园", "故里", "古城", "古镇",
    "古街", "古村", "博物院", "博物馆", "遗址", "寺", "宫", "湖", "山", "岛",
    "沟", "洞", "塔", "园",
)


def core_name_length(text: str) -> int:
    """去掉结尾的景区类后缀与括注后，还剩多少个字。

    「湖风景区」去掉「风景区」只剩「湖」，属于「地名段不足 2 字」，
    说明这一刀会切进景区本名（青海湖风景区 被剥成 湖风景区）。
    """
    if not text:
        return 0
    value = text
    if value[-1] in ")\uff09":
        value = value[:-1]
    for tail in sorted(SITE_TAILS, key=len, reverse=True):
        if value.endswith(tail):
            return len(value) - len(tail)
    return len(value)


def ends_with_site_suffix(text: str) -> bool:
    """文字是否以景区类词收尾（容忍结尾有一对括号）。"""
    if not text:
        return False
    value = text
    if value[-1] in ")）":
        value = value[:-1]
    return any(value.endswith(tail) for tail in SITE_TAILS)


def cell_texts(row_html: str) -> list[str]:
    """把一行 <tr> 拆成纯文本单元格。"""
    cells = re.findall(r"<td.*?</td>", row_html, re.S)
    values = []
    for cell in cells:
        text = re.sub(r"<[^>]+>", "", cell)
        values.append(text.replace("\u00a0", " ").strip())
    return values


def parse_rows(html: str) -> list[tuple[str, str, str]]:
    """解析出 (省份, 名称, 评定年份) 列表。"""
    tables = re.findall(r"<table.*?</table>", html, re.S)
    if not tables:
        raise SystemExit("没有找到表格")
    rows = re.findall(r"<tr.*?</tr>", tables[0], re.S)
    result: list[tuple[str, str, str]] = []
    province = ""
    for raw in rows[1:]:
        values = cell_texts(raw)
        if len(values) == 4:
            province, _count, name, year = values
            if province == "总计":
                continue
        elif len(values) == 2:
            name, year = values
        else:
            continue
        name = name.strip()
        if not name:
            continue
        result.append((province, name, year))
    return result


def strip_year(year: str) -> int:
    digits = re.sub(r"[^0-9]", "", year or "")
    return int(digits) if digits else 0


def name_leftover(text: str) -> bool:
    # 名字以单字地名后缀开头，说明行政区划被切断了尾部（温州 + 市刘伯温故里景区）
    return bool(text) and text[0] in ('市', '区', '县', '州', '旗', '盟') and len(text) > 2


def _pinyin_modules():
    """延迟导入 pypinyin：只有真要生成拼音时才需要它。"""
    try:
        from pypinyin import Style, lazy_pinyin
    except ImportError as exc:  # pragma: no cover
        raise SystemExit("缺少依赖 pypinyin，请先 pip install pypinyin") from exc
    return Style, lazy_pinyin


def pinyin_alias(name: str) -> str:
    """景区名 → 拼音首字母串，例：西湖风景区 → xhfjq。"""
    Style, lazy_pinyin = _pinyin_modules()
    parts = lazy_pinyin(name, style=Style.FIRST_LETTER, errors="ignore")
    return "".join(p for p in parts if p.isalnum()).lower()[:200]


def pinyin_full(name: str) -> str:
    """景区名 → 全拼，例：西湖风景区 → xihufengjingqu。"""
    Style, lazy_pinyin = _pinyin_modules()
    parts = lazy_pinyin(name, style=Style.NORMAL, errors="ignore")
    return "".join(p for p in parts if p.isalnum()).lower()[:200]


def with_pinyin(item: dict) -> dict:
    """补齐 alias / full_pinyin / summary 三个派生列。"""
    base = item.get("name") or item.get("full_name") or ""
    filled = dict(item)
    filled["alias"] = pinyin_alias(base)
    filled["full_pinyin"] = pinyin_full(base)
    parts = [item.get("province") or "", item.get("city") or "", item.get("district") or ""]
    filled["summary"] = " ".join(p for p in parts if p).strip() or (item.get("province") or "")
    return filled


def norm(text: str) -> str:
    """全角字符归一成半角。

    Windows 上从搜狐页面抓下来的正文夹着不少全角符号（「风景区」的「区」、
    「博物院」的「院」都可能来自全角码位），Python 的 re 不会把全角「区」
    当成「\u533a」，判定「以景区后缀收尾」时会全部落空。
    """
    out = []
    for ch in text:
        code = ord(ch)
        if 0xFF01 <= code <= 0xFF5E:
            ch = chr(code - 0xFEE0)
        elif code == 0x3000:
            ch = " "
        out.append(ch)
    return "".join(out)


def has_site_suffix(text: str) -> bool:
    """判断一段文字里是否还带着景区类后缀，用来防止把景区名剥掉。"""
    return bool(text) and SITE_SUFFIX.search(text) is not None


def restore_slots(value: str, keep: list[str]) -> str:
    """把 {0} {1} 这类占位符还原成原始括注文本。"""
    return re.sub(r"\{(\d+)\}", lambda m: keep[int(m.group(1))], value)


def split_name(full_name: str, province: str) -> tuple[str, str, str]:
    """把「北京市东城区故宫博物院」拆成 (景区名, 城市, 区县)。

    统一规则（不满足就什么都不剥，宁可名字长一点也不切坏）：

    1. 括号里的补充说明先保护起来（(神路-定陵-长陵-昭陵)），避免把
       「神路」当成地名吃掉；
    2. 向左逐轮剥行政区划段，每轮重跑「已知省份 → 省级简称别名 → 地级市 →
       区县旗」，剥掉一段就从头再来，直到全剥不动；
    3. 每一步剥之前检查「剩下的名字里是否还含有景区类后缀」。若一剥就
       没有后缀了，说明这一步会切到景区的名字，停止；
    4. 收尾若名字仍以单字地名后缀开头（「温州 / 市刘伯温故里景区」），
       把这一个字补回 city/district；
    5. 全部做完再兜一次底：没有景区类后缀就回退到「只去括注、只去省份」。
    """
    raw = full_name.strip()
    keep: list[str] = []

    def protect(match):
        # 「（永定·南靖）」「（通州）」这类括注属于名字的一部分，同时登记成可剥前缀
        keep.append(match.group(0))
        inner = match.group(0).strip("（）()")
        if inner:
            strip_prefixes.append(inner)
        return "{%d}" % (len(keep) - 1)

    strip_prefixes: list[str] = list(PROVINCES) + list(PROVINCE_ALIASES)
    text = norm(re.sub(r"[（(].*?[)）]", protect, norm(raw)))

    pattern_city = re.compile(r"^(?:.{2,10}?(?:自治州|地区|盟|市|州))")
    pattern_district = re.compile(r"^(?:.{1,10}?(?:自治州|地区|盟|市|区|县|旗|州))")
    city = ""
    district = ""

    changed = True
    while changed:
        changed = False
        for prefix in strip_prefixes:
            # 省级 / 简称 / 括注前缀：剥完至少剩 3 个字，且剩下那段要以
            # 「景区 / 旅游区 / 公园…」这类词**收尾**才算地名。
            # 只判「含后缀」会把「青海湖风景区」的「青海」剥掉（剩下「湖风景区」
            # 里含「风景区」但不是以它结尾），误伤真实景区名。
            rest = text[len(prefix):]
            if text.startswith(prefix) and len(rest) >= 3 and ends_with_site_suffix(rest) \
                    and core_name_length(rest) >= 2 and not name_leftover(rest):
                text = rest
                changed = True
                break
        if changed:
            continue
        for pattern, is_city in ((pattern_city, True), (pattern_district, False)):
            m = pattern.match(text)
            if not m:
                continue
            tail = text[len(m.group(0)):]
            if ends_with_site_suffix(tail) and core_name_length(tail) >= 2 \
                    and not name_leftover(tail):
                if is_city and not city:
                    city = m.group(0)
                if not is_city and not district:
                    district = m.group(0)
                text = tail
                changed = True
                break
        if changed:
            continue

    # 收尾：名字仍以单字地名后缀开头，说明某段被切断了尾巴，补回 city/district
    while name_leftover(text):
        if text.startswith("{"):
            # 名字以被保护的括注开头，说明景区名本身就是括注，不能再剥
            break
        head = text[:1]
        if head in ("市", "州", "盟"):
            city = (city or "") + head
        else:
            district = (district or "") + head
        text = text[1:]

    name = restore_slots(text, keep).strip()
    if not name:
        name = raw

    # 城市列偶尔残留「江苏省连云港市」这种「省+市」写法，去掉省级前缀
    if city:
        for prefix in PROVINCES:
            if city.startswith(prefix) and len(city) > len(prefix):
                city = city[len(prefix):]
                break

    # 直辖市 / 特别行政区：city 就地取省份，避免城市列留空
    if not city and province in MUNICIPALITIES:
        city = province

    # 兜底：剥过头时回退到「只剥省级 + 括注前缀」
    if not has_site_suffix(name) and has_site_suffix(raw):
        name = restore_slots(text=raw, keep=keep)
        for prefix in strip_prefixes:
            while name.startswith(prefix) and len(name) > len(prefix) + 1:
                name = name[len(prefix):]
        name = name.strip()
        city = province if province in MUNICIPALITIES else ""
        district = ""

    return name, city, district


def rebuild(html: str) -> list[dict]:
    rows = parse_rows(html)
    out = []
    for province, full_name, year in rows:
        name, city, district = split_name(full_name, province)
        out.append(
            with_pinyin(
                {
                    "province": province,
                    "full_name": full_name,
                    "name": name,
                    "city": city,
                    "district": district,
                    "rated_year": strip_year(year),
                }
            )
        )
    return out


def report(items: Iterable[dict]) -> None:
    items = list(items)
    print("总条数:", len(items))
    bad = [i for i in items if i["name"] == i["full_name"] and len(i["full_name"]) > 12]
    print("名字未剥离（可疑）:", len(bad))
    for i in bad[:10]:
        print("  ", i["province"], "|", i["full_name"], "->", i["name"])
    print("--- 前 20 条 ---")
    for i in items[:20]:
        print(
            f'{i["province"]:<8} {i["city"]:<8} {i["district"]:<8} '
            f'{i["name"]:<28} <- {i["full_name"]} ({i["rated_year"]})'
        )
    print("--- 青海省条目 ---")
    for i in items:
        if i["province"] == "青海省":
            print(f'  {i["name"]:<20} <- {i["full_name"]}')


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--html", required=True, help="截取的名单 HTML 文件")
    ap.add_argument("--apply", action="store_true", help="写回 MySQL")
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=3306)
    ap.add_argument("--user", default="root")
    ap.add_argument("--password", default="123456")
    ap.add_argument("--database", default="sc_national_5a")
    args = ap.parse_args()

    html = io.open(args.html, encoding="utf-8", errors="replace").read()
    items = rebuild(html)
    report(items)
    if not args.apply:
        print("\n（未写库，加 --apply 生效）")
        return 0

    import pymysql  # 延迟导入，纯打印模式不需要

    conn = pymysql.connect(
        host=args.host, port=args.port, user=args.user,
        password=args.password, charset="utf8mb4", autocommit=False,
    )
    try:
        with conn.cursor() as cur:
            cur.execute(f"SELECT COUNT(*) FROM {args.database}.scenic_spot")
            before = cur.fetchone()[0]
            print(f"\n库中原有 {before} 行，将整体替换为 {len(items)} 行")
            cur.execute(f"TRUNCATE TABLE {args.database}.scenic_spot")
            sql = (
                f"INSERT INTO {args.database}.scenic_spot "
                "(name, full_name, province, city, district, level, rated_year,"
                " alias, full_pinyin, summary) "
                "VALUES (%s, %s, %s, %s, %s, '5A', %s, %s, %s, %s)"
            )
            cur.executemany(
                sql,
                [
                    (
                        i["name"], i["full_name"], i["province"], i["city"],
                        i["district"], i["rated_year"], i["alias"], i["full_pinyin"], i["summary"],
                    )
                    for i in items
                ],
            )
            conn.commit()
            cur.execute(f"SELECT COUNT(*) FROM {args.database}.scenic_spot")
            print("写入完成，现有行数:", cur.fetchone()[0])
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
