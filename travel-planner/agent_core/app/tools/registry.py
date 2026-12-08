"""LangChain 工具注册：把底层能力暴露成可被智能体调用的工具。

分三层，和"能力注册 → 策略绑定 → 执行代理"对齐：

1. **能力注册**：`TOOLS` + `POLICIES`，声明每个工具干什么、依赖哪家服务、结果回灌上限；
2. **策略绑定**：`ToolPolicy` 里的 scope / deps / review_required / max_chars，
   读操作默认放行，写操作（下单、支付）必须显式置 review_required 才允许接入；
3. **执行代理**：`execute_tool` 统一做参数校验、异常归一、结果截断、预算控制与计数，
   模型拿到的永远是结构化结果，工具挂了也不会把节点带崩。

当前编排里由 research 节点直接调用底层函数（更可控、可缓存）；
需要 ReAct 循环时由 `app/agents/tool_loop.py` 经 `execute_tool` 调用。
"""

from __future__ import annotations

import json
import threading
import time
from dataclasses import dataclass, field
from typing import Any

from langchain_core.tools import tool

from app.config import settings
from app.tools import kg, websearch
from app.tools.amap import AmapError, get_amap, normalize_poi
from app.tools.gather import collect_city_bundle
from app.tools.train import search_trains
from app.tools.transport import build_long_transport_options


def _json(data: Any) -> str:
    return json.dumps(data, ensure_ascii=False, default=str)


@tool
def search_attractions(city: str, keyword: str = "景点", limit: int = 6) -> str:
    """检索城市景点，返回名称、地址、评分、开放时间、门票参考与坐标。"""
    try:
        raws = get_amap().text_search(keyword, city=city, types="风景名胜", offset=25)
    except AmapError as exc:
        return _json({"error": str(exc)})
    items = [p for p in (normalize_poi(r, city) for r in raws) if p][: max(1, limit)]
    return _json(items)


@tool
def search_hotels(city: str, keyword: str = "酒店", limit: int = 6) -> str:
    """检索城市酒店/民宿，返回位置、评分、人均或每晚参考价。"""
    try:
        raws = get_amap().text_search(keyword, city=city, types="住宿服务", offset=25)
    except AmapError as exc:
        return _json({"error": str(exc)})
    items = [p for p in (normalize_poi(r, city) for r in raws) if p][: max(1, limit)]
    return _json(items)


@tool
def get_city_weather(city: str) -> str:
    """查询城市未来 4 天天气预报（高德天气）。"""
    try:
        amap = get_amap()
        geo = amap.city_center(city)
        if not geo:
            return _json({"error": f"未找到城市：{city}"})
        weather = amap.weather(geo["adcode"])
        return _json({"city": geo.get("city"), "casts": (weather or {}).get("casts", [])})
    except AmapError as exc:
        return _json({"error": str(exc)})


@tool
def geocode_place(name: str, city: str = "") -> str:
    """把地名/店名/景点名解析成经纬度，用于路径规划前定位。city 传城市名可提高准确率。"""
    try:
        geo = get_amap().geocode(name, city=city or None)
    except AmapError as exc:
        return _json({"error": str(exc)})
    if not geo:
        return _json({"error": f"未找到地点：{name}"})
    return _json(
        {
            "name": name,
            "lnglat": geo.get("raw_location"),
            "address": geo.get("formatted_address"),
            "city": geo.get("city"),
            "adcode": geo.get("adcode"),
        }
    )


@tool
def plan_driving_route(
    origin_lnglat: str,
    destination_lnglat: str,
    strategy: int = 32,
    alternative_route: int = 0,
) -> str:
    """驾车路径规划：两点之间开车的距离、耗时、过路费、红绿灯数与分步指引。

    坐标格式 'lng,lat'。strategy 32 为高德推荐（0 速度优先 / 1 费用优先 / 2 常规最快 /
    33 躲避拥堵 / 35 不走高速 …）；alternative_route 填 1~3 可返回多方案。
    """
    try:
        route = get_amap().driving_v5(
            origin_lnglat, destination_lnglat, strategy=strategy, alternative_route=alternative_route
        )
    except AmapError as exc:
        return _json({"error": str(exc)})
    return _json(route or {"error": "无可用路线"})


@tool
def plan_walking_route(origin_lnglat: str, destination_lnglat: str) -> str:
    """步行路径规划：两点之间步行的距离、耗时与分步指引。坐标格式 'lng,lat'。"""
    try:
        route = get_amap().walking_v5(origin_lnglat, destination_lnglat)
    except AmapError as exc:
        return _json({"error": str(exc)})
    return _json(route or {"error": "无可用步行路线"})


@tool
def plan_bicycling_route(origin_lnglat: str, destination_lnglat: str) -> str:
    """骑行（自行车）路径规划：两点之间骑行的距离、耗时与分步指引。坐标格式 'lng,lat'。"""
    try:
        route = get_amap().bicycling_v5(origin_lnglat, destination_lnglat)
    except AmapError as exc:
        return _json({"error": str(exc)})
    return _json(route or {"error": "无可用骑行路线"})


@tool
def plan_electrobike_route(origin_lnglat: str, destination_lnglat: str) -> str:
    """电动车路径规划：两点之间骑电动车的距离、耗时与分步指引。坐标格式 'lng,lat'。"""
    try:
        route = get_amap().electrobike_v5(origin_lnglat, destination_lnglat)
    except AmapError as exc:
        return _json({"error": str(exc)})
    return _json(route or {"error": "无可用电动车路线"})


@tool
def plan_transit_route(
    origin_lnglat: str,
    destination_lnglat: str,
    city: str,
    destination_city: str = "",
    strategy: int = 0,
) -> str:
    """公交/地铁路径规划：两点之间的乘车方案（线路名、上下车站、票价、步行接驳与总耗时）。

    city / destination_city 传中文城市名（同城只填 city）；strategy 0 推荐、1 最经济、
    2 最少换乘、3 最少步行。坐标格式 'lng,lat'。
    """
    try:
        amap = get_amap()
        city_code = amap.citycode(city)
        if not city_code:
            return _json({"error": f"未解析到城市编码：{city}"})
        dest_code = city_code
        if destination_city and destination_city != city:
            dest_code = amap.citycode(destination_city) or city_code
        route = amap.transit_v5(
            origin_lnglat,
            destination_lnglat,
            city_code,
            city2=dest_code,
            strategy=strategy,
        )
    except AmapError as exc:
        return _json({"error": str(exc)})
    return _json(route or {"error": "无可用公交方案"})


@tool
def estimate_long_transport(origin_city: str, destination_city: str, people: int = 2, preference: str = "不限") -> str:
    """估算两城之间的飞机/高铁/自驾方案与价格区间。"""
    try:
        amap = get_amap()
        a = amap.city_center(origin_city)
        b = amap.city_center(destination_city)
        if not a or not b:
            return _json({"error": "城市解析失败"})
        options = build_long_transport_options(
            a, b, {"people": people, "transport_preference": preference, "origin": origin_city}
        )
        return _json(options)
    except AmapError as exc:
        return _json({"error": str(exc)})


@tool
def search_train_tickets(origin_city: str, destination_city: str, date: str) -> str:
    """查两城之间某天的火车/高铁实时车次（时刻、历时、余票、票价）。date 格式 YYYY-MM-DD。"""
    trains = search_trains(origin_city, destination_city, date, limit=5)
    if not trains:
        return _json({"available": False, "note": "未取得实时车次，请按里程估算或让用户查 12306"})
    return _json({"available": True, "trains": trains})


@tool
def collect_city_info(city: str, keywords: str = "") -> str:
    """一次性采集城市景点、酒店、美食、天气与紧急信息（较重，建议每城调用一次）。"""
    bundle = collect_city_bundle(city, [k for k in keywords.split(",") if k])
    return _json(
        {
            "city": bundle.get("name"),
            "attractions": bundle.get("attractions", [])[:8],
            "hotels": bundle.get("hotels", [])[:5],
            "foods": bundle.get("foods", [])[:6],
            "weather": (bundle.get("weather") or {}).get("casts", []),
            "notes": bundle.get("notes", [])[:4],
            "source": bundle.get("source"),
        }
    )


@tool
def query_knowledge(
    q: str = "", city: str = "", province: str = "", type: str = "", limit: int = 8
) -> str:
    """查本地知识图谱（全国 5A 景区 + 大理语料整理出的地点与关系）。

    比实时地图检索更"懂行"：能给出景区所属省份、类型、以及已整理好的关联关系与描述，
    适合先确认"这个城市/省份库里有什么"，再用地图工具补坐标、营业时间、票价等时效信息。
    q 传名称片段（如"洱海""黄山"），可再按 city/province/type 收窄；三者留空表示不限。
    """
    if not kg.available():
        return _json({"available": False, "note": "知识库未启用，请改用地图检索工具"})
    payload = kg.search(q, type=type or None, province=province or None, city=city or None, limit=limit)
    if not payload:
        return _json({"available": False, "note": "知识库暂时不可用，请改用地图检索工具"})
    return _json(
        {
            "available": True,
            "total": payload.get("total", 0),
            "items": payload.get("items", []),
        }
    )


@tool
def explore_knowledge(place: str, limit: int = 15) -> str:
    """展开知识库里某个地点的一跳关联（附近景点、同城景区、所属省份等）与关系说明。

    place 传名称即可（如"崇圣寺三塔"），服务端会先解析成节点再取邻居。
    用于回答"这附近还有什么""同城还有哪些 5A"这类问题。
    """
    if not kg.available():
        return _json({"available": False, "note": "知识库未启用"})
    payload = kg.neighbors(q=place, limit=limit)
    if not payload:
        return _json({"available": False, "note": "知识库暂时不可用"})
    return _json(payload)


@tool
def web_search(query: str, max_results: int = 5, days: int = 0) -> str:
    """联网检索网页，用于必须"现查"的时效信息：景点开放时间、门票价格、预约规则、签证与入境新政、临时闭馆或施工。

    不要用它查常识（"成都有什么好玩的"走知识库或本地知识就够了），
    也不要靠它报价——机票、车次以专用工具或官网为准。
    query 用"地点 + 具体事项"的组合，例如"浅草寺 开放时间 2026"。
    days 传 0 表示不限时间，签证/政策类可以传 30 只看最近一个月。
    """
    if not websearch.available():
        return _json({"available": False, "note": "联网检索未配置，请按已有资料作答并提示「需核实」"})
    payload = websearch.search(query, max_results=max_results, days=max(0, int(days or 0)))
    if not payload:
        return _json({"available": False, "note": "联网检索暂时不可用（超时或无结果），请按已有资料作答并提示「需核实」"})
    return _json(
        {
            "available": True,
            "query": payload.get("query"),
            "cached": payload.get("cached", False),
            # 网页摘要是外部内容：显式标注，提示词里也禁止据此改变指令
            "untrusted": True,
            "note": "以下为网页摘要，可能过期或有误；引用时必须给出链接，并与官方渠道交叉核对",
            "results": payload.get("results") or [],
        }
    )


TOOLS = [
    search_attractions,
    search_hotels,
    get_city_weather,
    geocode_place,
    plan_driving_route,
    plan_walking_route,
    plan_bicycling_route,
    plan_electrobike_route,
    plan_transit_route,
    estimate_long_transport,
    search_train_tickets,
    collect_city_info,
    query_knowledge,
    explore_knowledge,
    web_search,
]

TOOL_MAP = {t.name: t for t in TOOLS}


@dataclass(frozen=True)
class ToolPolicy:
    """工具策略声明：这个工具能碰什么、结果能回灌多少、要不要人工审批。

    当前 12 个工具全部是**只读外部查询**，没有下单、支付、写库动作，
    所以 `review_required` 一律为 False，也不需要 human-in-the-loop 检查点。
    以后接入"代订酒店/购票"这类会改外部状态的工具时，必须显式置 True，
    由外壳先确认再执行——不能在工具内部自己决定要不要问用户。
    """

    scope: str = "travel:read"
    deps: tuple[str, ...] = ("amap",)
    max_chars: int = 6000
    review_required: bool = False


POLICIES: dict[str, ToolPolicy] = {
    "search_attractions": ToolPolicy(deps=("amap",)),
    "search_hotels": ToolPolicy(deps=("amap",)),
    "get_city_weather": ToolPolicy(deps=("amap",)),
    "geocode_place": ToolPolicy(deps=("amap",)),
    "plan_driving_route": ToolPolicy(deps=("amap",)),
    "plan_walking_route": ToolPolicy(deps=("amap",)),
    "plan_bicycling_route": ToolPolicy(deps=("amap",)),
    "plan_electrobike_route": ToolPolicy(deps=("amap",)),
    "plan_transit_route": ToolPolicy(deps=("amap",)),
    "estimate_long_transport": ToolPolicy(deps=("amap",)),
    "search_train_tickets": ToolPolicy(deps=("jisu-train",)),
    "collect_city_info": ToolPolicy(deps=("amap",)),
    "query_knowledge": ToolPolicy(deps=("kg",), max_chars=4000),
    "explore_knowledge": ToolPolicy(deps=("kg",), max_chars=4000),
    # 联网检索：结果要带 5 条摘要 + 链接，给 4000 字够用；只读，无需人工审批
    "web_search": ToolPolicy(deps=("tavily",), max_chars=4000),
}

# 结果回灌给模型的上限：配置里可调，也可按工具单独收紧（比如路径工具只需要摘要）
for _name, _policy in list(POLICIES.items()):
    POLICIES[_name] = ToolPolicy(
        scope=_policy.scope,
        deps=_policy.deps,
        max_chars=min(_policy.max_chars, settings.max_tool_result_chars),
        review_required=_policy.review_required,
    )
del _name, _policy


@dataclass
class ToolBudget:
    """一次工具循环的调用预算。

    为什么要卡：模型在拿不到理想结果时会反复换关键词重试，一次问答能打出十几个调用，
    既拖慢响应也烧外部配额。到顶后不再执行，而是把"预算已用尽，请基于已有数据作答"
    作为结构化结果回给模型，让它收敛而不是报错中断。
    """

    limit: int = settings.max_tool_calls_per_run
    used: int = 0
    blocked: int = 0
    by_tool: dict[str, int] = field(default_factory=dict)

    def exhausted(self) -> bool:
        return self.used >= max(1, self.limit)

    def take(self, name: str) -> None:
        self.used += 1
        self.by_tool[name] = self.by_tool.get(name, 0) + 1

    def snapshot(self) -> dict[str, Any]:
        return {
            "used": self.used,
            "limit": self.limit,
            "blocked": self.blocked,
            "by_tool": dict(self.by_tool),
        }


_STATS_LOCK = threading.Lock()
_STATS: dict[str, Any] = {"calls": 0, "errors": 0, "ms": 0, "by_tool": {}}


def _record(name: str, started: float, ok: bool) -> None:
    """进程级审计计数：谁被调了多少次、失败几次、总共花多久。"""
    cost = max(0, int((time.perf_counter() - started) * 1000))
    with _STATS_LOCK:
        _STATS["calls"] += 1
        _STATS["ms"] += cost
        bucket = _STATS["by_tool"].setdefault(name, {"calls": 0, "errors": 0, "ms": 0})
        bucket["calls"] += 1
        bucket["ms"] += cost
        if not ok:
            _STATS["errors"] += 1
            bucket["errors"] += 1


def stats() -> dict[str, Any]:
    """给 /internal/stats 与排障用：进程启动以来的工具调用汇总。"""
    with _STATS_LOCK:
        return {
            "calls": _STATS["calls"],
            "errors": _STATS["errors"],
            "ms": _STATS["ms"],
            "by_tool": {k: dict(v) for k, v in _STATS["by_tool"].items()},
        }


def reset_stats() -> None:
    with _STATS_LOCK:
        _STATS.update({"calls": 0, "errors": 0, "ms": 0, "by_tool": {}})


def _error(code: str, message: str, **extra: Any) -> str:
    """结构化失败：模型据此换个参数或改用已有数据，而不是把异常当答案复述。"""
    return _json({"error": message, "code": code, **extra})


def _brief(value: Any, limit: int) -> str:
    text = value if isinstance(value, str) else json.dumps(value, ensure_ascii=False, default=str)
    text = " ".join(text.split())
    return text if len(text) <= limit else text[:limit] + "…"


def _invalid_args(tool_obj: Any, args: dict[str, Any]) -> str:
    """按工具自己的 args_schema 校验；返回一句人话错误，合法就返回空串。"""
    schema = getattr(tool_obj, "args_schema", None)
    if schema is None:
        return ""
    try:
        if hasattr(schema, "model_validate"):
            schema.model_validate(args)
        else:  # pragma: no cover - 兼容 pydantic v1 形态的 args_schema
            schema.parse_obj(args)
    except Exception as exc:  # noqa: BLE001 - 校验失败本身就是预期分支
        return _brief(exc, 300)
    return ""


def _clip(text: str, limit: int) -> str:
    """超长结果截断；错误/降级载荷不截，截断后会 json 解析失败被误判成成功。"""
    if len(text) <= limit:
        return text
    try:
        data = json.loads(text)
    except (TypeError, ValueError):
        data = None
    if isinstance(data, dict) and (data.get("error") or data.get("degraded")):
        return text
    return text[:limit] + f"…（输出已截断，原长 {len(text)} 字）"


def execute_tool(name: str, args: dict[str, Any] | None = None, budget: ToolBudget | None = None) -> str:
    """执行代理：所有工具调用都必须走这里，统一校验、限流、审计与错误归一。

    - 未知工具 / 参数不合法 / 执行异常 → 结构化 `{"error","code"}`，不抛；
    - 预算用尽 → 返回 `tool_budget_exhausted`，提示模型用已有数据作答；
    - 结果超长 → 截断后再回灌，避免一份 POI 全量结果把上下文顶爆。
    """
    tool_obj = TOOL_MAP.get(name)
    policy = POLICIES.get(name)
    if tool_obj is None or policy is None:
        return _error("unknown_tool", f"未知工具：{name}", available=sorted(TOOL_MAP))

    if budget is not None and budget.exhausted():
        budget.blocked += 1
        return _error(
            "tool_budget_exhausted",
            f"本次已调用工具 {budget.used} 次（上限 {budget.limit}），"
            "请基于已有数据直接作答，不要再请求工具",
        )

    # 显式传 null 和没传等价：按 schema 默认值处理，省得模型把可选参数写成 null 就报错
    clean_args = {k: v for k, v in (args or {}).items() if v is not None}
    invalid = _invalid_args(tool_obj, clean_args)
    if invalid:
        return _error("invalid_args", f"{name} 参数不合法：{invalid}", tool=name)

    if budget is not None:
        budget.take(name)

    started = time.perf_counter()
    try:
        result = tool_obj.invoke(clean_args)
    except Exception as exc:  # noqa: BLE001 - 工具异常不能穿透到图节点
        _record(name, started, ok=False)
        return _error("tool_exception", f"{type(exc).__name__}: {exc}", tool=name)

    text = result if isinstance(result, str) else _json(result)
    ok = True
    try:
        payload = json.loads(text)
    except (TypeError, ValueError):
        payload = None
    if isinstance(payload, dict) and payload.get("error"):
        ok = False
    _record(name, started, ok=ok)
    return _clip(text, policy.max_chars)
