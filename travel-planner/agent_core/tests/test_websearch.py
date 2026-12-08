"""联网检索链路的单元测试：配置判定、缓存、降级、工具包装。

不打真实接口（会烧配额、也不稳定）。真接口只做人工冒烟，
这里用 monkeypatch 把 httpx.post 换掉。
"""

from __future__ import annotations

import dataclasses
import json

import pytest

from app.tools import websearch


def _with_key(key: str):
    """Settings 是 frozen dataclass：用 replace 造一份隔离配置，不动全局单例。"""
    return dataclasses.replace(websearch.settings, tavily_key=key)


@pytest.fixture(autouse=True)
def _clean():
    websearch.clear_cache()
    yield
    websearch.clear_cache()


class _Resp:
    def __init__(self, status: int, payload: dict):
        self.status_code = status
        self._payload = payload
        self.text = json.dumps(payload, ensure_ascii=False)[:500]

    def json(self) -> dict:
        return self._payload


@pytest.fixture
def hit(monkeypatch):
    calls = []

    def fake_post(url, headers=None, json=None, timeout=None):
        calls.append({"url": url, "headers": headers, "body": json})
        return _Resp(
            200,
            {
                "query": json.get("query"),
                "results": [
                    {
                        "title": "浅草寺 开放时间",
                        "url": "https://example.com/sensoji",
                        "content": "开放时间为 6:00-17:00（10 月至 3 月为 6:30-17:00）。",
                        "score": 0.92,
                        "published_date": "2026-11-02",
                    },
                    {"title": "", "url": "https://example.com/should-drop", "content": "无标题应丢弃"},
                ],
            },
        )

    monkeypatch.setattr(websearch.httpx, "post", fake_post)
    monkeypatch.setattr(websearch, "settings", _with_key("tvly-test-key"))
    return calls


def test_unavailable_without_key(monkeypatch):
    monkeypatch.setattr(websearch, "settings", _with_key(""))
    assert websearch.available() is False
    assert websearch.search("浅草寺 开放时间") is None


def test_available_requires_tvly_prefix(monkeypatch):
    monkeypatch.setattr(websearch, "settings", _with_key("sk-not-a-tavily-key"))
    assert websearch.available() is False


def test_search_normalizes_and_drops_broken_rows(hit):
    out = websearch.search("  浅草寺   开放时间  ", max_results=3)
    assert out is not None
    assert out["cached"] is False
    # 空白被压平，标题/链接/snippet 都有
    assert out["query"] == "浅草寺 开放时间"
    assert len(out["results"]) == 1
    row = out["results"][0]
    assert row["url"].startswith("https://")
    assert row["published"] == "2026-11-02"
    body = hit[0]["body"]
    assert body["max_results"] == 3
    assert body["include_answer"] is False
    assert hit[0]["headers"]["Authorization"].startswith("Bearer ")


def test_cache_serves_second_call(hit):
    first = websearch.search("浅草寺 开放时间")
    second = websearch.search("浅草寺 开放时间")
    assert first is not None and second is not None
    assert second["cached"] is True
    assert len(hit) == 1  # 只打了一次接口


def test_days_only_sent_when_positive(hit):
    websearch.search("日本 免签政策", days=0)
    assert "days" not in hit[0]["body"]
    websearch.search("日本 免签政策", days=30)
    assert hit[1]["body"]["days"] == 30


def test_http_error_returns_none(monkeypatch):
    monkeypatch.setattr(websearch, "settings", _with_key("tvly-test-key"))
    monkeypatch.setattr(
        websearch.httpx, "post", lambda *a, **kw: _Resp(429, {"detail": "rate limited"})
    )
    assert websearch.search("浅草寺 开放时间") is None


def test_exception_returns_none(monkeypatch):
    monkeypatch.setattr(websearch, "settings", _with_key("tvly-test-key"))

    def boom(*a, **kw):
        raise RuntimeError("network down")

    monkeypatch.setattr(websearch.httpx, "post", boom)
    assert websearch.search("浅草寺 开放时间") is None


def test_tool_wrapper_flags_untrusted(hit):
    from app.tools.registry import web_search

    payload = json.loads(web_search.invoke({"query": "浅草寺 开放时间", "max_results": 3}))
    assert payload["available"] is True
    assert payload["untrusted"] is True
    assert payload["results"][0]["url"] == "https://example.com/sensoji"
    assert "链接" in payload["note"]


def test_tool_wrapper_degrades_without_key(monkeypatch):
    from app.tools.registry import web_search

    monkeypatch.setattr(websearch, "settings", _with_key(""))
    payload = json.loads(web_search.invoke({"query": "浅草寺 开放时间"}))
    assert payload["available"] is False
    assert "需核实" in payload["note"]


def test_fresh_trigger_words(monkeypatch):
    from app.agents import qa_agent

    # 没配 key 时即便命中关键词也不该去查（降到普通问答）
    monkeypatch.setattr(qa_agent, "settings", dataclasses.replace(qa_agent.settings, tavily_key=""))
    assert qa_agent._wants_fresh("浅草寺几点开门") is False

    monkeypatch.setattr(
        qa_agent, "settings", dataclasses.replace(qa_agent.settings, tavily_key="tvly-test-key")
    )
    assert qa_agent._wants_fresh("浅草寺几点开门，要预约吗") is True
    assert qa_agent._wants_fresh("日本现在免签吗") is True
    assert qa_agent._wants_fresh("成都火锅哪家好吃") is False
    assert qa_agent._wants_fresh("武侯祠有什么故事") is False
