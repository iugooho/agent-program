"""需求解析智能体：一句话 → 结构化需求。"""

from __future__ import annotations

import re
from typing import Any

from app import cross_border, memory, scope_guard
from app.config import settings
from app.llm import LLMError, chat_json
from app.prompts import INTAKE_SYSTEM, intake_prompt
from app.schemas import DAYS_MAX, default_requirements, normalize_requirements
from app.utils.location import current_city

CN_NUM = {"一": 1, "二": 2, "两": 2, "三": 3, "四": 4, "五": 5, "六": 6, "七": 7, "八": 8, "九": 9, "十": 10}

# 承接式指令：用户不重复信息，只说"就按你刚说的来排"。
# 这类句子自身几乎零信息，必须回到上文取口径，否则又被当成"什么都没说"重新问一遍。
_ADOPT_RE = re.compile(
    r"根据这个|按这个|照这个|就按这个|按你说的|照你说的|根据你说的|按你的建议|照你的建议"
    r"|按上面的|按上面|按刚才|就按刚才|照刚才|按你刚|根据上面|这个方案|就这个方案|就这么排"
)


def _cn_to_int(raw: str) -> int:
    """中文数字转阿拉伯数字，只处理 1-99 的常见写法（"两""十二""二十"）。"""
    if not raw:
        return 0
    if raw.isdigit():
        return int(raw)
    if raw == "两":
        return 2
    if "十" in raw:
        left, _, right = raw.partition("十")
        tens = CN_NUM.get(left, 1) if left else 1
        ones = CN_NUM.get(right, 0) if right else 0
        return tens * 10 + ones
    return CN_NUM.get(raw, 0)


def _history_bundle(messages: list[Any], limit: int = 6) -> tuple[str, str]:
    """把历史拆成"用户说过的"和"助手说过的"两份。

    分开是有原因的：用户自己讲过的条件可以直接采信（他说 3 天就是 3 天）；
    助手说的只是建议，只有用户明确说"按你说的排"时才能当需求用。
    """
    human: list[str] = []
    assistant: list[str] = []
    for msg in messages[-limit:]:
        content = str(getattr(msg, "content", "") or "").strip()
        if not content:
            continue
        if getattr(msg, "type", "") == "human":
            human.append(content[:300])
        else:
            assistant.append(content[:600])
    return "\n".join(human), "\n".join(assistant)


def _numbers_in(text: str) -> dict[str, Any]:
    """从一段话里抽天数/人数（带上下界的粗抽，够用就行，别当解析器）。"""
    from app.schemas import DAYS_MAX

    out: dict[str, Any] = {}
    days: list[int] = [int(m) for m in re.findall(r"(\d+)\s*天", text)]
    days += [
        _cn_to_int(m)
        for m in re.findall(r"([一二两三四五六七八九十]{1,2})\s*天", text)
        if _cn_to_int(m)
    ]
    # "1-2 天""2到3天" 会各抓到一次，取上限更贴合"留够时间"的直觉
    days = [d for d in days if 1 <= d <= DAYS_MAX]
    if days:
        out["days"] = max(days)
        out["nights"] = max(0, max(days) - 1)

    people: list[int] = []
    family = re.search(r"(\d+)\s*大\s*(\d+)\s*小", text)
    if family:
        people.append(int(family.group(1)) + int(family.group(2)))
    people += [int(m) for m in re.findall(r"(\d+)\s*(?:个)?\s*(?:人|位|成人|大人)", text)]
    people += [
        _cn_to_int(m)
        for m in re.findall(r"([一二两三四五六七八九十]{1,2})\s*个?\s*人", text)
        if _cn_to_int(m)
    ]
    if "独自" in text or "一个人" in text or "单人" in text or "就我" in text:
        people.append(1)
    people = [p for p in people if 1 <= p <= 20]
    if people:
        out["people"] = max(people)

    # 预算只认"预算 N"这种显式说法。答案里"人均约 11 元"是包子价格，
    # 顺手当预算会把总预算压成两位数
    budget = re.search(r"(?:总?预算|总共|一共)[约为是大概大约多少]{0,4}\s*(\d{3,6})", text)
    if budget:
        out["budget"] = float(budget.group(1))
    return out


def _history_text(messages: list[Any], limit: int = 6) -> str:
    lines: list[str] = []
    for msg in messages[-limit:]:
        role = "用户" if getattr(msg, "type", "") == "human" else "助手"
        content = str(getattr(msg, "content", "") or "")
        if content:
            lines.append(f"{role}：{content[:300]}")
    return "\n".join(lines)


def _all_city_names() -> list[str]:
    cities: list[str] = []
    for item in settings.provinces.values():
        if isinstance(item, dict):
            cities.extend(item.get("cities") or [])
    return list(dict.fromkeys(cities))


def _origin_from_text(text: str) -> str:
    """从一句话里抽出发城市，抽不到返回空串。

    <p>三种说法都要认：</p>
    <ul>
      <li>"从成都出发/去/飞到…" 有介词，直接啃；</li>
      <li>"北京出发去三亚" 省略"从"，城市名紧跟着"出发"；</li>
      <li>"成都去西安""成都飞西安" 省略"从"，左边是城市名、右边接位移动词。</li>
    </ul>
    <p>后两种必须挂在城市名白名单上，否则"酒店到景区"也会被当成出发地。</p>
    """
    matched = re.search(r"从\s*([^\s，,。、]{2,6}?)\s*(?:出发|去|到|飞|坐|前往|走)", text)
    if matched:
        return matched.group(1).replace("市", "").strip()
    for city in _all_city_names():
        name = re.escape(city)
        if re.search(name + r"\s*出发", text):
            return city
        if re.search(name + r"\s*(?:去|到|飞往|飞|前往)\s*[^\s，,。、]", text):
            return city
    return ""


def _heuristic_parse(query: str) -> dict[str, Any]:
    """大模型不可用时的规则兜底。"""
    data = default_requirements()
    text = query.replace("，", ",")

    days_match = re.search(r"(\d+)\s*天", text)
    days = int(days_match.group(1)) if days_match else None
    nights_match = re.search(r"(\d+)\s*晚", text)
    # "2大1小"：带娃家庭最常说的写法，人数 = 大人 + 小孩
    family = re.search(r"(\d+)\s*大\s*(\d+)\s*小", text)
    people_match = re.search(r"(\d+)\s*(?:人|个人|位|成人)", text)
    if not people_match:
        people_match = re.search(r"([一二两三四五六七八九十])\s*个?人", text)
    budget_match = re.search(r"预算[约为是]?\s*(\d+)", text)
    per_person = re.search(r"人均[约为是]?\s*(\d+)", text)

    if days:
        data["days"] = days
        data["nights"] = int(nights_match.group(1)) if nights_match else max(0, days - 1)
    if family:
        data["people"] = int(family.group(1)) + int(family.group(2))
    elif people_match:
        raw_people = people_match.group(1)
        data["people"] = int(raw_people) if raw_people.isdigit() else CN_NUM.get(raw_people, 2)
    if budget_match:
        data["budget"] = float(budget_match.group(1))
    elif per_person:
        data["budget"] = float(per_person.group(1)) * int(data["people"])

    origin_city = _origin_from_text(text)
    if origin_city:
        data["origin"] = origin_city

    # 目的地：省级 → 拆城市；城市名直接命中
    for province, meta in settings.provinces.items():
        if province in text and isinstance(meta, dict):
            cities = meta.get("cities") or []
            pick = max(1, min(len(cities), (data["days"] + 1) // 2))
            data["destinations"] = cities[:pick]
            break
    if not data["destinations"]:
        hits = [c for c in _all_city_names() if c in text]
        if hits:
            data["destinations"] = list(dict.fromkeys(hits))

    # 出发地不算目的地：文本里必然出现出发城市名，顺手当成"要玩的城"会排出"成都→成都"的怪行程
    origin_city = str(data.get("origin") or "").strip()
    if origin_city and origin_city in data["destinations"]:
        rest = [city for city in data["destinations"] if city != origin_city]
        if rest:
            data["destinations"] = rest

    if any(w in text for w in ("休闲", "不累", "轻松", "慢慢", "躺平", "松弛")):
        data["pace"] = "轻松"
    if any(w in text for w in ("特种兵", "紧凑", "多打卡", "赶")):
        data["pace"] = "紧凑"
    for marker, style in (
        ("亲子", "亲子"), ("带娃", "亲子"), ("孩子", "亲子"),
        ("情侣", "情侣"), ("蜜月", "情侣"),
        ("带父母", "家庭"), ("父母", "家庭"), ("全家", "家庭"),
        ("徒步", "徒步"), ("爬山", "徒步"),
        ("摄影", "摄影"), ("拍照", "摄影"),
        ("美食", "美食"), ("吃", "美食"),
    ):
        if marker in text:
            data["travel_type"] = style
            break

    if "不要购物" in text or "不购物" in text or "无购物" in text:
        data["taboos"].append("不购物")
    if "不吃辣" in text or "怕辣" in text:
        data["dietary"].append("不吃辣")
    if "素食" in text:
        data["dietary"].append("素食")
    if "清真" in text:
        data["dietary"].append("清真")
    if "不爬山" in text:
        data["taboos"].append("不爬山")

    hotel_pref = re.search(r"住(?:在)?(.{2,12}?)(?:附近|周边|的酒店|的民宿)", text)
    if hotel_pref:
        data["hotel_preference"] = hotel_pref.group(1).strip()
    return data


def _expand_province(req: dict[str, Any]) -> dict[str, Any]:
    """模型若仍返回省级名称，则按经典城市拆分。"""
    dests = list(req.get("destinations") or [])
    if not dests:
        return req
    expanded: list[str] = []
    for dest in dests:
        meta = settings.provinces.get(dest)
        if meta and isinstance(meta, dict):
            cities = meta.get("cities") or []
            pick = max(1, min(len(cities), (int(req.get("days", 3)) + 1) // 2))
            expanded.extend(cities[:pick])
        else:
            expanded.append(dest)
    req["destinations"] = list(dict.fromkeys(expanded))
    return req


def _int_or_zero(value: Any) -> int:
    try:
        return int(float(str(value).strip()))
    except (TypeError, ValueError):
        return 0


def _people_stated(query: str) -> bool:
    """问句里有没有把人数说清楚。人数决定预算口径，不能默认按 2 人算。"""
    return bool(re.search(
        r"(\d+|[一二两三四五六七八九十])\s*(?:个)?\s*(?:人|位|成人|大人)"
        r"|\d+\s*大\s*\d+\s*小"          # "2大1小" 是带娃家庭的常用说法，也是说清楚了
        r"|独自|一个人|单人|就我|我俩|我们俩|咱俩|一家[三四五六]口",
        query,
    ))


def _days_stated(query: str) -> bool:
    """天数有没有说。不能看 req["days"]：规则兜底会把它填成默认 3，等于永远不缺。"""
    return bool(re.search(
        r"(\d+|[一二两三四五六七八九十]+)\s*(?:天|日|晚)"
        r"|一周|两三天|三四天|几天",
        query,
    ))


def _origin_stated(query: str) -> bool:
    """出发地有没有说。没说就按默认城市算，但得先问一句，不然大交通费用会错。"""
    return bool(_origin_from_text(query) or "出发地" in query)


def _budget_stated(query: str) -> bool:
    """预算有没有说。说"不限/无所谓"也算说清楚了，不再追问。

    只认"预算/人均/每人…"这类口径词，不认裸金额：答案里到处都是"人均 11 元""门票 60 元"，
    按裸金额判会把景区小吃价当成用户预算，于是预算这一项永远"已说明"，最后悄悄按默认值排。
    """
    return bool(re.search(r"预算|人均|每人|不超过|以内|穷游|不限|无所谓", query))


def _budget_strict(text: str) -> bool:
    """助手说的文本里只认"预算"这个词：它的"人均 75 元"是茶馆价，不是用户的口径。"""
    return bool(re.search(r"预算", text))


def run(state: dict[str, Any]) -> dict[str, Any]:
    query = str(state.get("query") or "").strip()
    messages = state.get("messages") or []
    trace: list[str] = []
    raw: dict[str, Any] = {}
    degraded_reason = ""

    try:
        raw = chat_json(
            INTAKE_SYSTEM,
            intake_prompt(
                query,
                _history_text(messages[:-1] if messages else []),
                str(state.get("topic_note") or ""),
            ),
            temperature=0.1,
            max_tokens=1200,
        )
        trace.append(f"[intake] LLM 解析成功：{raw.get('destinations')} / {raw.get('days')}天 / {raw.get('people')}人")
    except (LLMError, ValueError) as exc:
        raw = _heuristic_parse(query)
        degraded_reason = f"LLM 解析不可用，需求按规则兜底：{exc}"
        trace.append(f"[intake] {degraded_reason}")

    # 模型自己判出"这句不是在说旅行"：给一句引导话术就收尾。
    # 规则守卫只拦得住短句和明显跑题的词，十几字的吐槽（"我今天被领导安排了一堆活不想干了"）
    # 只有模型读得出来；继续解析只会被追问天数人数。
    if raw.get("is_travel_request") is False:
        reply = scope_guard.off_topic_reply(has_trip=bool(state.get("draft")))
        return {
            "requirements": None,
            "missing_info": [],
            "answer": reply,
            "off_topic": True,
            "trace": [f"[intake] 模型判定与旅行无关，按引导话术收尾：{query[:40]}"],
        }

    # 上文口径：用户自己说过的条件可以直接用；助手说过的只是建议，
    # 只有用户这轮说"按你说的排/根据这个"时才采信。
    # 先问"济南有什么好玩的"再补一句"根据这个帮我排行程"，靠的就是这段继承——
    # 否则那句话本身零信息，会被当成"什么都没说"重新问一遍天数人数
    human_ctx, assistant_ctx = _history_bundle(messages[:-1] if messages else [])
    adopt = bool(_ADOPT_RE.search(query))
    own = _numbers_in(query)
    human_nums = _numbers_in(human_ctx)
    assistant_nums = _numbers_in(assistant_ctx) if adopt else {}
    # 覆盖顺序：本轮自己说的 > 用户上文说的 > 承接时助手建议的
    days_from, days_value = "", 0
    if own.get("days"):
        days_from, days_value = "本轮", own["days"]
    elif human_nums.get("days"):
        days_from, days_value = "上文", human_nums["days"]
    elif assistant_nums.get("days"):
        days_from, days_value = "建议", assistant_nums["days"]
    # 这里必须**覆盖**不能只补空：模型几乎总会把 days 填成默认 3、people 填成 2，
    # 只在"字段为空"时补等于永远补不上——上一轮说 2 天，结果排出 3 天的行程
    if days_value and days_from != "本轮":
        raw["days"] = days_value
        raw["nights"] = max(0, days_value - 1)
        trace.append(
            f"[intake] {'承接上文建议' if days_from == '建议' else '沿用上文'}：{days_value} 天"
        )
    for key in ("people", "budget"):
        if not own.get(key):
            value = human_nums.get(key) if human_nums.get(key) else assistant_nums.get(key)
            if value:
                raw[key] = value
    if not _origin_stated(query):
        inherited_origin = _origin_from_text(human_ctx)
        if inherited_origin:
            raw["origin"] = inherited_origin

    # 合并规则兜底里模型漏掉的硬信息
    if not raw.get("destinations"):
        raw["destinations"] = _heuristic_parse(query).get("destinations", [])
    if not raw.get("days") or int(raw.get("days") or 0) <= 0:
        raw["days"] = _heuristic_parse(query).get("days") or 3

    req = normalize_requirements(raw, base=None if state.get("intent") == "plan" else state.get("requirements"))
    req = _expand_province(req)

    # 话题切换：换了个地方重排时，把"上一版作废"写进使用说明，
    # 否则用户会以为新行程是旧行程改出来的
    topic_note = str(state.get("topic_note") or "").strip()
    if topic_note:
        req["notes"] = (str(req.get("notes") or "") + "；" + topic_note).strip("；")
        trace.append(f"[intake] {topic_note}")

    # 天数上限：超长输入（30 天、"玩一个月"）不硬排，截到 DAYS_MAX 并如实说明，
    # 静默截断会让用户以为行程单漏了日子。
    asked_days = _int_or_zero(raw.get("days"))
    if asked_days > DAYS_MAX:
        note = f"用户提出 {asked_days} 天，超过 {DAYS_MAX} 天上限，已按 {DAYS_MAX} 天排程"
        req["notes"] = (str(req.get("notes") or "") + "；" + note).strip("；")
        trace.append(f"[intake] 天数 {asked_days} 天超上限，收敛到 {DAYS_MAX} 天")

    # 长期记忆：首轮规划时，用户这一轮没提的维度用历史偏好补上。
    # 只补不覆盖——他说"这次要特种兵"，上次记的"轻松"就该让位。
    first_plan = str(state.get("intent") or "plan") in ("plan", "auto") and not state.get("draft")
    memory_items = state.get("memory_items") or []
    if first_plan and memory_items:
        req, used = memory.merge(req, memory_items, query)
        if used:
            trace.append("[intake] 沿用历史偏好：" + "、".join(used))

    # 境外目的地：打标但不拦，后续排程与锦囊按跨境口径走（签证政策一律提示自行核实）
    countries = cross_border.detect(list(req.get("destinations") or []))
    if countries:
        req["cross_border"] = True
        req["countries"] = countries
        trace.append(f"[intake] 识别为跨境行程：{'、'.join(countries)}（签证与入境政策需自行核实）")
    else:
        req["cross_border"] = False
        req["countries"] = []

    # 模型也可能把"从成都去西安"里的成都塞进目的地，这里统一兜一次
    origin_city = str(req.get("origin") or "").strip()
    dests = [city for city in (req.get("destinations") or []) if city != origin_city]
    if dests:
        req["destinations"] = dests

    missing: list[str] = []
    if not req["destinations"]:
        missing.append("目的地")
    # "说清楚没有"要看上下文，不能只看这一句：上面问过济南、这轮说"按这个排行程"，
    # 天数/预算在上文里已经讲过，再问一遍就是把用户当没说过话
    claimed = "\n".join(x for x in (query, human_ctx) if x)
    stated = f"{claimed}\n{assistant_ctx}" if adopt else claimed
    # 只有"首次规划"才问缺的信息：多轮调整有底稿，再问一遍纯属打扰
    first_round = str(state.get("intent") or "plan") in ("plan", "auto") and not state.get("draft")
    if first_round and not _origin_stated(claimed):
        # 没说从哪儿走：按出口 IP 定位的当前城市兜底，比写死一个城市更靠谱
        req["origin"] = current_city()
    # 已经问过两轮还在缺：别再纠缠，按默认值往下走（缺什么会写进使用说明）
    exhausted = int(state.get("clarify_round") or 0) >= 2
    if first_round and not exhausted:
        # 天数承接时采信助手建议（"1-2 天"就是他要的口径）；人数不采信——
        # 答案里不会建议"两个人去"，认了等于替用户拍板
        if not _days_stated(stated):
            missing.append("天数")
        if not _people_stated(claimed):
            missing.append("人数")
        if not _origin_stated(claimed):
            missing.append("出发地")
        if not (_budget_stated(claimed) or (adopt and _budget_strict(assistant_ctx))):
            missing.append("预算")
    elif req["days"] <= 0:
        missing.append("天数")

    trace.append(
        f"[intake] 需求：{req['origin']} → {'、'.join(req['destinations'])} "
        f"{req['days']}天{req['nights']}晚 {req['people']}人 预算{req['budget'] or '未设'} 风格{req['travel_type']}/{req['pace']}"
    )
    return {
        "requirements": req,
        "missing_info": missing,
        "trace": trace,
        "degraded": bool(degraded_reason),
        "degraded_reason": degraded_reason,
    }
