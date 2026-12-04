"""LangGraph 编排：Supervisor + 7 个专家智能体。"""

from __future__ import annotations

from typing import Any

from langgraph.graph import END, START, StateGraph

from app.agents import (
    adjust_agent,
    clarify_agent,
    critic_agent,
    finalize_agent,
    intake_agent,
    planner_agent,
    qa_agent,
    research_agent,
)
from app.agents.supervisor import route, supervisor_node
from app.state import TripState


def _node(fn):
    """包装智能体入口，异常时写回 error 而不是整条流水线崩溃。

    <p>只写 trace 是不够的：supervisor 看不到失败会继续往下走，最后产出一份
    "每天都空着"的行程，用户看到的是排得差而不是排不出来。这里把失败写进
    TripState.error + error_agent，supervisor 据此收尾，server 据此回 failed。</p>
    """

    name = fn.__module__.split(".")[-1]

    def wrapper(state: TripState) -> dict[str, Any]:
        try:
            return fn(state)
        except Exception as exc:  # noqa: BLE001
            message = f"{name} 执行失败：{exc}"
            return {
                "error": message,
                "error_agent": name,
                "trace": [f"[error] {message}"],
            }

    return wrapper


def build_graph(checkpointer: Any | None = None):
    graph = StateGraph(TripState)

    graph.add_node("supervisor", supervisor_node)
    graph.add_node("intake", _node(intake_agent.run))
    # 澄清节点不包 _node：interrupt() 靠抛异常挂起，包上 try/except 会把挂起吞成 error
    graph.add_node("clarify", clarify_agent.run)
    graph.add_node("research", _node(research_agent.run))
    graph.add_node("planner", _node(planner_agent.run))
    graph.add_node("critic", _node(critic_agent.run))
    graph.add_node("adjust", _node(adjust_agent.run))
    graph.add_node("qa", _node(qa_agent.run))
    graph.add_node("finalize", _node(finalize_agent.run))

    graph.add_edge(START, "supervisor")
    graph.add_conditional_edges(
        "supervisor",
        route,
        {
            "intake": "intake",
            "clarify": "clarify",
            "research": "research",
            "planner": "planner",
            "critic": "critic",
            "adjust": "adjust",
            "qa": "qa",
            "finalize": "finalize",
            END: END,
        },
    )
    graph.add_edge("intake", "supervisor")
    graph.add_edge("clarify", "supervisor")
    graph.add_edge("research", "supervisor")
    graph.add_edge("adjust", "supervisor")
    graph.add_edge("critic", "supervisor")
    graph.add_edge("planner", "critic")
    graph.add_edge("qa", END)
    graph.add_edge("finalize", END)

    return graph.compile(checkpointer=checkpointer)


def mermaid() -> str:
    """返回图结构的 Mermaid 描述，便于文档展示。"""
    return """graph TD
    START([开始]) --> SUP[Supervisor]
    SUP -->|缺需求| IN[需求解析 Intake]
    SUP -->|缺关键信息| CL[澄清 Clarify（原地挂起）]
    SUP -->|缺数据| RE[信息采集 Research]
    SUP -->|缺行程| PL[行程编排 Planner]
    SUP -->|待质检| CR[质检 Critic]
    SUP -->|用户改需求| AD[调整 Adjust]
    SUP -->|用户提问| QA[问答 QA]
    SUP -->|质检通过/达上限| FI[收尾 Finalize]
    IN --> SUP
    CL --> SUP
    RE --> SUP
    AD --> SUP
    PL --> CR
    CR -->|P0 问题且未达修订上限| PL
    CR --> SUP
    QA --> END([结束])
    FI --> END"""
