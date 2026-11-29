"""DeepSeek 大模型封装：文本生成与 JSON 结构化输出。"""

from __future__ import annotations

import json
import time
from typing import Any

from langchain_core.messages import HumanMessage, SystemMessage
from langchain_openai import ChatOpenAI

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
            max_retries=2,
        )
    return _llm_cache[key]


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
        try:
            resp = llm.invoke([SystemMessage(content=system), HumanMessage(content=user)])
            text = _content_to_text(resp.content).strip()
            if not text:
                raise LLMError("大模型返回空内容")
            return text
        except Exception as exc:  # noqa: BLE001
            last_error = exc
            if attempt < 2:
                time.sleep(1.5 * (attempt + 1) + 1)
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
