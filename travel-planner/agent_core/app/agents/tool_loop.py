"""工具调用循环（ReAct 式）：让智能体自己决定什么时候查路径、查几次。

背景：research / planner 走的是"Python 直接调函数"，可控但不会临场应变。
问答场景常见"从 A 到 B 怎么走、要多久、打车还是地铁"，先让模型选工具、
再拿真实数据作答，比单次生成更准。这一层只负责跑循环，不关心业务。

设计约束：
- 工具来自 app.tools.registry，执行统一走 execute_tool，工具内部已有缓存与异常兜底；
- 最多 max_rounds 轮，超限就要求模型基于已有结果直接作答，绝不死循环；
- 单轮内多个 tool_calls 并行执行；
- 任何异常都退化为"不带工具的单次生成"，问答不会因为工具挂了而失联。
"""

from __future__ import annotations

import json
import time
from typing import Any

from langchain_core.messages import AIMessage, HumanMessage, SystemMessage, ToolMessage

from app import trace_channel
from app.llm import LLMError, _content_to_text, chat_text, get_llm
from app.tools.registry import TOOL_MAP, TOOLS, ToolBudget, execute_tool

MAX_ROUNDS = 3


def _brief(value: Any, limit: int = 160) -> str:
    text = value if isinstance(value, str) else json.dumps(value, ensure_ascii=False, default=str)
    text = " ".join(text.split())
    return text if len(text) <= limit else text[:limit] + "…"


def run_tool_loop(
    system: str,
    user: str,
    tools: list[Any] | None = None,
    temperature: float = 0.3,
    max_tokens: int = 2000,
    max_rounds: int = MAX_ROUNDS,
    budget: ToolBudget | None = None,
) -> tuple[str, list[str], list[dict[str, Any]]]:
    """跑工具调用循环，返回（最终回答，执行轨迹，工具调用载荷）。

    第三项给上游节点带回去：engine 拿到节点 update 后统一发 tool.result 事件，
    这样工具轨迹和 agent 轨迹走同一条已验证的事件通道。
    `budget` 是硬护栏：模型反复换关键词重试时，到顶就只回"用已有数据作答"，
    不让一次问答打出几十个外部调用。
    """
    available = tools or TOOLS
    bindable = [t for t in available if t.name in TOOL_MAP]
    budget = budget or ToolBudget()
    trace: list[str] = []
    calls_trace: list[dict[str, Any]] = []
    if not bindable:
        return chat_text(system, user, temperature=temperature, max_tokens=max_tokens), trace, calls_trace

    llm = get_llm(temperature=temperature, max_tokens=max_tokens).bind_tools(bindable)
    messages: list[Any] = [SystemMessage(content=system), HumanMessage(content=user)]
    # 按工具名计轮次：调试台要能区分"同一个工具第几次调用"，否则时间线里全是 round=1
    tool_rounds: dict[str, int] = {}

    for round_no in range(max_rounds):
        response: AIMessage = llm.invoke(messages)
        calls = getattr(response, "tool_calls", None) or []
        if not calls:
            text = _content_to_text(response.content).strip()
            if text:
                return text, trace, calls_trace
            raise LLMError("大模型返回空内容")

        messages.append(response)
        for call in calls:
            name = str(call.get("name") or "")
            args = call.get("args") or {}
            tool_rounds[name] = tool_rounds.get(name, 0) + 1
            started = time.perf_counter()
            result = execute_tool(name, args, budget=budget)
            cost = time.perf_counter() - started
            trace.append(
                f"[tool] {name}({_brief(args, 90)}) → {_brief(result, 110)}"
            )
            # 工具级轨迹：Agent 级只说明"这一步做完了"，慢在哪、查了什么全在工具这一层
            calls_trace.append(
                trace_channel.tool_payload(name, args, result, tool_rounds[name], cost)
            )
            messages.append(
                ToolMessage(content=result, tool_call_id=str(call.get("id") or name))
            )
        if budget.exhausted():
            break

    # 收口：轮次或预算用尽时，把已拿到的结果交给一次性生成，禁止再调工具。
    # 两条收口原因要分开写进轨迹，否则事后分不清"是轮次到顶"还是"被预算拦住"。
    if budget.exhausted():
        trace.append(f"[tool] 调用预算用尽（{budget.used}/{budget.limit}），改为直接作答")
    else:
        trace.append(f"[tool] 工具轮次达上限 {max_rounds}，改为直接作答")
    summary = "\n".join(trace)
    return (
        chat_text(
            system,
            user + "\n\n【已通过工具取得的实时数据】\n" + summary + "\n\n请基于以上数据直接作答，不要再请求工具。",
            temperature=temperature,
            max_tokens=max_tokens,
        ),
        trace,
        calls_trace,
    )
