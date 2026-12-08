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

    # 降级可见：节点走了"模型不可用→规则兜底"或"外部数据源缺失"，就把原因写在这里。
    # 没有它，轨迹表里一次规则兜底和一次正常出稿都是 status=ok，回归时分辨不出来。
    degraded: bool
    degraded_reason: str

    # 路由理由：supervisor 选这个节点的依据，评估与排障时直接看这一句
    route_reason: str

    # 失败可见：节点抛异常时由 graph._node 写回，supervisor 见到就收尾，
    # 不让"某个节点挂了"退化成一份看起来正常的空行程
    error: str
    error_agent: str

    # 跨行程长期记忆：engine 首轮规划时读出来放这里，intake 按"本轮没说才补"合并
    memory_items: list[dict[str, Any]]

    # 澄清轮次：interrupt 挂起/恢复用，问满 2 轮就按默认值往下走
    clarify_round: int

    # 话题切换：这一轮说的地点与上一轮完全不搭时由 engine 打标。
    # intake 据此不把历史里的旧目的地写进需求，qa 据此不按上文地点查图谱
    topic_shift: bool
    topic_places: list[str]
    topic_from: list[str]
    topic_note: str

    # 与旅行无关的输入：intake 用模型判出"这句不是在说旅行"时置真，
    # supervisor 见到就直接收尾，别拿着空需求去追问天数人数
    off_topic: bool

    # 工具调用载荷：节点跑完工具循环后带出来，engine 拿到 update 后补发 tool.result 事件。
    # 必须在这里声明，否则 LangGraph 会把未声明的键丢在节点返回值里，轨迹事件就发不出去。
    tool_calls: Annotated[list[dict[str, Any]], operator.add]
