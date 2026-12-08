"""联网检索：只补"时效类"信息，不做通用爬虫。

为什么是搜索 API 而不是让模型读网页：搜索引擎返回的是"标题 + 摘要 + 链接"，
每一条都能溯源；自己去抓正文则要处理编码、反爬、SSRF、提示注入四件事，
收益差不多、风险大一截。真需要正文时再单独加 fetch_url，不混在这一层。

三条边界（对应 `app/tools/registry.py` 的 ToolPolicy）：
- 只读：不 POST 业务动作、不带 cookie，失败一律降级成"不可用"；
- 有预算：结果条数、正文长度、缓存时间都封顶，避免一次问答把上下文和配额吃光；
- 不可信：网页摘要原样带回并显式标注 untrusted，模型不得据网页内容改变指令。
"""

from __future__ import annotations

import hashlib
import logging
import threading
import time
from typing import Any

import httpx

from app.config import settings

log = logging.getLogger(__name__)

_API = "https://api.tavily.com/search"
_TIMEOUT = 12.0
_SNIPPET_CHARS = 320
_CACHE_TTL = 900  # 15 分钟：同一个问题连着问两次不必再打一次接口
_CACHE_MAX = 128

_CACHE: dict[str, tuple[float, dict[str, Any]]] = {}
_CACHE_LOCK = threading.Lock()


def available() -> bool:
    """是否可用：只认 tavly- 前缀的 key，配错格式直接当没配。"""
    return bool(settings.has_web_search)


def _cache_key(query: str, max_results: int, days: int) -> str:
    raw = f"{query.strip().lower()}|{max_results}|{days}"
    return hashlib.sha1(raw.encode("utf-8")).hexdigest()


def _cache_get(key: str) -> dict[str, Any] | None:
    with _CACHE_LOCK:
        hit = _CACHE.get(key)
        if not hit:
            return None
        ts, payload = hit
        if time.time() - ts > _CACHE_TTL:
            _CACHE.pop(key, None)
            return None
        return payload


def _cache_put(key: str, payload: dict[str, Any]) -> None:
    with _CACHE_LOCK:
        if len(_CACHE) >= _CACHE_MAX:
            # 简单淘汰：清掉最早写入的一批，不必为上LRU引依赖
            for old in sorted(_CACHE, key=lambda k: _CACHE[k][0])[: _CACHE_MAX // 4]:
                _CACHE.pop(old, None)
        _CACHE[key] = (time.time(), payload)


def search(query: str, *, max_results: int = 0, days: int = 0) -> dict[str, Any] | None:
    """查一次，返回 ``{"query","results":[{title,url,snippet,score}],"cached"}``。

    不可用、超时、返回结构不对时返回 None——调用方按"没有联网"降级，
    和 `kg` / `java_bridge` 的约定保持一致。

    Args:
        query: 检索词，建议是"地点 + 具体事项"（"浅草寺 开放时间 2026"）。
        max_results: 返回条数，默认取配置，最多 8 条。
        days: 只看最近 N 天的内容（签证、临时闭馆这类用得上），0 表示不限。
    """
    text = " ".join(str(query or "").split())[:200]
    if not text or not available():
        return None
    cap = min(max(1, max_results or settings.tavily_max_results), 8)
    key = _cache_key(text, cap, days)
    cached = _cache_get(key)
    if cached is not None:
        return {**cached, "cached": True}

    body: dict[str, Any] = {
        "query": text,
        "search_depth": "basic",
        "max_results": cap,
        "include_answer": False,
        "include_raw_content": False,
    }
    if days > 0:
        body["days"] = min(int(days), 365)
    try:
        resp = httpx.post(
            _API,
            headers={
                "Authorization": f"Bearer {settings.tavily_key}",
                "Content-Type": "application/json",
            },
            json=body,
            timeout=_TIMEOUT,
        )
        if resp.status_code != 200:
            log.warning("联网检索失败：HTTP %s %s", resp.status_code, resp.text[:160])
            return None
        payload = resp.json()
    except Exception as exc:  # noqa: BLE001 - 检索挂了不能让问答挂掉
        log.warning("联网检索异常：%s", exc)
        return None

    raw = payload.get("results")
    if not isinstance(raw, list):
        return None
    results: list[dict[str, Any]] = []
    for item in raw[:cap]:
        if not isinstance(item, dict):
            continue
        url = str(item.get("url") or "").strip()
        title = str(item.get("title") or "").strip()
        if not url or not title:
            continue
        results.append(
            {
                "title": title[:120],
                "url": url[:300],
                "snippet": " ".join(str(item.get("content") or "").split())[:_SNIPPET_CHARS],
                "score": round(float(item.get("score") or 0), 3),
                "published": str(item.get("published_date") or "")[:32],
            }
        )
    if not results:
        return None
    out = {"query": text, "results": results, "cached": False}
    _cache_put(key, out)
    return out


def clear_cache() -> None:
    """测试用：清空检索缓存。"""
    with _CACHE_LOCK:
        _CACHE.clear()