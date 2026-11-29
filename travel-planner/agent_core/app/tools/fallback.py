"""AI 知识兜底：无法通过高德获取数据（境外/接口异常）时，用模型生成候选并显式标注待核实。"""

from __future__ import annotations

import json
from typing import Any

from app.llm import chat_json
from app.utils.text import extract_json


def _mk_poi(item: dict[str, Any], city: str, index: int, kind: str) -> dict[str, Any]:
    return {
        "id": f"ai-{kind}-{index}",
        "name": str(item.get("name") or "").strip(),
        "type": str(item.get("type") or kind),
        "address": str(item.get("address") or item.get("area") or ""),
        "location": None,
        "lnglat": "",
        "tel": str(item.get("tel") or ""),
        "rating": item.get("rating"),
        "cost": item.get("cost"),
        "open_time": str(item.get("open_time") or ""),
        "business_area": str(item.get("area") or ""),
        "tag": "",
        "city": city,
        "photo": "",
        "source": "AI 知识（需核实）",
        "ticket": item.get("ticket"),
        "duration_min": item.get("duration_min"),
        "highlights": str(item.get("highlights") or ""),
        "booking": str(item.get("booking") or ""),
    }


def llm_city_bundle(city: str, requirements: dict[str, Any], keywords: list[str] | None = None) -> dict[str, Any]:
    """让模型给出城市候选 POI（用于境外或高德不可用场景）。"""
    system = (
        "你是资深旅行规划师，熟悉全球目的地。请输出严格 JSON，不要解释。"
        "所有价格为人民币估算区间，不确定的字段留空或写\"需核实\"。禁止编造具体电话与营业时间。"
    )
    prompt = f"""目的地城市：{city}
出行风格：{requirements.get('travel_type')}，节奏：{requirements.get('pace')}，人数：{requirements.get('people')}
兴趣：{'、'.join(requirements.get('interests') or []) or '经典必去'}
额外关注：{'、'.join(keywords or []) or '无'}

请输出 JSON：
{{
  "attractions": [{{"name":"景点名","type":"类型","area":"所在区域","ticket":120或0,"duration_min":120,"highlights":"一句话亮点","booking":"预约方式或空","rating":4.6}}],
  "hotels": [{{"name":"酒店/民宿名","area":"区域","cost":450,"rating":4.5,"type":"酒店"}}],
  "foods": [{{"name":"餐厅/小吃名","area":"区域","cost":80,"rating":4.4,"type":"本地菜"}}],
  "weather_note": "该季节气候与穿衣建议（一句话）",
  "local_tips": ["当地注意事项1","2"]
}}
要求：attractions 8-12 个（按经典度排序，含 1-2 个免费/低价选项），hotels 6 个（覆盖不同价位），foods 6 个（本地特色为主）。"""
    data = chat_json(system, prompt, temperature=0.3, max_tokens=3000)
    attractions = [
        _mk_poi(it, city, i, "attr")
        for i, it in enumerate(data.get("attractions") or [])
        if isinstance(it, dict) and it.get("name")
    ]
    hotels = [
        _mk_poi(it, city, i, "hotel")
        for i, it in enumerate(data.get("hotels") or [])
        if isinstance(it, dict) and it.get("name")
    ]
    foods = [
        _mk_poi(it, city, i, "food")
        for i, it in enumerate(data.get("foods") or [])
        if isinstance(it, dict) and it.get("name")
    ]
    return {
        "name": city,
        "input_name": city,
        "adcode": "",
        "center": None,
        "center_lnglat": "",
        "attractions": attractions,
        "hotels": hotels,
        "foods": foods,
        "weather": {"casts": [], "note": data.get("weather_note", "")},
        "emergency": {"hospitals": [], "police": []},
        "notes": list(data.get("local_tips") or []),
        "source": "AI 知识（需核实）",
        "error": "",
    }
