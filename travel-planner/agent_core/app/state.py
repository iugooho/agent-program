"""LangGraph 全局状态定义。"""

from __future__ import annotations

import operator
from typing import Annotated, Any, TypedDict

from langgraph.graph.message import add_messages


class TripState(TypedDict, total=False):
    # 对话
    messages: Annotated[list[Any], add_messages]
    intent: str                 # plan | adjust | ask
    query: str

    # 流水线产物
    requirements: dict[str, Any]
    missing_info: list[str]
    research: dict[str, Any]
    draft: dict[str, Any]
    review: dict[str, Any]
    revisions: int

    # 结果
    answer: str
    final_markdown: str
    saved_path: str
    exports: list[str]

    # 控制
    next_agent: str
    adjust_done: bool
    trace: Annotated[list[str], operator.add]
