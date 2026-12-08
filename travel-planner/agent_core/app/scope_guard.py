"""对话范围守卫：在进流水线之前，把"跟旅行无关的输入"和"换了话题"认出来。

两类输入都不该照原路走：

- 乱输入（"去厕所""帮我看看电脑蓝屏"）：走 plan 会被追问目的地/天数/人数/出发地/预算，
  用户像被一张表单缠住；走 ask 会拿到一段认真但完全跑偏的答案。
- 话题切换（前面聊台湾，这一句问国外）：沿用上文最坑——图谱会按"台湾"去查，
  行程摘要会把台湾那版当参考，句子通顺，对象已经错了。

判定全部用规则，不额外调模型：这段代码跑在每一轮的最前面，
多一次调用就是每轮多一份延迟和一份不确定性。原则是**宁可漏判，不可误判**——
漏判只是回到原来的路由，误判会把"加一天丽江"这种正常需求挡在门外。
"""

from __future__ import annotations

import re
from functools import lru_cache
from typing import Any

from app import cross_border
from app.config import settings

# 领域词：命中任意一个就认为与旅行有关，不拦
_DOMAIN_WORDS = (
    "旅行", "旅游", "出游", "出行", "自由行", "跟团", "度假", "休假", "行程", "攻略", "规划",
    "安排", "路线", "线路", "景点", "景区", "古镇", "博物馆", "公园", "寺庙", "夜景", "夜游",
    "门票", "预约", "开放时间", "排队", "人少", "人多", "淡季", "旺季", "拍照", "打卡",
    "酒店", "民宿", "客栈", "住宿", "住哪", "房间", "双床", "大床", "早餐",
    "机票", "航班", "飞机", "机场", "高铁", "动车", "火车", "卧铺", "自驾", "租车", "包车",
    "地铁", "公交", "打车", "网约车", "接送", "行李", "延误", "改签", "退票",
    "签证", "护照", "入境", "出境", "过关", "免税", "汇率", "换汇", "电话卡", "漫游", "插座",
    "时差", "习俗", "治安", "保险", "语言", "翻译",
    "美食", "小吃", "餐厅", "特色菜", "口味", "不吃辣", "清真", "素食", "火锅", "夜宵",
    # 口味偏好：用户改饮食时说得很短（"我想吃辣""来点清淡的"），
    # 这几个词不进领域表就会被当成乱输入挡回去
    "吃辣", "爱吃辣", "能吃辣", "无辣不欢", "微辣", "重辣", "重口", "口味重", "清淡",
    "吃甜", "吃海鲜", "海鲜", "食物过敏", "过敏", "忌口", "烧烤", "串串", "麻辣", "辣", "好吃", "苍蝇馆", "本地菜",
    "天气", "气温", "下雨", "台风", "季节", "几月", "穿什么",
    "预算", "人均", "花费", "多少钱", "贵", "便宜", "省钱", "性价比",
    "玩", "逛", "徒步", "爬山", "滑雪", "潜水", "亲子", "带娃", "情侣",
    "蜜月", "带父母", "老人", "孩子",
)
_DOMAIN_RE = re.compile("|".join(re.escape(word) for word in _DOMAIN_WORDS))

# 明确只出现在非旅行场景的词：命中即判无关（领域词优先，先判领域再看这里）
_OFF_DOMAIN_RE = re.compile(
    r"代码|编程|python|java|sql|报错|调试|算法|作业|论文|复习|简历|面试|求职|实习投|"
    r"电脑|蓝屏|软件|系统重装|显卡|主板|路由器设置|"
    r"股票|基金|涨停|期货|比特币|贷款|房贷|还款|"
    r"症状|发烧|咳嗽|吃药|挂号|体检报告|诊断|化验单|"
    r"法律|起诉|离婚|劳动仲裁|合同条款|"
    r"写首诗|写个笑话|讲个笑话|星座|算命|塔罗|"
    r"老板|加班|工资|绩效|裁员|分手|吵架|心情不好",
    re.I,
)

# "只想问一句"的句式：这类不该被拖去填天数人数
_QUESTION_RE = re.compile(
    r"有什么|有哪些|哪儿|哪里|怎么玩|怎么去|值得去|好玩|推荐|怎么样|如何|适合|"
    r"门票|天气|安全吗|几点|要不要|能不能|可以吗|贵不贵|几天够|好玩吗"
)
_PLAN_RE = re.compile(r"行程|攻略|规划|安排|帮我排|计划|路线")
_ADJUST_RE = re.compile(r"改|换|删|去掉|不要|别去|加一天|多住|少住|调整|重新排|优化")

_DAYS_RE = re.compile(r"[一二两三四五六七八九十\d]+\s*(?:个)?\s*(?:天|日|晚)")
_PEOPLE_RE = re.compile(r"\d+\s*个?\s*人|[一二两三四五六七八九十]\s*(?:个)?\s*人|\d+\s*大\s*\d+\s*小")
_MONEY_RE = re.compile(r"预算|人均|\d+\s*(?:元|块|万)")
_ASCII_NOISE = re.compile(r"^[a-z]{4,}$", re.I)

# 有行程时的短承接语：这些不是乱输入，是"接着上面那句"
_ACK_WORDS = {
    "都行", "都可以", "随便", "听你的", "你定", "看你", "行", "可以", "好的", "好", "嗯",
    "嗯嗯", "是的", "对", "不懂", "为什么", "然后呢", "还有吗", "继续",
}

# 范围词：不是具体地名，但足以说明"这一轮在问哪一片"
_SCOPES = {
    "国外": "境外", "境外": "境外", "海外": "境外", "出国": "境外", "外国": "境外",
    "东南亚": "东南亚", "东北亚": "东北亚", "北美": "北美", "南美": "南美",
    "大洋洲": "大洋洲", "非洲": "非洲", "中东": "中东", "日韩": "日韩", "港澳": "港澳",
}
_SCOPE_RE = re.compile("|".join(re.escape(word) for word in sorted(_SCOPES, key=len, reverse=True)))

# "去 + 某地"的结构：目的地不在白名单里（淄博、阿那亚、莫干山）时靠它放行。
# 白名单永远不全，结构上是"想去某地"就不该被判成乱输入——宁可让 intake 多问一句。
_TRIP_SHAPE_RE = re.compile(r"(?:去|到|飞|前往|想去|要去|出发去|准备去)\s*([\u4e00-\u9fa5]{2,6})")
# 这些"去X"是日常动作，不是目的地
_NON_TRAVEL_PLACES = (
    "厕所", "洗手间", "卫生间", "睡觉", "上课", "上班", "下班", "公司", "学校", "医院",
    "药店", "超市", "菜市场", "银行", "食堂", "网吧", "健身房", "洗澡", "做饭", "散步",
    "见鬼", "你的", "一边", "外地", "死",
)

# 追问卡里典型的"说了等于没说"。和 _ACK_WORDS 的区别：这些连"行/可以"的确认都不算，
# 纯粹是没答案，所以只在 useless_answer 里判，不参与 chat 的路由
_NO_ANSWER_RE = re.compile(
    r"^(不知道|不清楚|不确定|不晓得|没想好|没定|随便|都行吧|算了吧?|不了|不行|没有|没什么|没有了"
    r"|你说|你定|看情况|再说|到时候|看吧|好烦|懒得想)$"
)
# 光杆短词里出现这些字，基本不是地名（"好累啊""我饿了"）
_NOT_PLACE_CHARS = "的了吗呢吧啊呀我你他她它们很太好吃喝睡累饿困烦家"
# 情绪词：这类不是"乱输入"，该让小风正常接一句，而不是甩固定话术
_EMOTION_RE = re.compile(r"累|烦|困|饿|无聊|开心|难过|高兴|生气|郁闷|压力|崩溃|幸福|哈哈|唉|哎|emo", re.I)
# "顺便/顺路/再加个"：在原行程上加一站，不是换话题
_ADD_ON_RE = re.compile(r"顺便|顺路|再加|加个|再去|一起去|捎带")
# 纯数字/中文数字：多半是在补预算、人数、天数，属于承接而不是乱输入
_CAPACITY_RE = re.compile(r"^[\d一二两三四五六七八九十百千万]{1,6}$")


@lru_cache(maxsize=1)
def _catalog() -> tuple[tuple[str, ...], dict[str, str]]:
    """地名白名单与归属表：(按长度倒序的地名, 子级 → 所属片区)。

    省、市、国家、常见境外城市都收进来："台湾"与"台北"要能判成同一片，
    "日本"与"东京"也一样，否则换个说法就被当成换了话题。
    """
    names: list[str] = []
    parent: dict[str, str] = {}
    for province, meta in (settings.provinces or {}).items():
        province = str(province)
        names.append(province)
        parent.setdefault(province, province)
        for city in (meta or {}).get("cities") or []:
            city = str(city)
            names.append(city)
            parent.setdefault(city, province)
    for country in cross_border.COUNTRY_FACTS:
        names.append(country)
        parent.setdefault(country, country)
    for city, country in cross_border.CITY_TO_COUNTRY.items():
        names.append(city)
        parent.setdefault(city, country)
    ordered = tuple(sorted({name for name in names if name}, key=len, reverse=True))
    return ordered, parent


def places_in(text: str) -> list[str]:
    """句子里提到的地名，去掉被长名包含的短名，按出现位置返回。"""
    t = (text or "").strip()
    if not t:
        return []
    names, _ = _catalog()
    kept: list[str] = []
    for name in names:  # names 已按长度倒序，"乌鲁木齐"先于"鲁"被认出来
        if name in t and not any(name != other and name in other for other in kept):
            kept.append(name)
    return sorted(kept, key=t.find)


def scope_in(text: str) -> str:
    """句子里提到的范围词（国外/境外/东南亚…），没有返回空串。"""
    matched = _SCOPE_RE.search(text or "")
    return _SCOPES.get(matched.group(0), "") if matched else ""


def _family(name: str) -> set[str]:
    """同一个片区：省与它的城市、国家与它的城市都算一家。"""
    _, parent = _catalog()
    root = parent.get(name, name)
    kids = {child for child, owner in parent.items() if owner == root}
    return {root, name} | kids


def related(one: str, other: str) -> bool:
    if not one or not other:
        return False
    return other in _family(one) or one in _family(other)


def has_domain(text: str) -> bool:
    """这句话里有没有旅行信息：地名、领域词、天数/人数/预算，任意一项即可。"""
    t = (text or "").strip()
    if not t:
        return False
    if _DOMAIN_RE.search(t) or _DAYS_RE.search(t) or _PEOPLE_RE.search(t) or _MONEY_RE.search(t):
        return True
    return bool(places_in(t) or scope_in(t))


def place_request(text: str) -> bool:
    """没命中白名单，但从结构上看是在说"想去某地"。

    <p>白名单只有省市与国家，淄博、阿那亚、莫干山这些都不在里面。
    只要长得像地名，就放行进 intake 让它去问，别一口回绝：</p>
    <ul>
      <li>"去/到/飞/前往 + 2~6 个字"：目的地在动词后面，基本可以当目的地；</li>
      <li>整句就是一个 2~6 字的地名样词：不带疑问、语气、代词与情绪字才算。</li>
    </ul>
    <p>"去厕所""去睡觉"这类日常动作靠词表挡回去。</p>
    """
    t = (text or "").strip()
    if not t:
        return False
    matched = _TRIP_SHAPE_RE.search(t)
    if matched:
        target = matched.group(1)
        return not any(bad in target for bad in _NON_TRAVEL_PLACES)
    core = re.sub(r"[\s\W_]+", "", t)
    if not re.fullmatch(r"[\u4e00-\u9fa5]{2,6}", core):
        return False
    if any(char in core for char in _NOT_PLACE_CHARS):
        return False
    if _EMOTION_RE.search(core):
        return False
    return not any(bad in core for bad in _NON_TRAVEL_PLACES)


# 口味/忌口这类短句：不是闲聊，是在改饮食偏好
_TASTE_RE = re.compile(
    r"吃辣|爱吃辣|能吃辣|无辣不欢|微辣|重辣|重口|口味重|口味清淡|清淡|吃甜|甜口|"
    r"不吃[辣的荤素海鲜牛羊猪肉鸡]|忌口|食物过敏|海鲜过敏|素食|清真|不喝酒|戒酒"
)


def taste_preference(text: str) -> bool:
    """是不是在说口味/忌口（"我想吃辣""海鲜过敏"）。

    <p>这类句子很短、不带地名，闲聊兜底和乱输入兜底都容易误伤；
    但它明明是在改饮食偏好，应该交给 adjust 去改，而不是回一句"我没接住"。</p>
    """
    return bool(_TASTE_RE.search(text or ""))


def emotional(text: str) -> bool:
    """情绪型闲聊（"今天好累啊"）：该让小风接一句，而不是甩固定话术。"""
    return bool(_EMOTION_RE.search(text or ""))


def add_on(text: str) -> bool:
    """在原行程上加一站（"顺便去趟成都吧"）：属于改稿，不是换话题。"""
    return bool(_ADD_ON_RE.search(text or ""))


def off_topic(text: str, *, has_context: bool = False) -> bool:
    """与旅行无关、也读不出意图的输入。

    <p>从确定到不确定依次判断：</p>
    <ul>
      <li>先看领域：只要沾一点旅行信息就放行，"带着发烧去旅行吃什么药"仍然算旅行问题；</li>
      <li>再看明确的无关领域词：代码、简历、股票、医疗、法律这类，一句话挡回；</li>
      <li>问句形状、地名形状、"补数字"形状一律放行，宁可多问一句也不要误伤；</li>
      <li>最后才看形状：纯标点、单字、键盘乱敲，以及没有行情的短句。</li>
    </ul>
    <p>已经有行程时门槛放得更松：短句多半是"接着上一句改"，宁可交给 adjust/qa 处理，
    也不要在用户改行程的时候插一句"我没听懂"。</p>
    """
    t = (text or "").strip()
    if not t:
        return False
    if has_domain(t):
        return False
    if _OFF_DOMAIN_RE.search(t):
        return True
    # 问句形状（"有推荐吗""那边几点天黑"）：哪怕没带地名，也是在这段对话里接着问，
    # 交给问答去答，比回一句"我没听懂"强
    if _QUESTION_RE.search(t):
        return False
    core = re.sub(r"[\s\W_]+", "", t)
    # 补一个数字（"8000""三个"）：多半是在回答人数/预算，是承接不是乱输入
    if has_context and _CAPACITY_RE.match(core):
        return False
    # 白名单外的地名照样是需求
    if place_request(t):
        return False
    if not core or len(core) <= 2:
        return True
    if _ASCII_NOISE.match(core):
        return True
    if t in _ACK_WORDS:
        return False
    if has_context:
        return len(core) <= 4
    return len(core) <= 12


def last_place(messages: list[Any], limit: int = 6) -> list[str]:
    """最近几轮用户提过的地名或范围；纯问答轮次没有 requirements，靠它记住话题在哪。

    范围词也要收："国外""东南亚"不是具体地名，但它就是这几轮的话题，
    漏掉的话下一句"那边怎么样"会往前捞到更早的目的地。
    """
    for msg in reversed(list(messages or [])[-limit:]):
        if getattr(msg, "type", "") != "human":
            continue
        content = str(getattr(msg, "content", "") or "")
        found = places_in(content) or ([scope_in(content)] if scope_in(content) else [])
        if found:
            return found[:3]
    return []


def inspect(
    text: str,
    *,
    topic: list[str] | None = None,
    has_context: bool = False,
    delegating: bool = False,
) -> dict[str, Any]:
    """给这一句话定性：ok / off_topic / shift，并带上这一轮的地点。

    <p>参数：</p>
    <ul>
      <li>topic：这一轮之前的落脚点（需求里的目的地，或历史里最近提到的地名）；</li>
      <li>has_context：已经有行程/需求，短句按承接处理；</li>
      <li>delegating：交给闲聊去答（问候、自我介绍、感谢），守卫不插手。</li>
    </ul>
    """
    t = (text or "").strip()
    current = [str(item) for item in (topic or []) if str(item).strip()]
    verdict: dict[str, Any] = {
        "kind": "ok",
        "off_topic": False,
        "shift": False,
        "add_on": False,
        "scope_only": False,
        "answer_only": False,
        "places": [],
        "scope": "",
        "topic": current,
        "reason": "",
    }
    if not t:
        return {**verdict, "kind": "off_topic", "off_topic": True, "reason": "空输入"}
    if delegating:
        return {**verdict, "reason": "问候/自我介绍，交给闲聊"}
    # 已经有个落脚点，说明这是在对话中间：短句多半是接着问，
    # 不能按"首轮乱输入"的门槛去拦
    has_context = has_context or bool(current)

    places = places_in(t)
    scope = scope_in(t)
    mention = places or ([scope] if scope else [])
    verdict["places"] = mention
    verdict["scope"] = scope
    verdict["scope_only"] = bool(scope) and not places
    verdict["answer_only"] = bool(
        _QUESTION_RE.search(t)
        and not _PLAN_RE.search(t)
        and not _DAYS_RE.search(t)
        and not _PEOPLE_RE.search(t)
        and not _MONEY_RE.search(t)
        and not _ADJUST_RE.search(t)
    )

    if off_topic(t, has_context=has_context):
        return {**verdict, "kind": "off_topic", "off_topic": True, "reason": "没有任何旅行信息"}

    if current and mention:
        # 全都不沾边才算换话题："云南/大理"与"丽江"同片，"台湾"与"台北"同片
        if not any(related(item, old) for item in mention for old in current):
            verdict["kind"] = "shift"
            verdict["shift"] = True
            verdict["add_on"] = add_on(t)
            if verdict["add_on"]:
                # "顺便去趟成都吧"：地方是新的，但意思是往现有行程里加一站，
                # 直接换话题重排会把原来的行程丢掉
                verdict["reason"] = (
                    f"在「{'、'.join(current)}」的行程上补一站「{'、'.join(mention)}」"
                )
            else:
                verdict["reason"] = f"话题从「{'、'.join(current)}」转到「{'、'.join(mention)}」"
    return verdict


_OFF_TOPIC_REPLY = (
    "这句我没接住——我是行程助手小风，只负责旅行这一摊。\n"
    "想排行程，一句话给我「从哪儿出发、去哪、几天、几人、预算」就行；\n"
    "想先问问，直接问「成都冬天适合去吗」这种，我给你讲清楚。"
)
_OFF_TOPIC_REPLY_WITH_TRIP = (
    "这句我没接住——我是行程助手小风，只负责旅行这一摊。\n"
    "要改手上这版行程，直接说改哪儿（比如「第三天换成博物馆」「住近一点」）；\n"
    "要重新排一版，把新的目的地和天数告诉我就行。"
)
_CLARIFY_REPLY = (
    "这个我还接不住——追问卡里要的是天数、人数、出发地或预算，比如「3 天」「2 人」「从成都出发」「预算 8000」。\n"
    "不想填的写「都行」，我按默认往下排；想换个目的地，直接说「改去日本」也行。"
)


def off_topic_reply(*, has_trip: bool = False) -> str:
    """固定话术：不调模型，也不进流水线。

    乱输入用一句话说清楚边界，再给两条能立刻上手的出口，
    比让模型自由发挥稳：模型容易顺着玩笑往下接，越接越远。
    """
    return _OFF_TOPIC_REPLY_WITH_TRIP if has_trip else _OFF_TOPIC_REPLY


def clarify_reply() -> str:
    """追问卡里答得不着边时的固定话术。"""
    return _CLARIFY_REPLY


def useless_answer(text: str) -> bool:
    """追问卡的回答是不是"说了等于没说"（"不知道""算了吧""你说呢"）。

    <p>追问卡走的是 interrupt 恢复，不经过 engine.chat，那份守卫管不到这里；
    用户乱填一个词，答案会被原样拼进需求再解析一遍，等于白问。</p>
    <p>能认的都放行：数字（"2""8000"）、都行/随便这类默认、任何带旅行信息的话。</p>
    """
    t = (text or "").strip()
    if not t:
        return False
    if has_domain(t) or t in _ACK_WORDS:
        return False
    core = re.sub(r"[\s\W_]+", "", t)
    if not core:
        return True
    if _CAPACITY_RE.match(core):
        return False
    if _NO_ANSWER_RE.match(core):
        return True
    return off_topic(t)