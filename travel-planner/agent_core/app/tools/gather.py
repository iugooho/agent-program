"""信息采集：景点 / 住宿 / 美食 / 天气 / 紧急信息 / 城际交通。"""

from __future__ import annotations

import re
import time
from collections import Counter
from datetime import datetime
from typing import Any

from app import cross_border
from app.config import settings
from app.schemas import trip_dates
from app.tools.amap import AmapError, get_amap, normalize_poi
from app.tools.fallback import llm_city_bundle
from app.tools.hotel import rank_hotels
from app.tools.transport import transport_plan
from app.utils.district import assign_districts
from app.utils.geo import haversine_km

JUNK_MARKERS = (
    "停车场", "售票", "游客中心", "服务中心", "入口", "出口", "卫生间", "厕所",
    "充电站", "加油站", "取款", "银行", "便利店", "招聘", "售楼",
)

# 高德会把民宿/美宿标成 110000 旅游景点（实测「大理云瑶·View设计师智能观景美宿」），
# 光靠 types/typecode 过滤挡不住，只能看名字。
LODGING_MARKERS = (
    "酒店", "民宿", "客栈", "宾馆", "旅馆", "青旅", "青年旅舍", "美宿", "公寓", "招待所",
)

# 同一个景区在高德被拆成十几个子节点（"大理古城-南门楼""-玉洱园""-红龙井门"…），
# 分数又只比父节点低 2~4 分，14 个名额能被一个景区占掉 9 个，行程看起来又空又折返。
# 每组最多留 cap 个：父节点 + 分数最高的子节点。
SUB_POI_CAP = 2

# 按城市 text_search 只会回老城聚集的客栈（大理实测 8 家全在古城），洱海东岸、喜洲这些片区
# 一家都进不来，planner 就只能全程住古城，于是"东岸一日游"必然当天折返。用景点当锚点补采。
FAR_DISTRICT_MIN_KM = 10.0
FAR_DISTRICT_MIN_GAP_KM = 6.0


def _top_up_attractions(
    attrs: list[dict[str, Any]],
    amap: Any,
    adcode: str,
    display_city: str,
    keywords: list[str] | None = None,
    target: int = 3,
    cap: int = 8,
) -> list[dict[str, Any]]:
    """景点少的片区按重心补采：市区常只有古城/苍山门/三塔三个点。

    截断是按分数取前 14 个，分数高的又常挤在一个片区，排到第二天下午必然
    空转 4~5 小时（质检判 P0"严重空转"）。片区既是排期单位也是补采单位：
    哪片不够补哪片，补进来的点直接沿用该片区标签。
    """
    groups: dict[str, list[dict[str, Any]]] = {}
    for poi in attrs:
        name = str(poi.get("district") or "")
        if name and poi.get("location"):
            groups.setdefault(name, []).append(poi)
    if not groups:
        return []

    have = {_norm_name(str(p.get("name") or "")) for p in attrs}
    added: list[dict[str, Any]] = []
    # 景点越少的片区越先补
    for name, pois in sorted(groups.items(), key=lambda kv: len(kv[1])):
        if len(pois) >= target or len(added) >= cap:
            continue
        lng = sum(p["location"][0] for p in pois) / len(pois)
        lat = sum(p["location"][1] for p in pois) / len(pois)
        need = target - len(pois)
        try:
            raws = amap.around_search(
                f"{lng},{lat}", "景点", radius=3000, types="风景名胜", offset=15
            )
        except AmapError:
            continue
        for raw in raws:
            if need <= 0 or len(added) >= cap:
                break
            poi = normalize_poi(raw, display_city)
            if not poi:
                continue
            key = _norm_name(str(poi.get("name") or ""))
            if not key or key in have:
                continue
            if _is_junk(poi["name"], poi["type"]) or _is_lodging(poi["name"]):
                continue
            if not poi.get("location"):
                continue
            if haversine_km((lng, lat), poi["location"]) > 3.0:
                continue
            poi["score"] = round(_attr_score(poi, keywords or []), 1)
            poi["district"] = name  # 就在片区重心 3 km 内，不用再归属一轮
            have.add(key)
            added.append(poi)
            need -= 1
    if added:
        attrs.extend(added)
    return added


def _district_anchors(
    attrs: list[dict[str, Any]],
    center: Any,
    hotels: list[dict[str, Any]] | None = None,
    hole_km: float = 3.0,
    cap: int = 3,
) -> list[dict[str, Any]]:
    """有景点、但一家酒店都没有的片区：按片区重心补采住宿。

    原来只按"离中心远 + 彼此远"挑 2 个点，双廊这种住了最合适的片区经常漏掉。
    按片区补的好处是：片区既是排期的单位，也是住宿的单位，缺哪片补哪片。
    是否"缺"只看房源，不看离行政中心的距离——高德返回的城市中心常是下关，
    离古城 20 公里，拿它判"远近"会把整个古城片区误判成远郊。
    """
    groups: dict[str, list[dict[str, Any]]] = {}
    for poi in attrs:
        name = str(poi.get("district") or "")
        if name and poi.get("location"):
            groups.setdefault(name, []).append(poi)

    anchors: list[dict[str, Any]] = []
    for name, pois in sorted(groups.items(), key=lambda kv: len(kv[1]), reverse=True):
        points = [p["location"] for p in pois]
        anchor = (
            sum(p[0] for p in points) / len(points),
            sum(p[1] for p in points) / len(points),
        )
        near = [
            h
            for h in (hotels or [])
            if h.get("location") and haversine_km(anchor, h["location"]) < hole_km
        ]
        if len(near) >= 2:
            continue  # 这片已经有得挑，不用补
        if len(pois) < 2:
            continue  # 只有一个点的片区多半是零散远点，不值得专门补房源
        anchors.append({"name": name, "location": anchor, "pois": len(pois)})
        if len(anchors) >= cap:
            break
    return anchors


def _far_districts(
    attrs: list[dict[str, Any]], center: Any, cap: int = 2
) -> list[dict[str, Any]]:
    """挑出离城市中心较远、彼此也相距较远的景点，当作补采住宿的锚点。"""
    if not center:
        return []
    picked: list[dict[str, Any]] = []
    for poi in attrs:
        loc = poi.get("location")
        if not loc or haversine_km(center, loc) < FAR_DISTRICT_MIN_KM:
            continue
        if all(haversine_km(loc, p["location"]) >= FAR_DISTRICT_MIN_GAP_KM for p in picked):
            picked.append(poi)
        if len(picked) >= cap:
            break
    return picked


def _diversify_hotels(
    hotels: list[dict[str, Any]],
    anchor: Any,
    limit: int = 8,
    priority: list[str] | None = None,
) -> list[dict[str, Any]]:
    """每个有景点的片区至少留一家酒店，剩下的名额再按分数补。

    原来按"离 anchor 的距离"分桶保底，结果双廊（24 km）和海东（15 km）、
    喜洲（12 km）挤在同一个桶里只取前两家，双廊就被挤掉了——而那正是需要住的一天。
    保底顺序按 `priority`（景点多的片区先保），不按酒店分数：
    分数是"离第一个景点近"排出来的，远片区天然吃亏。
    """
    if len(hotels) <= 3:
        return hotels[:limit]
    by_district: dict[str, list[dict[str, Any]]] = {}
    for h in hotels:  # hotels 已按分数排过，每片取排名最靠前的那家
        by_district.setdefault(str(h.get("district") or ""), []).append(h)
    picked: list[dict[str, Any]] = []
    keep = max(3, limit // 2)
    for name in priority or list(by_district):
        if name in by_district and len(picked) < keep:
            picked.append(by_district[name][0])
    for h in hotels:
        if len(picked) >= limit:
            break
        if h not in picked:
            picked.append(h)
    return picked[:limit]


def _parent_name(name: str, names: set[str]) -> str:
    """若 name 形如「父-子」「父·子」或「父+后缀」，返回最长的那个父名，否则返回空串。

    分隔符形式（`-`、`·`）无条件归组；直接拼接（"大理古城红龙井"）要求父名 ≥4 字才归组，
    这样「大理古城」能收掉它的一堆子节点，而 2 字的「洱海」不会把独立的「洱海生态廊道」吃掉。
    """
    best = ""
    for cand in names:
        if cand == name or len(cand) < 2:
            continue
        matched = name.startswith(cand + "-") or name.startswith(cand + "·")
        if not matched and len(cand) >= 4 and name.startswith(cand):
            matched = True
        if matched and len(cand) > len(best):
            best = cand
    return best


def _collapse_sub_pois(attrs: list[dict[str, Any]], cap: int = SUB_POI_CAP) -> list[dict[str, Any]]:
    """把同一景区的子节点折叠到一组，每组只留 cap 个。"""
    names = {str(p.get("name") or "") for p in attrs}
    groups: dict[str, list[dict[str, Any]]] = {}
    for poi in attrs:
        name = str(poi.get("name") or "")
        groups.setdefault(_parent_name(name, names) or name, []).append(poi)
    kept: list[dict[str, Any]] = []
    for items in groups.values():
        items.sort(key=lambda p: p.get("score", 0), reverse=True)
        kept.extend(items[:cap])
    kept.sort(key=lambda p: p.get("score", 0), reverse=True)
    return kept

TYPE_WEIGHT = (
    ("风景名胜", 10),
    ("博物馆", 8),
    ("公园", 5),
    ("寺庙", 6),
    ("古城", 9),
    ("古镇", 9),
)


def _norm_name(name: str) -> str:
    name = re.sub(r"[（(].*?[)）]", "", name)
    for suffix in ("风景名胜区", "风景区", "景区", "旅游区"):
        name = name.replace(suffix, "")
    return name.strip()


def _is_junk(name: str, type_str: str) -> bool:
    text = f"{name} {type_str}"
    return any(marker in text for marker in JUNK_MARKERS)


def _is_lodging(name: str) -> bool:
    return any(marker in name for marker in LODGING_MARKERS)


def _drop_lodging(
    attrs: list[dict[str, Any]], lodging_ids: set[str]
) -> list[dict[str, Any]]:
    """从景点里剔掉住宿 POI。

    两道关：名字像住宿的直接挡；名字看不出来的，用住宿采集到的 id 交叉剔除——
    同一个 POI 不可能既是景点又是住宿，这条比名称规则可靠。
    """
    return [
        a
        for a in attrs
        if not _is_lodging(str(a.get("name") or ""))
        and str(a.get("id") or "") not in lodging_ids
    ]


def _attr_score(poi: dict[str, Any], keywords: list[str]) -> float:
    rating = float(poi.get("rating") or 4.2)
    score = rating * 12
    text = f"{poi.get('name','')} {poi.get('type','')}"
    for marker, weight in TYPE_WEIGHT:
        if marker in text:
            score += weight
            break
    if poi.get("open_time"):
        score += 4
    if poi.get("tel"):
        score += 2
    for kw in keywords:
        if kw and kw in str(poi.get("name", "")):
            score += 6
    return score


def _dedupe(items: list[dict[str, Any]]) -> list[dict[str, Any]]:
    seen_ids: set[str] = set()
    seen_names: set[str] = set()
    out: list[dict[str, Any]] = []
    for item in items:
        pid = item.get("id")
        key = _norm_name(item.get("name", ""))
        if not key:
            continue
        if pid and pid in seen_ids:
            continue
        if key in seen_names:
            continue
        if pid:
            seen_ids.add(pid)
        seen_names.add(key)
        out.append(item)
    return out


def _merge_notes(city_short: str) -> list[str]:
    notes: list[str] = []
    general = settings.city_notes.get("_general") or {}
    city = settings.city_notes.get(city_short) or {}
    notes.extend(general.get("tips") or [])
    notes.extend(city.get("tips") or [])
    return notes


def collect_city_bundle(
    city_name: str,
    keywords: list[str] | None = None,
    requirements: dict[str, Any] | None = None,
    limit: int = 14,
) -> dict[str, Any]:
    """采集单城市的景点、酒店、美食、天气、紧急信息。"""
    requirements = requirements or {}
    keywords = [k for k in (keywords or []) if k][:6]
    amap = get_amap()
    # 采集粒度埋点：研究节点原来只回一个 research 结果，事件流里看不到"查了哪些工具"，
    # Java 的七段进度就永远点不亮"筛景点/匹配酒店"。这里记录真实耗时与状态，
    # 由 engine 统一补发成 tool.result。
    calls: list[dict[str, Any]] = []

    def _record(
        name: str,
        started: float,
        status: str = "ok",
        reason: str = "",
        **extra: Any,
    ) -> None:
        # 结构化原因字段随 tool.result 帧一起上报，Java 侧落 runtime_events/stats_event，
        # 后台运行日志才能按原因码/来源/兜底动作聚合，而不是只看到一个 degraded 状态。
        entry: dict[str, Any] = {
            "name": name,
            "status": status,
            "ms": int((time.perf_counter() - started) * 1000),
            "reason": reason,
            "round": 1,
        }
        for key, value in extra.items():
            if value not in (None, ""):
                entry[key] = value
        calls.append(entry)

    started = time.perf_counter()
    try:
        geo = amap.city_center(city_name)
    except AmapError as exc:
        _record("geocode_place", started, "degraded", str(exc))
        return llm_city_bundle(city_name, requirements, keywords) | {
            "error": str(exc),
            "tool_calls": calls,
        }
    _record("geocode_place", started, "ok" if geo else "degraded", "" if geo else "未找到城市")
    if not geo:
        return llm_city_bundle(city_name, requirements, keywords) | {
            "error": f"高德未找到城市：{city_name}",
            "tool_calls": calls,
        }

    display_city = geo.get("city") or city_name
    adcode = geo.get("adcode") or ""
    center = geo.get("location")
    center_lnglat = geo.get("raw_location") or ""

    # ---- 景点 ----
    started = time.perf_counter()
    queries = ["景点", "古城", "古镇", "博物馆", "公园"] + keywords
    raw_attrs: list[dict[str, Any]] = []
    attr_error = ""
    for kw in list(dict.fromkeys(queries))[:7]:
        try:
            raws = amap.text_search(kw, city=adcode, types="风景名胜", offset=25)
        except AmapError as exc:
            # 单个关键词失败很正常（无结果也算），但整城 0 条时必须知道原因：
            # 高德被限流时会返回 HTML punish 页，静默吞掉会让"没采到"看起来像"这城没景点"
            attr_error = attr_error or str(exc)
            continue
        for raw in raws:
            poi = normalize_poi(raw, display_city)
            if not poi or _is_junk(poi["name"], poi["type"]):
                continue
            if poi.get("typecode", "").startswith("1102"):  # 公园广场类权重低但不排除
                pass
            poi["matched_keyword"] = kw
            raw_attrs.append(poi)

    attrs = _dedupe(raw_attrs)
    # 名称过滤放在打分截断之前：截断后再剔，等于白白占掉一个景点名额
    attrs = [p for p in attrs if not _is_lodging(str(p.get("name") or ""))]
    for poi in attrs:
        poi["score"] = round(_attr_score(poi, keywords), 1)
    attrs.sort(key=lambda p: p.get("score", 0), reverse=True)
    attrs = _collapse_sub_pois(attrs)
    attrs = attrs[:limit]
    _record(
        "search_attractions",
        started,
        "ok" if attrs else "degraded",
        "" if attrs else (f"高德返回异常：{attr_error}" if attr_error else "景点为空"),
    )

    # 片区要赶在补采住宿之前算好：补哪片房源，取决于哪片有景点没酒店
    assign_districts(attrs)

    # ---- 片区景点补齐 ----
    # 市区这种片区按分数截断后常只剩两三个点，分给两天就有一个下午空转
    started = time.perf_counter()
    topped = _top_up_attractions(attrs, amap, adcode, display_city, keywords)
    if topped:
        _record("top_up_attractions", started, "ok", f"补采 {len(topped)} 个片区景点")

    # ---- 住宿 ----
    started = time.perf_counter()
    raw_hotels: list[dict[str, Any]] = []
    for kw in ("酒店", "民宿"):
        try:
            raws = amap.text_search(kw, city=adcode, types="住宿服务", offset=25)
        except AmapError:
            continue
        for raw in raws:
            poi = normalize_poi(raw, display_city)
            if poi and not _is_junk(poi["name"], poi["type"]):
                raw_hotels.append(poi)
    # 老城之外的片区按城市搜索采不到，用片区重心补一轮，否则那一片只能当天往返
    anchors = _district_anchors(attrs, center, raw_hotels, cap=3)
    if not anchors:  # 没有片区标签的城市退回旧的"挑远点"逻辑
        anchors = [{"location": d["location"]} for d in _far_districts(attrs, center, cap=2)]
    for hole in anchors:
        lng, lat = hole["location"]
        for kw in ("民宿", "酒店"):
            try:
                raws = amap.around_search(
                    f"{lng},{lat}", kw, radius=4000, types="住宿服务", offset=12
                )
            except AmapError:
                continue
            for raw in raws:
                poi = normalize_poi(raw, display_city)
                if poi and not _is_junk(poi["name"], poi["type"]):
                    raw_hotels.append(poi)
            if raws:
                break  # 这一片已经采到房源，不用再换关键词
    hotels = _dedupe(raw_hotels)
    lodging_ids = {str(h.get("id")) for h in hotels if h.get("id")}
    anchor = attrs[0].get("location") if attrs else center
    # 先定片区：片区保底名额要靠 district，排完序再补就晚了
    assign_districts(hotels, refs=attrs, near_km=3.0, prefer_refs=True)
    # 先按分数全排，再由 _diversify_hotels 保底片区名额：远片区距离扣分很重，
    # 一旦提前按分数截断，双廊/喜洲这类片区的住宿永远进不来。
    ranked = rank_hotels(hotels, anchor, requirements, limit=max(8, len(hotels)))
    # 景点越多的片区越可能被排成"住一晚"，优先保它的房源
    counts = Counter(str(p.get("district") or "") for p in attrs)
    priority = [name for name, _ in counts.most_common() if name]
    hotels = _diversify_hotels(ranked, anchor, limit=8, priority=priority)
    _record("search_hotels", started, "ok" if hotels else "degraded", "" if hotels else "住宿为空")

    # 名字看不出是住宿的（如被高德标成「旅游景点」的美宿），用 id 交叉再剔一遍
    if lodging_ids:
        kept = _drop_lodging(attrs, lodging_ids)
        if len(kept) < len(attrs):
            attrs = kept

    # ---- 美食 ----
    raw_foods: list[dict[str, Any]] = []
    # 口味偏好要落到检索词上：池子里本来就全是本地菜，
    # 只在打分阶段加分是挑不出辣的，得先去搜一批辣的进来
    food_kws = ["餐厅", "小吃", "特色菜"]
    dietary_text = " ".join(str(x) for x in (requirements.get("dietary") or []))
    if any(k in dietary_text for k in ("吃辣", "爱吃辣", "能吃辣", "无辣不欢", "重辣", "重口", "麻辣", "微辣")):
        food_kws = ["川菜", "火锅", "湘菜"] + food_kws
    elif "素食" in dietary_text:
        food_kws = ["素食", "轻食"] + food_kws
    elif "清真" in dietary_text:
        food_kws = ["清真餐厅"] + food_kws
    for kw in food_kws:
        try:
            raws = amap.text_search(kw, city=adcode, types="餐饮服务", offset=25)
        except AmapError:
            continue
        for raw in raws:
            poi = normalize_poi(raw, display_city)
            if poi and not _is_junk(poi["name"], poi["type"]):
                raw_foods.append(poi)
    foods = _dedupe(raw_foods)[:36]

    # ---- 片区 ----
    # 排期要"一天一个片区"，但候选里只有门牌号，模型只能凭名字猜"双廊在湖哪边"。
    # 从地址抽乡镇名兜住这件事；景点已在上文赋过，餐厅跟着最近的景点/酒店归属。
    assign_districts(foods, refs=attrs + hotels, near_km=3.0, prefer_refs=True)

    # ---- 天气 ----
    # 降级原因必须透传：以前 except 把异常对象丢掉、_record 也不传 reason，
    # 后台只看到 degraded，分不清是超时、限流还是空结果。
    started = time.perf_counter()
    weather: dict[str, Any] = {"casts": []}
    weather_reason = ""
    weather_reason_code = ""
    weather_error_code = ""
    if adcode:
        try:
            weather = amap.weather(adcode) or {"casts": []}
        except AmapError as exc:
            weather_error_code = "AMAP_ERROR"
            weather_reason = str(exc) or "高德天气接口异常"
            weather_reason_code = "AMAP_ERROR"
            weather = {"casts": []}
    if not weather.get("casts") and not weather_reason:
        weather_reason = "高德天气返回空 casts"
        weather_reason_code = "EMPTY_RESULT"
    _record(
        "get_city_weather",
        started,
        "ok" if weather.get("casts") else "degraded",
        weather_reason,
        reason_code=weather_reason_code,
        error_code=weather_error_code,
        source="amap",
        fallback_action="empty_casts",
        city=display_city,
        adcode=adcode,
    )

    # ---- 紧急信息 ----
    emergency = {"hospitals": [], "police": []}
    if center_lnglat:
        for key, kw, types in (
            ("hospitals", "医院", "医疗保健服务"),
            ("police", "派出所", "政府机构及社会团体"),
        ):
            try:
                raws = amap.around_search(center_lnglat, kw, radius=6000, types=types, offset=5)
            except AmapError:
                continue
            for raw in raws[:2]:
                poi = normalize_poi(raw, display_city)
                if poi:
                    emergency[key].append(
                        {"name": poi["name"], "address": poi["address"], "tel": poi["tel"] or "110/120"}
                    )

    short = display_city.replace("市", "").replace("地区", "")
    return {
        "name": display_city,
        "input_name": city_name,
        "adcode": adcode,
        "center": center,
        "center_lnglat": center_lnglat,
        "attractions": attrs,
        "hotels": hotels,
        "foods": foods,
        "weather": weather,
        "emergency": emergency,
        "notes": _merge_notes(short),
        "source": "高德地图",
        # 景点一条都没采到且高德确实报了错：把原因带上去，让上层降级说明能说清"是外部服务挂了"
        "error": attr_error if (attr_error and not attrs) else "",
        "tool_calls": calls,
    }


def _overseas_bundle(city_name: str, country: str) -> dict[str, Any]:
    """境外城市：不给假 POI，只给城市框架与降级说明。"""
    return {
        "name": city_name,
        "input_name": city_name,
        "adcode": "",
        "center": None,
        "center_lnglat": "",
        "attractions": [],
        "hotels": [],
        "foods": [],
        "tool_calls": [],
        "weather": {"casts": []},
        "emergency": {"hospitals": [], "police": []},
        "notes": [
            f"{country}城市：本系统未接入境外 POI 数据源，景点/餐厅/酒店需人工补充或接入当地数据源"
        ],
        "source": "跨境框架",
        "country": country,
        "error": "",
    }


def collect_research(    requirements: dict[str, Any],
    city_keywords: dict[str, list[str]] | None = None,
    progress=None,
) -> dict[str, Any]:
    """多城市信息汇总 + 往返大交通 + 城际交通。"""
    city_keywords = city_keywords or {}
    amap = get_amap()
    errors: list[str] = []
    cities: list[dict[str, Any]] = []

    origin_geo = None
    try:
        origin_geo = amap.city_center(requirements.get("origin") or settings.default_origin)
    except AmapError as exc:
        errors.append(f"出发地解析失败：{exc}")

    destinations = requirements.get("destinations") or []
    for idx, city in enumerate(destinations):
        if progress:
            progress(f"采集 {city} 的景点/住宿/美食/天气…")
        # 境外城市：高德没有当地 POI，别拿空结果冒充"查过了"，交给跨境框架兜底
        countries = cross_border.detect([city])
        if countries:
            cities.append(_overseas_bundle(city, countries[0]))
            continue
        bundle = collect_city_bundle(
            city,
            city_keywords.get(city, []),
            requirements,
            limit=max(12, min(20, int(requirements.get("days", 3)) * 3)),
        )
        if bundle.get("error"):
            errors.append(f"{city}: {bundle['error']}")
        cities.append(bundle)

    # ---- 城际交通 ----
    intercity: list[dict[str, Any]] = []
    for i in range(len(cities) - 1):
        a, b = cities[i], cities[i + 1]
        if not a.get("center") or not b.get("center"):
            continue
        intercity.append(
            _intercity_leg(a, b, requirements)
        )

    # ---- 往返大交通 ----
    long_transport: dict[str, Any] = {}
    if origin_geo and cities and cities[0].get("center"):
        long_transport = transport_plan(
            origin_geo, _bundle_geo(cities[0]), requirements, requirements.get("start_date", "")
        )
        # 返程按最后一天算，单城也要查，否则预算里只有单程
        if cities[-1].get("center"):
            back_date = requirements.get("start_date", "")
            dates = trip_dates(back_date, int(requirements.get("days") or 1))
            if dates:
                back_date = dates[-1]
            back_req = dict(requirements, origin=cities[-1].get("name", ""))
            back = transport_plan(_bundle_geo(cities[-1]), origin_geo, back_req, back_date)
            long_transport["return"] = back.get("recommended")
            long_transport["return_options"] = back.get("options", [])
        long_transport["destination"] = cities[0].get("name", "")

    return {
        "generated_at": datetime.now().isoformat(timespec="seconds"),
        "origin": origin_geo,
        "cities": cities,
        "intercity": intercity,
        "long_transport": long_transport,
        "errors": errors,
        # 各城市的工具调用明细汇总：engine 会逐条补发 tool.result，进度与轨迹都靠它
        "tool_calls": [call for city in cities for call in (city.get("tool_calls") or [])],
        "source_note": "景点/住宿/餐饮/天气/距离来自高德地图开放平台；门票与开放时间为参考值，出行前需在官方渠道核实。",
    }


def _bundle_geo(city: dict[str, Any]) -> dict[str, Any]:
    """把城市采集结果转成地理编码结构，供交通估算使用。"""
    return {
        "location": city.get("center"),
        "raw_location": city.get("center_lnglat"),
        "city": city.get("name"),
        "adcode": city.get("adcode"),
    }


def _intercity_leg(a: dict[str, Any], b: dict[str, Any], requirements: dict[str, Any]) -> dict[str, Any]:
    from app.tools.transport import build_long_transport_options

    options = build_long_transport_options(_bundle_geo(a), _bundle_geo(b), requirements)
    best = options[0] if options else None
    return {
        "from": a.get("name"),
        "to": b.get("name"),
        "distance_km": best.get("distance_km") if best else 0,
        "recommended": best,
        "options": options,
    }
