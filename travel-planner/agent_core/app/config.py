"""全局配置：路径、密钥、运行参数、风格预设与地理映射表。"""

from __future__ import annotations

import json
import os
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

from dotenv import load_dotenv

BASE_DIR = Path(__file__).resolve().parent.parent
# 与 Java 后端、Vite 共用上一级 travel-planner/.env.local；显式进程环境变量优先。
# 可选的 agent_core/.env 先加载，仅用于本目录单独调试时覆盖共享默认值。
load_dotenv(BASE_DIR / ".env", override=False)
load_dotenv(BASE_DIR.parent / ".env.local", override=False)


def _path_from_env(name: str, default: Path) -> Path:
    value = os.getenv(name)
    return Path(value).expanduser() if value and value.strip() else default


def _load_json(path: Path, default: Any) -> Any:
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except Exception:
        return default


@dataclass(frozen=True)
class Settings:
    # 大模型
    deepseek_api_key: str = os.getenv("DEEPSEEK_API_KEY", "")
    deepseek_base_url: str = os.getenv("DEEPSEEK_BASE_URL", "https://api.deepseek.com/v1")
    deepseek_model: str = os.getenv("DEEPSEEK_MODEL", "deepseek-chat")
    # 高德
    amap_key: str = os.getenv("AMAP_API_KEY", "")
    # 飞猪
    feizhu_key: str = os.getenv("FEIZHU_API_KEY", "")
    feizhu_base_url: str = os.getenv("FEIZHU_BASE_URL", "")
    # 极速数据 火车票（阿里云市场，AppCode 鉴权）
    jisu_train_appcode: str = os.getenv("JISU_TRAIN_APPCODE", "")
    # 联网检索（Tavily）：只补"时效类"信息——开放时间、票价、签证、临时闭馆。
    # 不配就整条链路降级成"按通用知识作答"，规划主干不依赖它
    tavily_key: str = os.getenv("TAVILY_API_KEY", "")
    tavily_max_results: int = int(os.getenv("TAVILY_MAX_RESULTS", "5"))
    # 内网令牌：Java 后端用 X-Internal-Token 调本服务，两边必须一致
    # 变量名与后端的 APP_AGENT_INTERNAL_TOKEN 对齐，部署时只配一处即可
    agent_internal_token: str = os.getenv("APP_AGENT_INTERNAL_TOKEN", "dev-internal-token")
    # Java 后端地址：知识图谱命中回传走它的 /internal/v1/knowledge/hits。
    # 关掉开关就不回传（离线跑评测时用），失败一律静默，不能影响出稿。
    backend_base_url: str = os.getenv("APP_BACKEND_BASE_URL", "http://127.0.0.1:8080")
    kg_report_enabled: bool = os.getenv("APP_KG_REPORT_ENABLED", "true").lower() in ("1", "true", "yes")
    # 成稿回调：run 收尾后把行程主动推给 Java 落库（/internal/v1/agent/runs/{id}/complete）。
    # 这是"生成完就有历史"的兜底通道，Java 那边的事件流路径断了也照样存得下来。
    # 离线跑评测时关掉，避免污染业务库。
    itinerary_callback_enabled: bool = os.getenv(
        "APP_ITINERARY_CALLBACK_ENABLED", "true"
    ).lower() in ("1", "true", "yes")
    # 运行
    default_origin: str = os.getenv("DEFAULT_ORIGIN", "成都")
    max_revisions: int = int(os.getenv("MAX_REVISIONS", "2"))
    request_timeout: float = float(os.getenv("REQUEST_TIMEOUT", "25"))
    # 工具治理：一次工具循环最多调几次、单个结果回灌给模型前最多留多少字。
    # 超预算不是报错，而是让模型"拿现有数据先答"，否则它会一直换参数重试。
    max_tool_calls_per_run: int = int(os.getenv("MAX_TOOL_CALLS_PER_RUN", "40"))
    max_tool_result_chars: int = int(os.getenv("MAX_TOOL_RESULT_CHARS", "6000"))
    # 市内交通是否用高德路径 2.0 实测覆盖估算（关掉则全部走纯几何估算）
    precise_route_enabled: bool = os.getenv("PRECISE_LOCAL_ROUTE", "1").strip().lower() not in (
        "0",
        "false",
        "off",
        "no",
    )

    # 路径
    base_dir: Path = BASE_DIR
    output_dir: Path = field(
        default_factory=lambda: _path_from_env("APP_AGENT_OUTPUT_DIR", BASE_DIR / "outputs")
    )
    data_dir: Path = field(default_factory=lambda: BASE_DIR / "data")
    cache_dir: Path = field(
        default_factory=lambda: _path_from_env("APP_AGENT_CACHE_DIR", BASE_DIR / ".cache")
    )
    # 行业数据（可被 data 目录覆盖）
    styles: dict[str, Any] = field(default_factory=dict)
    provinces: dict[str, Any] = field(default_factory=dict)
    city_notes: dict[str, Any] = field(default_factory=dict)

    def __post_init__(self) -> None:
        self.output_dir.mkdir(parents=True, exist_ok=True)
        self.data_dir.mkdir(parents=True, exist_ok=True)
        self.cache_dir.mkdir(parents=True, exist_ok=True)
        object.__setattr__(self, "styles", _load_json(self.data_dir / "styles.json", {}))
        object.__setattr__(self, "provinces", _load_json(self.data_dir / "provinces.json", {}))
        object.__setattr__(self, "city_notes", _load_json(self.data_dir / "city_notes.json", {}))

    @property
    def has_llm(self) -> bool:
        return bool(self.deepseek_api_key and len(self.deepseek_api_key) >= 10)

    @property
    def has_amap(self) -> bool:
        return bool(self.amap_key and len(self.amap_key) >= 10)

    @property
    def has_train_api(self) -> bool:
        return bool(self.jisu_train_appcode and len(self.jisu_train_appcode) >= 10)

    @property
    def has_web_search(self) -> bool:
        return bool(self.tavily_key and self.tavily_key.startswith("tvly-"))


settings = Settings()

# 大交通/住宿等估算口径（集中管理，便于调参）
ESTIMATE = {
    "flight_speed_kmh": 720,
    "flight_fixed_min": 210,          # 值机+安检+取行李+往返机场
    "flight_price_base": 380,         # 基建燃油等固定部分（单程/人）
    "flight_price_per_km": 0.62,
    "rail_speed_kmh": 220,
    "rail_fixed_min": 35,
    "rail_price_per_km": 0.42,
    "drive_speed_kmh": 75,
    "city_drive_speed_kmh": 24,
    "taxi_start_yuan": 10.0,
    "taxi_per_km": 2.6,
    "hotel_room_people": 2,
    "meal_default": {"午餐": 55, "晚餐": 75, "早餐": 25},
}
