"""跨境/多国行程的城市框架与提示清单。

边界说明（刻意保守）：
- 这里只做三件事：识别境外目的地、给出与政策无关的客观事实（时区/货币/插座）、
  生成"出发前必须自己核实"的清单；
- 不提供任何签证结论（免签/落地签/电子签都不判断），因为政策按月变化，
  写死就是编造；一律指向该国驻华使领馆与移民局官方渠道；
- 国际交通只做时长与价格的区间估算，不能当作可预订班次。
"""

from __future__ import annotations

from typing import Any

# 常见目的地国家/地区的客观事实（时区、货币、插座电压），不含签证判断
COUNTRY_FACTS: dict[str, dict[str, str]] = {
    "日本": {"tz": "UTC+9（比北京快 1 小时）", "currency": "日元 JPY", "plug": "A 型两脚扁插，100V"},
    "韩国": {"tz": "UTC+9（比北京快 1 小时）", "currency": "韩元 KRW", "plug": "C/F 型圆脚，220V"},
    "泰国": {"tz": "UTC+7（比北京慢 1 小时）", "currency": "泰铢 THB", "plug": "A/B/C 型，220V"},
    "新加坡": {"tz": "UTC+8（与北京同时区）", "currency": "新加坡元 SGD", "plug": "G 型三脚方插，230V"},
    "马来西亚": {"tz": "UTC+8（与北京同时区）", "currency": "林吉特 MYR", "plug": "G 型三脚方插，240V"},
    "越南": {"tz": "UTC+7（比北京慢 1 小时）", "currency": "越南盾 VND", "plug": "A/C 型，220V"},
    "印度尼西亚": {"tz": "UTC+8（与北京同时区，部分地区 UTC+9）", "currency": "印尼盾 IDR", "plug": "C/F 型圆脚，230V"},
    "菲律宾": {"tz": "UTC+8（与北京同时区）", "currency": "菲律宾比索 PHP", "plug": "A/B/C 型，220V"},
    "阿联酋": {"tz": "UTC+4（比北京慢 4 小时）", "currency": "迪拉姆 AED", "plug": "G 型三脚方插，230V"},
    "土耳其": {"tz": "UTC+3（比北京慢 5 小时）", "currency": "里拉 TRY", "plug": "C/F 型圆脚，230V"},
    "英国": {"tz": "UTC+0（冬令时比北京慢 8 小时）", "currency": "英镑 GBP", "plug": "G 型三脚方插，230V"},
    "法国": {"tz": "UTC+1（冬令时比北京慢 7 小时）", "currency": "欧元 EUR", "plug": "C/E 型圆脚，230V"},
    "意大利": {"tz": "UTC+1（冬令时比北京慢 7 小时）", "currency": "欧元 EUR", "plug": "C/F/L 型，230V"},
    "德国": {"tz": "UTC+1（冬令时比北京慢 7 小时）", "currency": "欧元 EUR", "plug": "C/F 型圆脚，230V"},
    "西班牙": {"tz": "UTC+1（冬令时比北京慢 7 小时）", "currency": "欧元 EUR", "plug": "C/F 型圆脚，230V"},
    "瑞士": {"tz": "UTC+1（冬令时比北京慢 7 小时）", "currency": "瑞士法郎 CHF", "plug": "J 型三脚，230V"},
    "美国": {"tz": "UTC-5 至 UTC-10（本土跨 4 个时区）", "currency": "美元 USD", "plug": "A/B 型，120V"},
    "加拿大": {"tz": "UTC-3.5 至 UTC-8", "currency": "加元 CAD", "plug": "A/B 型，120V"},
    "澳大利亚": {"tz": "UTC+8 至 UTC+11（随州与夏令时变化）", "currency": "澳元 AUD", "plug": "I 型八字插，230V"},
    "新西兰": {"tz": "UTC+12（夏令时 UTC+13）", "currency": "新西兰元 NZD", "plug": "I 型八字插，230V"},
    "埃及": {"tz": "UTC+2（比北京慢 6 小时）", "currency": "埃及镑 EGP", "plug": "C/F 型圆脚，220V"},
    "俄罗斯": {"tz": "UTC+2 至 UTC+12", "currency": "卢布 RUB", "plug": "C/F 型圆脚，220V"},
    "马尔代夫": {"tz": "UTC+5（比北京慢 3 小时）", "currency": "拉菲亚 MVR / 美元通用", "plug": "G 型三脚方插，230V"},
    "斯里兰卡": {"tz": "UTC+5:30（比北京慢 2.5 小时）", "currency": "斯里兰卡卢比 LKR", "plug": "D/G 型，230V"},
    "尼泊尔": {"tz": "UTC+5:45（比北京慢 2 小时 15 分）", "currency": "尼泊尔卢比 NPR", "plug": "C/D 型，230V"},
}

# 常见境外城市 → 国家；模型给的是城市名时也能识别
CITY_TO_COUNTRY: dict[str, str] = {
    "东京": "日本", "大阪": "日本", "京都": "日本", "北海道": "日本", "冲绳": "日本", "名古屋": "日本",
    "首尔": "韩国", "釜山": "韩国", "济州": "韩国", "济州岛": "韩国",
    "曼谷": "泰国", "清迈": "泰国", "普吉": "泰国", "普吉岛": "泰国", "芭提雅": "泰国",
    "吉隆坡": "马来西亚", "沙巴": "马来西亚", "槟城": "马来西亚",
    "河内": "越南", "胡志明": "越南", "岘港": "越南", "芽庄": "越南",
    "巴厘岛": "印度尼西亚", "雅加达": "印度尼西亚",
    "长滩岛": "菲律宾", "马尼拉": "菲律宾", "宿务": "菲律宾",
    "迪拜": "阿联酋", "阿布扎比": "阿联酋",
    "伊斯坦布尔": "土耳其", "卡帕多奇亚": "土耳其",
    "伦敦": "英国", "爱丁堡": "英国",
    "巴黎": "法国", "尼斯": "法国",
    "罗马": "意大利", "米兰": "意大利", "威尼斯": "意大利", "佛罗伦萨": "意大利",
    "柏林": "德国", "慕尼黑": "德国", "法兰克福": "德国",
    "巴塞罗那": "西班牙", "马德里": "西班牙",
    "苏黎世": "瑞士", "因特拉肯": "瑞士", "少女峰": "瑞士",
    "纽约": "美国", "洛杉矶": "美国", "旧金山": "美国", "夏威夷": "美国", "拉斯维加斯": "美国",
    "温哥华": "加拿大", "多伦多": "加拿大",
    "悉尼": "澳大利亚", "墨尔本": "澳大利亚", "黄金海岸": "澳大利亚",
    "奥克兰": "新西兰", "皇后镇": "新西兰",
    "开罗": "埃及", "莫斯科": "俄罗斯", "圣彼得堡": "俄罗斯",
    "马累": "马尔代夫", "科伦坡": "斯里兰卡", "加德满都": "尼泊尔",
}


def detect(destinations: list[Any]) -> list[str]:
    """从目的地里识别国家，按出现顺序去重返回。"""
    found: list[str] = []
    for item in destinations or []:
        name = str(item or "").strip()
        if not name:
            continue
        country = name if name in COUNTRY_FACTS else CITY_TO_COUNTRY.get(name)
        if not country:
            for alias, value in CITY_TO_COUNTRY.items():
                if alias in name:
                    country = value
                    break
        if not country:
            for alias in COUNTRY_FACTS:
                if alias in name:
                    country = alias
                    break
        if country and country not in found:
            found.append(country)
    return found


def facts(countries: list[str]) -> list[str]:
    """每个国家的客观事实，一行一条，供锦囊使用。"""
    lines: list[str] = []
    for country in countries:
        info = COUNTRY_FACTS.get(country)
        if not info:
            lines.append(f"{country}：时区、货币与插座规格请出行前核实。")
            continue
        lines.append(
            f"{country}：时区 {info['tz']}，货币 {info['currency']}，插座 {info['plug']}。"
        )
    return lines


def checklist(countries: list[str]) -> list[str]:
    """跨境出发前必须自己核实的清单；不给签证结论，只给动作。"""
    where = "、".join(countries) if countries else "目的地国家"
    return [
        "护照有效期需覆盖行程并在回程后仍有 6 个月以上，且留有空白签证页",
        f"签证/免签/落地签资格以{where}驻华使领馆或移民局官网当日公告为准，本系统不作签证结论",
        "国际航班建议提前 3 小时到机场，预留值机、安检与出境边检时间",
        "提前购买含医疗与航班延误的境外旅行保险，保存电子保单",
        "开通境外漫游或落地购买当地电话卡，准备可境外使用的银行卡与少量当地现金",
        "返程入境按中国海关规定申报超限额物品，保留购物凭证",
        "紧急求助：外交部全球领事保护与服务应急热线 +86-10-12308",
    ]


def packing_extra(countries: list[str]) -> list[str]:
    items = ["护照与签证材料（复印件/电子版各一份）", "境外旅行保险单", "转换插头", "常用药与英文说明"]
    for country in countries:
        info = COUNTRY_FACTS.get(country)
        if info and country in ("日本", "美国", "加拿大"):
            items.append("证件照与护照复印件（补办证件时用得上）")
            break
    return items
