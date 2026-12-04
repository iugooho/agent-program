"""把一次规划用到的 POI 回传给后端知识图谱，用于前端的"节点发光"。

为什么只回传节点、不回传边：agent 手里只有 POI id（{@code poi:B0FFFZH0RQ}），
边上没有业务键；哪两条边算"这次用到了"，得看节点之间在库里连没连，
这件事后端一条 SQL 就能算，agent 自己拼反而容易和后端对不上。
"""

from __future__ import annotations

import logging
import threading
from typing import Any

import requests

from app.config import settings

log = logging.getLogger(__name__)


def collect_node_keys(itinerary: dict[str, Any]) -> list[str]:
    """从成稿里收集所有带 poi_id 的段，转成图谱节点键。"""
    keys: list[str] = []
    for day in itinerary.get("days") or []:
        if not isinstance(day, dict):
            continue
        for seg in day.get("segments") or []:
            if not isinstance(seg, dict):
                continue
            pid = str(seg.get("poi_id") or "").strip()
            if pid:
                keys.append(f"poi:{pid}")
    # 保序去重：前端按到达顺序做点亮动画
    return list(dict.fromkeys(keys))


def report_hits(run_id: str, itinerary: dict[str, Any], agent: str = "planner") -> None:
    """异步回传，失败只记 debug 日志：知识图谱挂了不能让出稿失败。"""
    if not settings.kg_report_enabled or not run_id:
        return
    keys = collect_node_keys(itinerary)
    if not keys:
        return
    threading.Thread(
        target=_post,
        args=(run_id, agent, keys),
        name=f"kg-hit-{run_id}",
        daemon=True,
    ).start()


def _post(run_id: str, agent: str, keys: list[str]) -> None:
    url = f"{settings.backend_base_url.rstrip('/')}/internal/v1/knowledge/hits"
    try:
        resp = requests.post(
            url,
            json={"runId": run_id, "agent": agent, "nodeKeys": keys, "edgeKeys": []},
            headers={"X-Internal-Token": settings.agent_internal_token},
            timeout=3,
        )
        if resp.status_code >= 400:
            log.debug("kg hit report %s -> %s", run_id, resp.status_code)
    except requests.RequestException as exc:
        log.debug("kg hit report skipped: %s", exc)
