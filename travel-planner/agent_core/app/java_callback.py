"""成稿主动推给 Java：把"这次的行程"落进业务库。

为什么 agent 要主动推：Java 侧在 `run.end` 事件里已经会自己拉一次成稿，但那条路
依赖"收尾那一刻 Java 正挂着这条 run 的事件流"。Java 重启、事件流断开、或者用户在另一台
机器上触发，收尾事件就没人接，成稿还是只活在 agent 内存里——重启即消失。

所以收尾时再推一次，两条路互为兜底：
- 事件流路径：快，user 还在看页面时也能立刻落库
- 这条路径：稳，只要 agent 自己活着就一定发得出去

几条刻意的取舍：
- **只在 completed 时推**：追问、失败、取消都没有成稿，推上去只会写出一堆空版本。
- **失败只记日志**：推送挂掉不能把已经跑完的一轮判死，用户该看到行程。
- **按 run_id 幂等**：Java 侧 `itinerary_runs.run_id` 是主键，重复推送不会写两版。
  改稿（rework）不走这里，它由 Java 在改稿接口的成功路径上自己落库。
"""

from __future__ import annotations

import logging
import threading
import time
from typing import Any
from urllib.parse import quote

import requests

from app.config import settings

log = logging.getLogger(__name__)

# 第一次之外再试一次：Java 侧刚重启时会有几秒连不上，重试一次能救回大半
_MAX_ATTEMPTS = 2

# 两次尝试之间的等待，短于 Java 的启动窗口，又不至于拖住守护线程太久
_RETRY_DELAY_SECONDS = 0.5

# 单次请求超时：成稿可能几十 KB，但内网直连，5 秒足够
_TIMEOUT_SECONDS = 5


def notify_completion(
    run_id: str,
    trip_id: str,
    status: str,
    itinerary: dict[str, Any] | None,
    error: str = "",
) -> None:
    """收尾后异步推送成稿；不满足条件时直接返回。

    @param run_id: run 标识
    @param trip_id: 行程标识，Java 侧据此找到会话与用户
    @param status: run 终态
    @param itinerary: 成稿，snake_case，原样透传
    @param error: 失败原因，正常完成时为空
    """
    if not settings.itinerary_callback_enabled:
        return
    if status != "completed" or not run_id or not itinerary:
        return
    threading.Thread(
        target=_post,
        args=(run_id, trip_id, status, itinerary, error),
        name=f"itinerary-callback-{run_id}",
        daemon=True,
    ).start()


def _post(
    run_id: str,
    trip_id: str,
    status: str,
    itinerary: dict[str, Any],
    error: str,
) -> None:
    """真正发请求的线程体。4xx 不重试：报文错了再来一次也一样。"""
    url = (
        f"{settings.backend_base_url.rstrip('/')}"
        f"/internal/v1/agent/runs/{quote(run_id, safe='')}/complete"
    )
    payload = {
        "run_id": run_id,
        "trip_id": trip_id,
        # error_code 走的是 Integer 契约，成稿这条路径没有业务码，显式给 null
        "status": status,
        "itinerary": itinerary,
        "error": error or "",
        "error_code": None,
    }
    headers = {"X-Internal-Token": settings.agent_internal_token}

    for attempt in range(1, _MAX_ATTEMPTS + 1):
        try:
            resp = requests.post(url, json=payload, headers=headers, timeout=_TIMEOUT_SECONDS)
            if resp.status_code < 400:
                log.info("成稿回调成功 run=%s status=%s", run_id, resp.status_code)
                return
            if resp.status_code < 500:
                log.warning(
                    "成稿回调被拒绝，不重试 run=%s -> %s %s",
                    run_id, resp.status_code, str(resp.text)[:200],
                )
                return
            log.warning("成稿回调服务端错误 run=%s -> %s（第 %s 次）", run_id, resp.status_code, attempt)
        except requests.RequestException as exc:
            log.warning("成稿回调网络失败 run=%s（第 %s 次）：%s", run_id, attempt, exc)
        if attempt < _MAX_ATTEMPTS:
            time.sleep(_RETRY_DELAY_SECONDS)
    log.error("成稿回调最终失败 run=%s，本次成稿只存在于 agent 内存", run_id)
