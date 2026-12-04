"""澄清节点：缺信息就原地挂起，补完接着跑，而不是"结束本轮、让前端重下一单"。

改之前的链路：intake 发现缺人数 → supervisor 直接 END → server 报 awaiting →
前端把答案拼成一句话再发一次 plan。后果是**整条流水线重跑**：intake 重新解析、
research 重新取数，用户感觉"我只是补了个人数，怎么又从零开始了"。

现在用 LangGraph 的 `interrupt()`：图执行到这里停下，状态存档在 checkpointer 里；
`Command(resume=answers)` 一调，节点从这一行继续往下走，直接回到 supervisor 去
research。代价是必须配 checkpointer（内存或 PG 都行），否则挂起状态无处可存。
"""

from __future__ import annotations

import re
from typing import Any

from langgraph.types import interrupt

# 追问两轮还问不全，就别再纠缠了：按默认值往下走，把缺什么写进假设里
MAX_CLARIFY_ROUNDS = 2

_FIELD_UNIT = {
    "people": ("人", r"[人位]"),
    "travelers": ("人", r"[人位]"),
    "人数": ("人", r"[人位]"),
    "days": ("天", r"天"),
    "天数": ("天", r"天"),
    "origin": ("出发", r"出发"),
    "出发地": ("出发", r"出发"),
    "budget": ("预算", r"预算"),
    "预算": ("预算", r"预算"),
}


def _with_unit(field: str, text: str) -> str:
    """追问卡回的是"2"，拼回句子必须带单位，否则 intake 认不出这是人数。"""
    unit = _FIELD_UNIT.get(field)
    if not unit:
        return text
    prefix, pattern = unit
    if re.search(pattern, text):
        return text
    if prefix == "出发":
        return f"从{text} 出发"
    return f"{prefix} {text}" if prefix == "预算" else f"{text} {prefix}"


def normalize_answers(answers: list[Any], questions: list[dict[str, Any]]) -> tuple[dict[str, str], str]:
    """把前端追问卡的回答整理成 {field: 值} 与一句可直接拼进需求的话。

    返回 (字段字典, 拼接句)。两条路径共用：原地恢复（interrupt）与旧的重跑路径。
    """
    fields: dict[str, str] = {}
    parts: list[str] = []
    for item in answers or []:
        if isinstance(item, dict):
            value = item.get("value") or item.get("answer")
            if not value:
                continue
            text = str(value).strip()
            field = str(item.get("field") or "")
            if field:
                fields[field] = text
            parts.append(_with_unit(field, text))
        elif item:
            parts.append(str(item))
    # 追问卡里空着的可选项：按默认值走，不再二次追问
    for question in questions or []:
        field = str(question.get("field") or "")
        if field in fields or not question.get("optional"):
            continue
        if field == "origin":
            from app.utils.location import current_city

            fields[field] = current_city()
            parts.append(f"从{current_city()} 出发")
        elif field == "budget":
            fields[field] = "不限"
            parts.append("预算不限")
    return fields, "；".join(p for p in parts if p).strip()


def run(state: dict[str, Any]) -> dict[str, Any]:
    """挂起等答案；恢复后把答案拼进 query 交给 intake 重新解析。"""
    missing = [str(x) for x in (state.get("missing_info") or [])]
    round_no = int(state.get("clarify_round") or 0) + 1
    answers = interrupt(
        {
            "missing": missing,
            "round": round_no,
            "query": str(state.get("query") or ""),
        }
    )
    if isinstance(answers, dict) and answers.get("answers"):
        # 评估/脚本直接给原始答案项，这里自己整理
        _, supplement = normalize_answers(list(answers["answers"]), [])
    elif isinstance(answers, dict) and "text" in answers:
        # 外壳已经把追问卡整理过了（补了单位与可选项默认值），直接用
        supplement = str(answers.get("text") or "")
    else:
        _, supplement = normalize_answers(answers if isinstance(answers, list) else [answers], [])
    base = str(state.get("query") or "")
    merged = f"{base}；{supplement}" if base and supplement else (supplement or base)
    return {
        "query": merged,
        # 清掉 requirements 让 supervisor 重新走 intake：这次它会带着补充信息解析
        "requirements": None,
        "missing_info": [],
        "clarify_round": round_no,
        "trace": [f"[clarify] 第 {round_no} 轮补充：{supplement or '（空）'}"],
    }
