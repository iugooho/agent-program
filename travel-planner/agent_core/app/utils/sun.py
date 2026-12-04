"""日出日落估算：给排程提供"天黑前收工"的参考线。

只做天文近似（NOAA 简化式），误差约 ±10 分钟，足够用于"晚上还适不适合户外"这类判断；
行程单里一律标注"参考"，不当作权威天文数据使用。
"""

from __future__ import annotations

import math
from datetime import date

# 中国全境统一用东八区，时区偏移固定 8 小时
TZ_OFFSET_HOURS = 8.0


def _declination(day_of_year: int) -> float:
    """太阳赤纬（度），Cooper 近似式。"""
    return 23.45 * math.sin(math.radians(360.0 * (284 + day_of_year) / 365.0))


def _day_of_year(d: date) -> int:
    return d.timetuple().tm_yday


def sun_times(lat: float, lng: float, day: date) -> tuple[int, int] | None:
    """返回 (日出分钟数, 日落分钟数)，本地时间；极昼极夜或坐标非法返回 None。"""
    try:
        lat = float(lat)
        lng = float(lng)
    except (TypeError, ValueError):
        return None
    if not -90.0 < lat < 90.0:
        return None

    decl = math.radians(_declination(_day_of_year(day)))
    phi = math.radians(lat)
    # 大气折射与日面视半径修正 -0.833°
    cos_h = (math.sin(math.radians(-0.833)) - math.sin(phi) * math.sin(decl)) / (
        math.cos(phi) * math.cos(decl)
    )
    if cos_h >= 1 or cos_h <= -1:
        return None
    hour_angle = math.degrees(math.acos(cos_h)) / 15.0

    solar_noon = 12.0 - lng / 15.0 + TZ_OFFSET_HOURS
    sunrise = solar_noon - hour_angle
    sunset = solar_noon + hour_angle
    return (
        int(round(max(0.0, min(24.0, sunrise)) * 60)),
        int(round(max(0.0, min(24.0, sunset)) * 60)),
    )


def sunset_minutes(lat: float | None, lng: float | None, day: date | None) -> int | None:
    """只取日落，排程里最常用的就是这一条。"""
    if lat is None or lng is None or day is None:
        return None
    times = sun_times(lat, lng, day)
    return times[1] if times else None
