"""火车票实时查询：极速数据（阿里云市场）/train/ticket。

AppCode 鉴权，参数只有 date / start / end（城市名），返回车次、时刻、历时、
余票与分席别价格。接口按次计费（套餐 50 次），这里做 6 小时磁盘缓存 + 进程内
记忆，一次生成里的去程与返程不会重复请求同一组参数。

未配置 AppCode、鉴权失败、额度用尽或网络异常时一律返回空列表，
由 transport.py 回退到原来的里程估算，不抛异常给上层。
"""

from __future__ import annotations

import re
from typing import Any

import httpx

from app.config import settings
from app.storage.cache import cache

BASE_URL = "https://jisutrain.market.alicloudapi.com"
PATH = "/train/ticket"
TTL = 6 * 3600

TYPE_NAMES = {"G": "高铁", "D": "动车", "C": "城际", "Z": "直达", "T": "特快", "K": "快速", "Y": "旅游"}

# (余票字段, 价格字段, 席别名)。高铁/动车按二等座→一等座→无座排；普速退到硬卧/硬座。
# 接口里 ed=二等座、yd=一等座、sw=商务座、wz=无座、yw=硬卧、yw1/yw2/yw3=上中下铺。
SEATS_HIGH_SPEED = (
    ("numed", "priceed", "二等座"),
    ("numyd", "priceyd", "一等座"),
    ("numwz", "pricewz", "无座"),
    ("numsw", "pricesw", "商务座"),
    ("numtd", "pricetd", "特等座"),
)
SEATS_NORMAL = (
    ("numyw", "priceyw", "硬卧"),
    ("numyz", "priceyz", "硬座"),
    ("numrw", "pricerw", "软卧"),
    ("numrz", "pricerz", "软座"),
    ("numwz", "pricewz", "无座"),
    ("numed", "priceed", "二等座"),
)

_memo: dict[str, list[dict[str, Any]]] = {}


def _clean_city(name: str) -> str:
    """接口按城市/站名匹配，'成都市'/'西安市' 这类带后缀的先去掉。"""
    text = str(name or "").strip()
    for suffix in ("自治州", "地区", "盟", "市"):
        if len(text) >= len(suffix) + 2 and text.endswith(suffix):
            return text[: -len(suffix)]
    return text


def _num(value: Any) -> float | None:
    try:
        if value in (None, "", "-"):
            return None
        return float(value)
    except (TypeError, ValueError):
        return None


def _sold_out(value: Any) -> bool:
    text = str(value or "").strip()
    return text in ("", "-", "无", "0", "0张")


def _duration_min(text: str) -> int:
    hours = re.search(r"(\d+)\s*小时", text)
    minutes = re.search(r"(\d+)\s*分", text)
    return (int(hours.group(1)) * 60 if hours else 0) + (int(minutes.group(1)) if minutes else 0)


def _normalize(item: dict[str, Any]) -> dict[str, Any] | None:
    """把接口一行拉平成我们自己的结构；没票价的、不可购的直接丢掉。"""
    no = str(item.get("trainno") or "").strip().upper()
    if not no:
        return None
    if str(item.get("canbuy") or "Y").upper() == "N":
        return None
    kind = str(item.get("type") or no[:1]).upper()
    seats = SEATS_HIGH_SPEED if kind in ("G", "D", "C") else SEATS_NORMAL

    priced: list[dict[str, Any]] = []
    for num_key, price_key, seat_name in seats:
        value = _num(item.get(price_key))
        if not value or value <= 0:
            continue
        qty = str(item.get(num_key) or "").strip()
        priced.append({"price": value, "seat": seat_name, "qty": qty, "available": not _sold_out(qty)})
    if not priced:
        return None

    cheapest = min(p["price"] for p in priced)
    buyable = [p for p in priced if p["available"]]
    primary = (buyable or priced)[0]
    # 便宜席别全卖完时，别把 ¥884 的商务座当主推：仍以最低价席别为准并标注无票
    if primary["price"] > cheapest * 2:
        primary = next(p for p in priced if p["price"] == cheapest)
    alt = [f"{p['seat']} ¥{p['price']:.0f}" for p in buyable if p is not primary][:2]

    qty = primary["qty"]
    if primary["available"]:
        seats_text = f"{primary['seat']} 余 {qty} 张" if qty.isdigit() else f"{primary['seat']} 有票"
    else:
        seats_text = f"{primary['seat']} 无票"

    return {
        "trainno": no,
        "type": TYPE_NAMES.get(kind, kind),
        "from_station": str(item.get("station") or ""),
        "to_station": str(item.get("endstation") or ""),
        "depart": str(item.get("departuretime") or ""),
        "arrive": str(item.get("arrivaltime") or ""),
        "duration_text": str(item.get("costtime") or ""),
        "days": int(item.get("day") or 1),
        "price": primary["price"],
        "seat": primary["seat"],
        "seats_text": seats_text,
        "alt_seats": alt,
        "available": primary["available"],
    }


def _rank(item: dict[str, Any]) -> tuple:
    """排序：当天到达 > 非凌晨出发 > 用时短 > 出发早 > 有票。"""
    match = re.match(r"(\d{1,2}):(\d{2})", item.get("depart") or "")
    minutes = int(match.group(1)) * 60 + int(match.group(2)) if match else 12 * 60
    overnight = item.get("days", 1) > 1
    night = minutes < 6 * 60
    return (overnight, night, _duration_min(item.get("duration_text") or ""), minutes, not item.get("available"))


def search_trains(
    origin: str,
    destination: str,
    date: str,
    limit: int = 6,
) -> list[dict[str, Any]]:
    """查两城之间某天的车次，按适合排行程的顺序返回。失败返回空列表。"""
    start, end = _clean_city(origin), _clean_city(destination)
    if not settings.has_train_api or not start or not end or not date:
        return []

    key = f"{start}|{end}|{date}"
    if key in _memo:
        return _memo[key][:limit]

    cached = cache.get("train", key, TTL)
    if cached is not None:
        _memo[key] = cached
        return cached[:limit]

    try:
        resp = httpx.get(
            f"{BASE_URL}{PATH}",
            params={"date": date, "start": start, "end": end},
            headers={
                "Authorization": f"APPCODE {settings.jisu_train_appcode}",
                "Content-Type": "application/json; charset=UTF-8",
            },
            timeout=settings.request_timeout,
        )
        if resp.status_code != 200:
            _memo[key] = []
            return []
        payload = resp.json()
    except Exception:  # noqa: BLE001  接口不可用就当没有实时数据
        _memo[key] = []
        return []

    if str(payload.get("status")) not in ("0", "200"):
        _memo[key] = []
        return []

    raw = (payload.get("result") or {}).get("list") or []
    trains = [t for t in (_normalize(row) for row in raw if isinstance(row, dict)) if t]
    trains.sort(key=_rank)
    _memo[key] = trains
    cache.set("train", key, trains)
    return trains[:limit]


def best_train(origin: str, destination: str, date: str) -> dict[str, Any] | None:
    """去程/返程各取一趟最合适的。"""
    trains = search_trains(origin, destination, date, limit=1)
    return trains[0] if trains else None


def format_train(train: dict[str, Any]) -> str:
    """一句话描述，给行程正文用。"""
    return (
        f"{train['type']}{train['trainno']} {train['depart']}→{train['arrive']}"
        f"（{train['from_station']}→{train['to_station']}，{train['duration_text']}）"
    )
