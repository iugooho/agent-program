"""当前位置：按出口 IP 判定的所在城市，用作"从哪儿出发"的默认值。

为什么不用浏览器定位：追问卡还没提交时前端拿不到 geolocation 授权，
而且手机/桌面授权弹窗会把"填个表"这件事变得很重。高德 IP 定位够用，
判不出来就退回 DEFAULT_ORIGIN，不让一次网络抖动把主流程卡住。
"""

from __future__ import annotations

import time
from typing import Any

import httpx

from app.config import settings
from app.storage.cache import cache

AMAP_IP_URL = "https://restapi.amap.com/v3/ip"
# IP 定位变化不频繁（换网络才变），一小时一次足够，也避免每次追问都打接口
TTL = 60 * 60

_memo: tuple[float, str] | None = None


def _plain(value: Any) -> str:
    """高德定位失败时 city/province 会是空数组，统一当空串。"""
    if isinstance(value, str):
        return value.strip()
    return ""


def _strip_suffix(name: str) -> str:
    for suffix in ("市", "地区", "自治州", "盟"):
        if name.endswith(suffix) and len(name) > len(suffix):
            return name[: -len(suffix)]
    return name


def current_city(force: bool = False) -> str:
    """当前城市名（去掉"市"后缀）；接口不可用时返回 DEFAULT_ORIGIN。"""
    global _memo
    now = time.time()
    if not force and _memo and now - _memo[0] < TTL:
        return _memo[1]

    cached = cache.get("geo", "ip-city", TTL)
    if isinstance(cached, dict) and _plain(cached.get("city")):
        city = _strip_suffix(_plain(cached.get("city")))
        _memo = (now, city)
        return city

    city = ""
    if settings.has_amap:
        try:
            with httpx.Client(
                timeout=min(5.0, settings.request_timeout),
                headers={"User-Agent": "TripPlannerAgent/1.0"},
            ) as client:
                resp = client.get(
                    AMAP_IP_URL,
                    params={"key": settings.amap_key, "output": "json"},
                )
                resp.raise_for_status()
                data = resp.json()
            if str(data.get("status")) == "1":
                name = _plain(data.get("city")) or _plain(data.get("province"))
                if name:
                    city = _strip_suffix(name)
                    cache.set(
                        "geo",
                        "ip-city",
                        {"city": city, "adcode": _plain(data.get("adcode"))},
                    )
        except Exception:
            # 定位失败不是错误：按默认城市继续，别让用户卡在追问里
            city = ""

    city = city or settings.default_origin
    _memo = (now, city)
    return city
