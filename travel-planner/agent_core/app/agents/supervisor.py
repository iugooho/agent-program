"""主管智能体：根据当前状态决定下一步交给哪个专家智能体。"""

from __future__ import annotations

from typing import Any

from langgraph.graph import END

from app.config import settings

MAX_REVISIONS = settings.max_revisions


def supervisor_node(state: dict[str, Any]) -> dict[str, Any]:
    intent = str(state.get("intent") or "plan")
    review = state.get("review") or {}
    revisions = int(state.get("revisions") or 0)
    error = str(state.get("error") or "")

    # 有节点抛异常：立刻收尾。继续往下走只会生成一份"每天都空着"的行程，
    # 那种结果比失败更难查——用户以为排得差，其实是有节点根本没跑。
    if error:
        agent = str(state.get("error_agent") or "节点")
        reason = f"{agent}失败，终止本轮"
        return {
            "next_agent": END,
            "route_reason": reason,
            "trace": [f"[supervisor] {reason}"],
        }

    # intake 用模型判出"这句不是在说旅行"（长句吐槽、改简历这类规则拦不住的）：
    # 已经给了引导话术，直接收尾。不然没有需求会再走一遍 intake，绕成死循环
    if state.get("off_topic"):
        reason = "与旅行无关，已给引导话术，结束本轮"
        return {
            "next_agent": END,
            "route_reason": reason,
            "trace": [f"[supervisor] {reason}"],
        }

    if intent == "ask":
        if state.get("answer"):
            next_agent, reason = END, "问答已作答，结束本轮"
        else:
            next_agent, reason = "qa", "问答意图，交 QA 基于当前行程作答"
    elif intent == "adjust" and not state.get("adjust_done"):
        next_agent, reason = "adjust", "用户要改行程，先解析成需求与资源变更"
    elif not state.get("requirements"):
        next_agent, reason = "intake", "还没有结构化需求"
    elif state.get("missing_info"):
        # 缺关键信息：原地挂起问一句，补完接着跑，不再"结束本轮让前端重新下单"
        missing = "、".join(str(x) for x in (state.get("missing_info") or []))
        next_agent, reason = "clarify", f"缺关键信息（{missing}），原地挂起追问"
    elif not state.get("research"):
        next_agent, reason = "research", "需求齐了，去采集城市数据"
    elif not state.get("draft"):
        next_agent, reason = "planner", "有数据没草稿，开始编排"
    elif not review:
        next_agent, reason = "critic", "有草稿待质检"
    elif review.get("verdict") == "pass":
        next_agent, reason = "finalize", "质检通过，收尾出稿"
    elif revisions >= MAX_REVISIONS:
        # 带上上限走人：无限返工比一份"有问题但可用"的行程更糟
        next_agent, reason = "finalize", f"已达修订上限 {MAX_REVISIONS}，带遗留问题收尾"
    else:
        p0 = sum(1 for item in (review.get("issues") or []) if str(item.get("level")) == "P0")
        next_agent, reason = "planner", f"质检未通过（P0 {p0} 项），进入第 {revisions + 1} 轮修订"

    label = "结束" if next_agent == END else next_agent
    return {
        "next_agent": next_agent,
        "route_reason": reason,
        "trace": [f"[supervisor] 下一步 → {label}（{reason}）"],
    }


def route(state: dict[str, Any]) -> str:
    return state.get("next_agent") or END
