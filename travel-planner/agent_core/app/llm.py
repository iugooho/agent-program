"""DeepSeek 大模型封装：文本生成与 JSON 结构化输出。"""

from __future__ import annotations

import json
import time
from typing import Any

from langchain_core.messages import HumanMessage, SystemMessage
from langchain_openai import ChatOpenAI

from app import agent_logs
from app.config import settings
from app.utils.text import extract_json


class LLMError(RuntimeError):
    """大模型调用失败。"""


_llm_cache: dict[tuple[float, int], ChatOpenAI] = {}


def get_llm(temperature: float = 0.3, max_tokens: int = 4096) -> ChatOpenAI:
    if not settings.has_llm:
        raise LLMError("未配置 DEEPSEEK_API_KEY，请在 .env 中填写后重试")
    key = (round(temperature, 2), max_tokens)
    if key not in _llm_cache:
        _llm_cache[key] = ChatOpenAI(
            model=settings.deepseek_model,
            api_key=settings.deepseek_api_key,
            base_url=settings.deepseek_base_url,
            temperature=temperature,
            max_tokens=max_tokens,
            timeout=settings.request_timeout,
            # 重试只在这一层做：SDK 自己再重试 2 次，叠上下面 3 次尝试就是最多 9 次请求，
            # 余额不足/鉴权失败时会把一次失败放大成十几秒的等待。
            max_retries=0,
        )
    return _llm_cache[key]


# 这些状态码重试没有意义：余额不足、鉴权失败、参数错，重试只烧时间和配额。
_NO_RETRY_STATUS = {400, 401, 402, 403, 404, 422}
_NO_RETRY_HINTS = (
    "insufficient balance",
    "invalid_api_key",
    "incorrect api key",
    "authentication",
    "no credit",
)


def _status_of(exc: Exception) -> int | None:
    """从 SDK 异常里挖 HTTP 状态码，拿不到就返回 None（按可重试处理）。"""
    for holder in (exc, getattr(exc, "response", None), getattr(exc, "body", None)):
        code = getattr(holder, "status_code", None)
        if isinstance(code, int):
            return code
    return None


def retryable(exc: Exception) -> bool:
    """判断这次失败值不值得再试一次。

    真实事故：DeepSeek 余额耗尽（402）时，旧实现每个节点都要撞 9 次请求 + 退避，
    一次规划从 40s 拖到 86s，而且最终仍然是降级结果——重试纯属给自己加延迟。
    """
    code = _status_of(exc)
    if code in _NO_RETRY_STATUS:
        return False
    text = str(exc).lower()
    if any(hint in text for hint in _NO_RETRY_HINTS):
        return False
    if isinstance(exc, LLMError) and "返回空内容" in str(exc):
        # 空内容多半是偶发截断，值得再要一次
        return True
    return True


def _content_to_text(content: Any) -> str:
    if isinstance(content, str):
        return content
    if isinstance(content, list):
        parts: list[str] = []
        for block in content:
            if isinstance(block, dict):
                parts.append(str(block.get("text") or block.get("content") or ""))
            else:
                parts.append(str(block))
        return "".join(parts)
    return str(content or "")


def chat_text(
    system: str,
    user: str,
    temperature: float = 0.4,
    max_tokens: int = 4096,
) -> str:
    llm = get_llm(temperature=temperature, max_tokens=max_tokens)
    last_error: Exception | None = None
    for attempt in range(3):
        started = time.perf_counter()
        status, reason, text = "ok", "", ""
        try:
            resp = llm.invoke([SystemMessage(content=system), HumanMessage(content=user)])
            text = _content_to_text(resp.content).strip()
            if not text:
                status, reason = "empty", "大模型返回空内容"
        except Exception as exc:  # noqa: BLE001
            last_error = exc
            # 不可重试的失败立刻抛出：调用方本来就有一条"降级到规则"的路，
            # 让它早点走，比在这里陪着退避更快也更诚实。
            if not retryable(exc):
                agent_logs.llm_call(
                    model=settings.deepseek_model, temperature=temperature, max_tokens=max_tokens,
                    system=system, prompt=user, attempt=attempt + 1,
                    status="no_retry", ms=agent_logs.now_ms(started), reason=str(exc),
                )
                agent_logs.llm_failed(node="", attempts=attempt + 1, reason=str(exc), retryable=False)
                raise LLMError(f"大模型调用失败（不可重试）：{exc}") from exc
            status, reason = "retry", str(exc)
            agent_logs.llm_call(
                model=settings.deepseek_model, temperature=temperature, max_tokens=max_tokens,
                system=system, prompt=user, attempt=attempt + 1,
                status=status, ms=agent_logs.now_ms(started), reason=reason,
            )
            if attempt < 2:
                time.sleep(1.5 * (attempt + 1) + 1)
            continue

        agent_logs.llm_call(
            model=settings.deepseek_model, temperature=temperature, max_tokens=max_tokens,
            system=system, prompt=user, attempt=attempt + 1,
            status=status, ms=agent_logs.now_ms(started), reason=reason,
        )
        if status == "ok":
            return text
        # 空内容多半是偶发截断，值得再要一次
        last_error = LLMError(reason)
        if attempt < 2:
            time.sleep(1.5 * (attempt + 1) + 1)
    agent_logs.llm_failed(node="", attempts=3, reason=str(last_error), retryable=True)
    raise LLMError(f"大模型调用失败（已重试 3 次）：{last_error}") from last_error


def chat_json(
    system: str,
    user: str,
    temperature: float = 0.2,
    max_tokens: int = 4096,
    retries: int = 1,
) -> dict[str, Any]:
    """要求模型输出 JSON，并做一次修复重试。"""
    last_error: Exception | None = None
    for attempt in range(retries + 1):
        prompt = user if attempt == 0 else (
            user + "\n\n注意：上一次输出不是合法 JSON，请只输出一个完整的 JSON 对象，不要任何解释或 Markdown 围栏。"
        )
        text = chat_text(system, prompt, temperature=temperature, max_tokens=max_tokens)
        try:
            data = extract_json(text)
            if isinstance(data, dict):
                return data
            if isinstance(data, list):
                return {"items": data}
            raise ValueError("JSON 顶层不是对象或数组")
        except Exception as exc:  # noqa: BLE001
            last_error = exc
            continue
    raise LLMError(f"JSON 解析失败：{last_error}")


def json_dumps(data: Any) -> str:
    return json.dumps(data, ensure_ascii=False, separators=(",", ":"))
