"""旅行风格 → 可判定的硬约束。

风格如果只当一句形容词写进摘要，排出来的行程跟"没选风格"没有区别：
亲子照样排索道和夜爬，"轻松"照样一天五个点，"高端"照样住进青旅。
因为编排模型拿到的只有"风格：亲子"四个字，没人告诉它这意味着什么。

这里把风格翻译成数字和清单——每天几个点、单日几小时、住宿哪个价位带、
餐标多少、什么必须避开、什么优先考虑。planner 照着排，critic 照着查，
行程单照着标注，三处共用这一份，口径不会再各说各话。

冲突一律取更严的一条：说了"亲子"又要"紧凑"，孩子的体力不该为节奏让步。
"""

from __future__ import annotations

from typing import Any

from app.config import settings

# 节奏：每天排几个点、单日总跨度（分钟，含吃饭与路上）
PACE_SPEC: dict[str, dict[str, Any]] = {
    "轻松": {
        "sights_max": 2,
        "span_max": 480,
        "rule": "节奏轻松：每天最多 2 个景点，午后留出 1 小时以上机动或回酒店休息",
    },
    "适中": {
        "sights_max": 3,
        "span_max": 600,
        "rule": "节奏适中：每天 3 个景点左右，早出晚归，但要留出吃饭与路上时间",
    },
    "紧凑": {
        "sights_max": 5,
        "span_max": 720,
        "rule": "节奏紧凑：每天 4-5 个景点，压缩午休，可用夜游/夜市补满",
    },
}

# 出行类型：自身的点数/跨度上限，以及"必须避开"和"优先考虑"的关键词
# want 只用于同类换点时挑替代品与提示词排序，不做硬过滤——关键词判太严会误伤（"森林公园"含"公园"也含"山"）
TYPE_SPEC: dict[str, dict[str, Any]] = {
    "亲子": {
        "sights_max": 2,
        "span_max": 420,
        "avoid": ("索道", "缆车", "蹦极", "漂流", "攀岩", "徒步", "夜爬", "登顶", "玻璃栈道", "酒吧", "夜店"),
        "want": ("乐园", "动物园", "水族馆", "海洋馆", "博物馆", "科技馆", "公园", "沙滩", "观光小火车", "采摘", "亲子"),
        "rule": "亲子出行：每天 2 个点、单日不超过 7 小时；午后留午睡窗口；"
                "避开索道/漂流/长距离爬山这类体力或刺激项目；雨天要有室内馆兜底",
    },
    "家庭": {
        "sights_max": 3,
        "span_max": 480,
        "avoid": ("攀岩", "蹦极", "夜爬", "徒步穿越", "强度大", "玻璃栈道"),
        "want": ("古镇", "公园", "博物馆", "寺", "湖", "观光车", "索道"),
        "rule": "家庭出行：照顾老人小孩体力，单日不超过 8 小时；少安排长距离徒步与爬升，"
                "转场优先有座位的方式，晚饭别太晚",
    },
    "情侣": {
        "sights_max": 3,
        "span_max": 600,
        "avoid": ("徒步穿越", "夜爬", "重装"),
        "want": ("夜景", "日落", "观景", "古镇", "湖", "海", "酒馆", "咖啡", "设计"),
        "rule": "情侣出行：重氛围与出片点，把日落、夜景、滨水步道排在合适时段；"
                "每天留一段两人自由活动时间，不排满",
    },
    "摄影": {
        "sights_max": 3,
        "span_max": 660,
        "avoid": (),
        "want": ("日出", "日落", "观景", "机位", "古镇", "梯田", "雪山", "湖", "海岸", "银河"),
        "rule": "摄影出行：按光线排期——清晨与黄昏在机位，中午休整或转场；"
                "同一天不要既赶日出去又守日落，除非两地车程在 30 分钟内",
    },
    "徒步": {
        "sights_max": 2,
        "span_max": 600,
        "avoid": ("购物", "演出", "主题乐园"),
        "want": ("徒步", "古道", "山", "峡谷", "溪", "森林", "垭口", "营地", "环线"),
        "rule": "徒步出行：以线路与海拔适应为核心，每天至多 1 条主线路 + 1 个补给点；"
                "留出天气窗口，雨天要有低海拔备选，不安排赶车当天进山",
    },
    "美食": {
        "sights_max": 2,
        "span_max": 540,
        "avoid": (),
        "want": ("小吃", "夜市", "老街", "菜市场", "早市", "火锅", "米线", "私房菜"),
        "rule": "美食出行：景点围着餐厅排——午晚两顿是当天的主线，景点只作餐前餐后散步；"
                "同一片区连吃两顿，别为了吃横跨全城",
    },
    "高端": {
        "sights_max": 3,
        "span_max": 600,
        "avoid": ("青旅", "多人间", "拼团"),
        "want": ("度假", "私汤", "海景", "接送", "精品", "行政"),
        "rule": "高端出行：少转场、重服务与私享体验；住宿必须落在高端档，"
                "可用包车/接送替代公共交通，每天留出不赶时间的空档",
    },
    "平价": {
        "sights_max": 4,
        "span_max": 660,
        "avoid": (),
        "want": ("免费", "公园", "老街", "博物馆", "公交", "地铁"),
        "rule": "平价出行：多用公共交通与免费景点，控制单日花费；"
                "收费景点集中在一两天，住宿选干净连锁近地铁",
    },
}

# 这些风格对住宿档次有要求：明显低于价格带下沿的房源，宁可少一家可选也不推荐
TIER_FLOOR_TYPES = {"亲子", "情侣", "家庭", "高端", "摄影"}


def preset(req: dict[str, Any] | None = None) -> dict[str, Any]:
    """取 styles.json 里的原始预设（tone / hotel_words / pois_per_day 等）。"""
    travel_type = str((req or {}).get("travel_type") or "自由行")
    return settings.styles.get(travel_type) or settings.styles.get("_default") or {}


def profile(req: dict[str, Any] | None = None) -> dict[str, Any]:
    """把一份需求压成可直接执行、可直接校验的风格参数。"""
    req = req or {}
    travel_type = str(req.get("travel_type") or "自由行").strip() or "自由行"
    pace = str(req.get("pace") or "适中").strip() or "适中"
    base = preset(req)
    tspec = TYPE_SPEC.get(travel_type, {})
    pspec = PACE_SPEC.get(pace, PACE_SPEC["适中"])

    # 三处上限取最小：配置里的 pois_per_day、风格自身的点位数、节奏的天花板
    sights = min(
        int(base.get("pois_per_day") or 4),
        int(tspec.get("sights_max") or 99),
        int(pspec.get("sights_max") or 99),
    )
    span = min(int(tspec.get("span_max") or 720), int(pspec.get("span_max") or 720))
    hotel_band = [float(x) for x in (base.get("hotel_band") or [280, 650])]
    meal_band = [float(x) for x in (base.get("meal_budget") or [60, 110])]

    rules: list[str] = []
    if tspec.get("rule"):
        rules.append(str(tspec["rule"]))
    rules.append(str(pspec["rule"]))
    if travel_type not in ("", "自由行"):
        rules.append(
            f"住宿按「{base.get('hotel_words') or '舒适型'}」把关，"
            f"价格带 ¥{hotel_band[0]:.0f}-{hotel_band[1]:.0f}/晚（每间）"
        )
    rules.append(f"餐标 ¥{meal_band[0]:.0f}-{meal_band[1]:.0f}/人/顿，超出的餐厅不选")

    floor = round(hotel_band[0] * 0.6) if travel_type in TIER_FLOOR_TYPES else 0
    return {
        "travel_type": travel_type,
        "pace": pace,
        "label": f"{travel_type}·{pace}",
        "sights_max": sights,
        "span_max": span,
        "hotel_band": hotel_band,
        "hotel_floor": floor,
        "hotel_words": str(base.get("hotel_words") or ""),
        "meal_band": meal_band,
        "avoid": tuple(tspec.get("avoid") or ()),
        "want": tuple(tspec.get("want") or ()),
        "rules": rules,
        "tone": str(base.get("tone") or ""),
    }


def hit_words(text: Any, words: tuple[str, ...] | list[str]) -> str:
    """返回文本里命中的第一个词，没命中返回空串。"""
    body = str(text or "")
    for word in words:
        if word and word in body:
            return word
    return ""


def prompt_block(req: dict[str, Any] | None = None) -> str:
    """给编排/质检模型看的风格硬约束。写成祈使句，避免模型把它当参考而不是规则。"""
    prof = profile(req)
    lines = [
        f"【旅行风格硬约束】（风格：{prof['travel_type']}｜节奏：{prof['pace']}）",
        f"· 每天景点上限 {prof['sights_max']} 个（不含餐厅），单日总跨度不超过 "
        f"{prof['span_max'] // 60} 小时；超了就删点，不要压缩游览时长凑数",
        f"· 住宿：¥{prof['hotel_band'][0]:.0f}-{prof['hotel_band'][1]:.0f}/晚"
        + (f"，偏好「{prof['hotel_words']}」" if prof["hotel_words"] else ""),
        f"· 餐标：¥{prof['meal_band'][0]:.0f}-{prof['meal_band'][1]:.0f}/人/顿",
    ]
    if prof["avoid"]:
        lines.append("· 必须避开：" + "、".join(prof["avoid"][:8]))
    if prof["want"]:
        lines.append("· 优先考虑：" + "、".join(prof["want"][:8]))
    lines.append("· 排布规则：")
    lines.extend(f"  - {rule}" for rule in prof["rules"])
    lines.append("· 与上述约束冲突时，一律以风格为准——宁可少排一个点，也不要排出与风格相反的行程。")
    return "\n".join(lines)


def describe(prof: dict[str, Any]) -> str:
    """行程单上的一行口径说明，让用户看得见风格是被执行了的。"""
    bits = [
        f"每天 ≤ {prof.get('sights_max')} 个景点",
        f"单日 ≤ {int(prof.get('span_max') or 0) // 60} 小时",
    ]
    band = prof.get("hotel_band") or [0, 0]
    if band[1]:
        bits.append(f"住宿 ¥{band[0]:.0f}-{band[1]:.0f}/晚")
    meal = prof.get("meal_band") or [0, 0]
    if meal[1]:
        bits.append(f"餐标 ¥{meal[0]:.0f}-{meal[1]:.0f}/人")
    return "　·　".join(bits)
