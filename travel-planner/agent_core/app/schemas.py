"""数据结构定义：需求归一化 + 行程校验模型。"""

from __future__ import annotations

from datetime import date, timedelta
from typing import Any

from pydantic import BaseModel, Field, field_validator

from app.config import settings

# 天数上限。15 天是"正常长线"与"输入异常"的分界：
# 再长用户自己也会拆段规划，而一次排满 30 天意味着每天都要跑一遍检索、
# 开放时间与天气，既拖慢出稿，也让"缺数据"的窟窿成倍放大。
DAYS_MAX = 15


# ----------------------------- 需求 -----------------------------
def default_requirements() -> dict[str, Any]:
    return {
        "origin": settings.default_origin,
        "destinations": [],
        "days": 3,
        "nights": 2,
        "people": 2,
        "budget": None,
        "travel_type": "自由行",
        "pace": "适中",
        "interests": [],
        "dietary": [],
        "taboos": [],
        "transport_preference": "不限",
        "start_date": (date.today() + timedelta(days=1)).isoformat(),
        "hotel_preference": "交通便利、性价比",
        "notes": "",
    }


def _as_list(value: Any) -> list[str]:
    if value is None:
        return []
    if isinstance(value, str):
        value = value.replace("，", ",").replace("、", ",")
        return [v.strip() for v in value.split(",") if v.strip()]
    if isinstance(value, (list, tuple, set)):
        return [str(v).strip() for v in value if str(v).strip()]
    return [str(value)]


def normalize_requirements(raw: dict[str, Any], base: dict[str, Any] | None = None) -> dict[str, Any]:
    base = dict(base or default_requirements())
    data = {**base, **(raw or {})}

    def to_int(key: str, minimum: int, maximum: int, fallback: int) -> int:
        try:
            value = int(float(str(data.get(key)).strip()))
        except Exception:
            value = fallback
        return max(minimum, min(maximum, value))

    days = to_int("days", 1, DAYS_MAX, base.get("days", 3))
    # 晚数没说就按"天数-1"推。不能沿用 base 里的旧 nights：上一轮的 2 晚会算出"10 天 2 晚"
    if "nights" in (raw or {}):
        nights = to_int("nights", 0, DAYS_MAX, max(0, days - 1))
    else:
        nights = max(0, days - 1)
    # 晚数不可能超过"天数-1"，否则会排出"3 天 4 晚"这种自相矛盾的行程
    nights = min(nights, max(0, days - 1))
    people = to_int("people", 1, 50, base.get("people", 2))

    budget = data.get("budget")
    if budget in ("", None, "null", "None"):
        budget_val: float | None = None
    else:
        try:
            budget_val = float(str(budget).replace("元", "").replace("¥", "").replace(",", "").strip())
        except Exception:
            budget_val = None
    if budget_val is not None and budget_val < 200:
        budget_val = None

    start = str(data.get("start_date") or "").strip()
    if len(start) < 10:
        start = (date.today() + timedelta(days=1)).isoformat()

    data.update(
        {
            "origin": str(data.get("origin") or settings.default_origin).strip(),
            "destinations": _as_list(data.get("destinations")),
            "days": days,
            "nights": nights,
            "people": people,
            "budget": budget_val,
            "travel_type": str(data.get("travel_type") or "自由行").strip(),
            "pace": str(data.get("pace") or "适中").strip(),
            "interests": _as_list(data.get("interests")),
            "dietary": _as_list(data.get("dietary")),
            "taboos": _as_list(data.get("taboos")),
            "transport_preference": str(data.get("transport_preference") or "不限").strip(),
            "start_date": start,
            "hotel_preference": str(data.get("hotel_preference") or "交通便利、性价比").strip(),
            "notes": str(data.get("notes") or "").strip(),
        }
    )
    # 去重但保序
    for key in ("destinations", "interests", "dietary", "taboos"):
        uniq: list[str] = []
        for item in data[key]:
            if item not in uniq:
                uniq.append(item)
        data[key] = uniq
    return data


def trip_dates(start_date: str, days: int) -> list[str]:
    try:
        start = date.fromisoformat(start_date[:10])
    except Exception:
        start = date.today() + timedelta(days=1)
    return [(start + timedelta(days=i)).isoformat() for i in range(max(1, days))]


# ----------------------------- 行程模型 -----------------------------
class Activity(BaseModel):
    period: str = "上午"
    # sight=景点 / meal=餐（从 meals 落进时间轴，避免相邻活动之间出现无解释的空档）
    kind: str = "sight"
    date: str = ""
    time: str = ""
    title: str = ""
    poi_id: str = ""
    city: str = ""
    address: str = ""
    duration_min: int = 90
    transport: str = ""
    cost: float = 0.0
    tips: str = ""
    indoor: bool | None = None
    location: Any = None
    tel: str = ""
    open_time: str = ""
    booking: str = ""
    # 排程阶段算出来的提醒（开放时间冲突、日落、季节、节假日排队），质检据此升级成 P0/P1
    schedule_warnings: list[str] = Field(default_factory=list)
    sunset: str = ""

    @field_validator("cost", mode="before")
    @classmethod
    def _cost(cls, v: Any) -> float:
        try:
            return float(v)
        except Exception:
            return 0.0


class Meal(BaseModel):
    slot: str = "午餐"
    name: str = ""
    address: str = ""
    # 高德坐标，成稿里餐厅要在规划台地图上打点；缺了就少一个色块
    location: Any = None
    avg_cost: float = 0.0
    unit_cost: float = 0.0
    why: str = ""
    poi_id: str = ""
    time: str = ""
    leg_min: int = 0  # 到这家餐厅的路上时间，插时间轴时用来留交通


class HotelStay(BaseModel):
    name: str = ""
    city: str = ""
    address: str = ""
    price: float = 0.0
    rating: float | None = None
    rooms: int = 1
    nights: int = 1
    reason: str = ""
    poi_id: str = ""
    checkin: str = "14:00 后"
    location: Any = None


class DayPlan(BaseModel):
    day: int = 1
    date: str = ""
    city: str = ""
    theme: str = ""
    weather: str = ""
    intensity: str = "适中"
    activities: list[Activity] = Field(default_factory=list)
    meals: list[Meal] = Field(default_factory=list)
    hotel: HotelStay | None = None
    notes: str = ""
    day_cost: float = 0.0

    def activities_by_period(self, period: str) -> list[Activity]:
        return [a for a in self.activities if a.period == period]


class Itinerary(BaseModel):
    title: str
    summary: str = ""
    framework: bool = False
    requirements: dict[str, Any] = Field(default_factory=dict)
    days: list[DayPlan] = Field(default_factory=list)
    long_transport: list[dict[str, Any]] = Field(default_factory=list)
    local_transport: list[dict[str, Any]] = Field(default_factory=list)
    budget: dict[str, Any] = Field(default_factory=dict)
    total_cost: float = 0.0
    tips: list[str] = Field(default_factory=list)
    packing: list[str] = Field(default_factory=list)
    pitfalls: list[str] = Field(default_factory=list)
    emergency: dict[str, Any] = Field(default_factory=dict)
    booking_checklist: list[str] = Field(default_factory=list)
    sources: list[str] = Field(default_factory=list)
    assumptions: list[str] = Field(default_factory=list)
