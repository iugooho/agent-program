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
    """预算有没有说。说"不限/无所谓"也算说清楚了，不再追问。"""
    return bool(re.search(r"预算|人均|每人|不超过|以内|穷游|不限|无所谓|[0-9]+\s*(?:元|块|万|[wWkK])", query))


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
    # 只有"首次规划"才问缺的信息：多轮调整有底稿，再问一遍纯属打扰
    first_round = str(state.get("intent") or "plan") in ("plan", "auto") and not state.get("draft")
    if first_round and not _origin_stated(query):
        # 没说从哪儿走：按出口 IP 定位的当前城市兜底，比写死一个城市更靠谱
        req["origin"] = current_city()
    # 已经问过两轮还在缺：别再纠缠，按默认值往下走（缺什么会写进使用说明）
    exhausted = int(state.get("clarify_round") or 0) >= 2
    if first_round and not exhausted:
        if not _days_stated(query):
            missing.append("天数")
        if not _people_stated(query):
            missing.append("人数")
        if not _origin_stated(query):
            missing.append("出发地")
        if not _budget_stated(query):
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
