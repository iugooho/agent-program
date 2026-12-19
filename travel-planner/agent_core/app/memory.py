"""跨行程长期记忆：把"这位用户一贯怎么玩"记住，下次不必再说。

存什么：只存**稳定的、跨行程可复用的**事实——忌口、禁忌、出行类型、节奏偏好、
住宿偏好、兴趣、消费习惯。不存这一次的目的地、日期、预算数字（那是一次性输入）。

怎么用：只在用户**这一轮没说**的时候补。他说"这次随便吃"，上次记的"不吃辣"
仍然成立，所以要追加；他说"这次要特种兵"，就盖掉上次的"轻松"。合并后写进
requirements，planner 与 adjust 都从 requirements 读，天然生效。

为什么先不做向量检索：记忆条目少（一个人几十条）、种类固定、查询条件就是
"这个用户 + 这个维度"，精确匹配比向量召回更准也更好解释。记录统一落 MySQL
的 tripstar_agent schema，库不可用时才退回进程内存。
"""

from __future__ import annotations

import json
import logging
import re
from typing import Any, Iterable

from app.mysql import execute, get_pool

log = logging.getLogger(__name__)

SCHEMA = """
CREATE TABLE IF NOT EXISTS user_memory (
    user_id     VARCHAR(191) NOT NULL,
    kind        VARCHAR(64) NOT NULL,
    value       VARCHAR(255) NOT NULL,
    weight      INTEGER NOT NULL DEFAULT 1,
    source_thread VARCHAR(191) DEFAULT '',
    updated_at  DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (user_id, kind, value),
    KEY idx_user_memory_user (user_id, kind)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
"""

# 只有这些维度值得跨行程记住
KINDS = ("dietary", "taboo", "interest", "pace", "travel_type", "hotel", "budget_habit")

_MEM: dict[str, dict[tuple[str, str], dict[str, Any]]] = {}

# 本轮是否"说过了"的判定词。说了就以本轮为准，不拿旧记忆去盖
_STATED = {
    "dietary": re.compile(r"吃|辣|素|清真|忌口|过敏|忌|饮食|餐"),
    "pace": re.compile(r"轻松|不累|慢|悠闲|紧凑|特种兵|赶|打卡多|躺平|松弛"),
    "travel_type": re.compile(r"亲子|带娃|孩子|情侣|蜜月|父母|全家|家庭|独自|一个?人"),
    "hotel": re.compile(r"住|酒店|民宿|客栈|房型|早餐|近地铁|景区附近"),
    "interest": re.compile(r"喜欢|想看|兴趣|博物馆|古镇|自然|拍照|摄影|徒步|美食|夜生活"),
}


def init() -> None:
    pool = get_pool()
    if pool is None:
        log.warning("未配置业务库：用户记忆只存内存，重启后清空")
        return
    with pool.connection() as conn:
        with conn.cursor() as cur:
            cur.execute(SCHEMA.strip().rstrip(";"))


def backend() -> str:
    get_pool()
    return "mysql"


def health() -> dict[str, Any]:
    return {"backend": backend(), "users_cached": len(_MEM)}


def save(user_id: str, kind: str, value: str, thread_id: str = "", weight: int = 1) -> None:
    """写入一条记忆；同一 (user, kind, value) 只累加权重，不重复插。"""
    user_id, kind, value = (user_id or "").strip(), (kind or "").strip(), (value or "").strip()
    if not user_id or kind not in KINDS or not value:
        return
    bucket = _MEM.setdefault(user_id, {})
    key = (kind, value)
    bucket[key] = {
        "kind": kind,
        "value": value,
        "weight": int(bucket.get(key, {}).get("weight", 0)) + max(1, weight),
        "source_thread": thread_id,
    }
    pool = get_pool()
    if pool is None:
        return
    try:
        with pool.connection() as conn:
            with conn.cursor() as cur:
                cur.execute(
                    """INSERT INTO user_memory (user_id, kind, value, weight, source_thread)
                       VALUES (%s, %s, %s, %s, %s)
                       AS new
                       ON DUPLICATE KEY UPDATE
                         weight = user_memory.weight + new.weight,
                         source_thread = new.source_thread,
                         updated_at = CURRENT_TIMESTAMP(6)""",
                    (user_id, kind, value, max(1, weight), thread_id),
                )
    except Exception as exc:  # noqa: BLE001 - 记忆写失败不影响本次行程
        log.error("写入用户记忆失败：%s", exc)


def load(user_id: str, limit: int = 40) -> list[dict[str, Any]]:
    """取这位用户的记忆，按权重降序。"""
    user_id = (user_id or "").strip()
    if not user_id:
        return []
    rows: list[tuple] | None = None
    try:
        rows = execute(
            """SELECT kind, value, weight FROM user_memory
               WHERE user_id=%s ORDER BY weight DESC, updated_at DESC LIMIT %s""",
            (user_id, limit),
        )
    except Exception as exc:  # noqa: BLE001
        log.warning("读取用户记忆失败：%s", exc)
    if rows:
        return [{"kind": r[0], "value": r[1], "weight": int(r[2])} for r in rows]
    items = list((_MEM.get(user_id) or {}).values())
    items.sort(key=lambda x: int(x.get("weight") or 0), reverse=True)
    return [{"kind": i["kind"], "value": i["value"], "weight": i["weight"]} for i in items[:limit]]


def forget(user_id: str, kind: str | None = None, value: str | None = None) -> int:
    """删除记忆；只给 user_id 就是全清。返回删除条数（内存口径）。"""
    user_id = (user_id or "").strip()
    if not user_id:
        return 0
    bucket = _MEM.get(user_id) or {}
    removed = 0
    for key in list(bucket):
        if kind and key[0] != kind:
            continue
        if value and key[1] != value:
            continue
        bucket.pop(key, None)
        removed += 1
    pool = get_pool()
    if pool is None:
        return removed
    try:
        with pool.connection() as conn:
            with conn.cursor() as cur:
                sql = "DELETE FROM user_memory WHERE user_id=%s"
                params: list[Any] = [user_id]
                if kind:
                    sql += " AND kind=%s"
                    params.append(kind)
                if value:
                    sql += " AND value=%s"
                    params.append(value)
                cur.execute(sql, tuple(params))
                removed = max(removed, cur.rowcount or 0)
    except Exception as exc:  # noqa: BLE001
        log.error("删除用户记忆失败：%s", exc)
    return removed


def learn(user_id: str, thread_id: str, requirements: dict[str, Any]) -> list[str]:
    """从一份已定的需求里提炼可复用偏好（纯规则，不调模型，结果可预期）。

    只在 finalize 之后调用：这时需求已经稳定，不会再被追问覆盖。
    """
    if not user_id:
        return []
    learned: list[str] = []
    for item in requirements.get("dietary") or []:
        save(user_id, "dietary", str(item), thread_id)
        learned.append(f"忌口：{item}")
    for item in requirements.get("taboos") or []:
        save(user_id, "taboo", str(item), thread_id)
        learned.append(f"禁忌：{item}")
    for item in requirements.get("interests") or []:
        save(user_id, "interest", str(item), thread_id)
        learned.append(f"兴趣：{item}")
    pace = str(requirements.get("pace") or "")
    if pace in ("轻松", "紧凑"):
        save(user_id, "pace", pace, thread_id)
        learned.append(f"节奏：{pace}")
    travel_type = str(requirements.get("travel_type") or "")
    if travel_type and travel_type not in ("自由行", ""):
        save(user_id, "travel_type", travel_type, thread_id)
        learned.append(f"出行类型：{travel_type}")
    hotel = str(requirements.get("hotel_preference") or "").strip()
    # 默认值"交通便利、性价比"不是用户偏好，别当成记忆
    if hotel and hotel != "交通便利、性价比":
        save(user_id, "hotel", hotel, thread_id)
        learned.append(f"住宿：{hotel}")
    try:
        budget = float(requirements.get("budget") or 0)
        people = max(1, int(requirements.get("people") or 1))
        days = max(1, int(requirements.get("days") or 1))
    except (TypeError, ValueError):
        budget = people = days = 0
    if budget > 0:
        per_day = round(budget / people / days / 100) * 100
        save(user_id, "budget_habit", f"人均每天约 {int(per_day)} 元", thread_id)
        learned.append(f"消费：人均每天约 {int(per_day)} 元")
    return learned


def _stated(query: str, kind: str) -> bool:
    pattern = _STATED.get(kind)
    return bool(pattern and pattern.search(query or ""))


def merge(
    requirements: dict[str, Any], memories: Iterable[dict[str, Any]], query: str = ""
) -> tuple[dict[str, Any], list[str]]:
    """把记忆并进需求，返回 (新需求, 用到了哪些记忆)。

    规则只有一条：**这一轮说过的维度不拿旧记忆去覆盖**；没说过的才补。
    忌口/禁忌是"追加"语义——新旧可以同时成立，去重后合并。
    """
    req = dict(requirements or {})
    used: list[str] = []
    for item in memories:
        kind = str(item.get("kind") or "")
        value = str(item.get("value") or "").strip()
        if not value:
            continue
        if kind in ("dietary", "taboo"):
            field = "dietary" if kind == "dietary" else "taboos"
            current = [str(x) for x in (req.get(field) or [])]
            if value not in current:
                current.append(value)
                req[field] = current
                used.append(f"{'忌口' if kind == 'dietary' else '禁忌'}沿用「{value}」")
        elif kind == "pace":
            if not _stated(query, "pace") and str(req.get("pace") or "适中") == "适中":
                req["pace"] = value
                used.append(f"节奏沿用「{value}」")
        elif kind == "travel_type":
            if not _stated(query, "travel_type") and str(req.get("travel_type") or "自由行") == "自由行":
                req["travel_type"] = value
                used.append(f"出行类型沿用「{value}」")
        elif kind == "hotel":
            if not _stated(query, "hotel") and str(req.get("hotel_preference") or "") in (
                "",
                "交通便利、性价比",
            ):
                req["hotel_preference"] = value
                used.append(f"住宿偏好沿用「{value}」")
        elif kind == "interest":
            current = [str(x) for x in (req.get("interests") or [])]
            if value not in current and len(current) < 6:
                current.append(value)
                req["interests"] = current
                used.append(f"兴趣积累「{value}」")
        elif kind == "budget_habit":
            # 只作为参考写进 notes，不参与预算计算：这趟给多少钱是这趟的事
            notes = str(req.get("notes") or "")
            hint = f"历史消费水平：{value}"
            if hint not in notes:
                req["notes"] = (notes + "；" + hint).strip("；")
                used.append(hint)
    return req, used


def render(memories: Iterable[dict[str, Any]]) -> str:
    """给 prompt 用的一句话画像；没有记忆就返回空串。"""
    items = [m for m in memories if m.get("value")]
    if not items:
        return ""
    grouped: dict[str, list[str]] = {}
    label = {
        "dietary": "忌口",
        "taboo": "禁忌",
        "interest": "偏好",
        "pace": "节奏",
        "travel_type": "出行类型",
        "hotel": "住宿",
        "budget_habit": "消费习惯",
    }
    for item in items:
        grouped.setdefault(label.get(str(item["kind"]), "其他"), []).append(str(item["value"]))
    return "；".join(f"{k}：{'、'.join(dict.fromkeys(v))}" for k, v in grouped.items())


def dumps(memories: Iterable[dict[str, Any]]) -> str:
    return json.dumps(list(memories), ensure_ascii=False)
