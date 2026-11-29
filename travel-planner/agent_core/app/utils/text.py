"""通用小工具：JSON 容错解析、文本处理。"""

from __future__ import annotations

import json
import re
from typing import Any


def extract_json(text: str) -> Any:
    """从模型输出中提取 JSON：兼容 ```json 包裹、前后废话、单引号等常见问题。"""
    if not text:
        raise ValueError("空文本，无法解析 JSON")
    text = text.strip()
    # 去掉代码块围栏
    fence = re.search(r"```(?:json)?\s*(.*?)```", text, flags=re.S | re.I)
    if fence:
        text = fence.group(1).strip()

    # 直接尝试
    try:
        return json.loads(text)
    except Exception:
        pass

    # 截取第一个 { 或 [ 到最后一个 } 或 ]
    start_brace = text.find("{")
    start_bracket = text.find("[")
    starts = [i for i in (start_brace, start_bracket) if i >= 0]
    if starts:
        start = min(starts)
        end_brace = text.rfind("}")
        end_bracket = text.rfind("]")
        end = max(end_brace, end_bracket)
        if end > start:
            chunk = text[start : end + 1]
            for candidate in (chunk, _repair(chunk)):
                try:
                    return json.loads(candidate)
                except Exception:
                    continue
    raise ValueError(f"无法解析 JSON：{text[:200]}")


def _repair(chunk: str) -> str:
    """轻量修复：中文引号、单引号、尾随逗号。"""
    chunk = chunk.replace("“", '"').replace("”", '"').replace("‘", "'").replace("’", "'")
    chunk = re.sub(r",\s*([}\]])", r"\1", chunk)
    return chunk


def short_city(name: str) -> str:
    """显示用短城市名：大理白族自治州 → 大理，丽江市 → 丽江。"""
    text = str(name or "")
    for suffix in (
        "白族自治州", "彝族自治州", "傣族自治州", "藏族自治州", "回族自治州",
        "蒙古族藏族自治州", "哈尼族彝族自治州", "壮族苗族自治州", "自治州",
        "地区", "特别行政区", "市",
    ):
        text = text.replace(suffix, "")
    return text.strip()


def strip_markdown(text: str) -> str:
    """把 Markdown 转成适合微信发送的纯文本。"""
    lines_out: list[str] = []
    for raw in text.splitlines():
        line = raw.rstrip()
        if not line.strip():
            lines_out.append("")
            continue
        if line.startswith("# "):
            lines_out.append(line[2:].strip())
        elif line.startswith("## "):
            lines_out.append("")
            lines_out.append(f"【{line[3:].strip()}】")
        elif line.startswith("### "):
            lines_out.append(f"— {line[4:].strip()} —")
        elif line.startswith("> "):
            lines_out.append(line[2:].strip())
        elif line.startswith("- "):
            body = line[2:].strip()
            if body.startswith("[ ]"):
                body = "☐ " + body[3:].strip()
            lines_out.append(f"· {body}")
        elif line.startswith("|"):
            cells = [c.strip() for c in line.strip("|").split("|")]
            if all(re.fullmatch(r":?-{2,}:?", c) for c in cells if c):
                continue
            lines_out.append("  ".join(cells))
        else:
            lines_out.append(line)
    text = re.sub(r"\*\*(.+?)\*\*", r"\1", "\n".join(lines_out))
    text = re.sub(r"`([^`]+)`", r"\1", text)
    return text.strip()
