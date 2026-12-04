"""降级可见性：走了规则兜底必须留痕。

以前 LLM 不可用时各节点悄悄换成本地规则，轨迹里仍然是 status=ok。
结果是两个后果：回归时分不清"这次是模型跑的"还是"兜底跑的"，
Java 后台的降级率永远为 0——明明每天都在兜底。
这里钉住三条主要的兜底路径：intake / critic / 跨境框架版。
"""

from __future__ import annotations

import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from app.agents import critic_agent, intake_agent, planner_agent  # noqa: E402
from app.llm import LLMError  # noqa: E402


def _boom(*_args, **_kwargs):
    raise LLMError("模型超时")


def test_intake_marks_degraded_when_llm_fails(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setattr(intake_agent, "chat_json", _boom)

    out = intake_agent.run({"query": "成都出发去云南 5 天 4 晚 两个人 预算 8000"})

    assert out["degraded"] is True
    assert out["degraded_reason"]
    # 兜底之后仍然要给出可用需求，否则整条流水线没得跑
    assert out["requirements"]


def test_critic_marks_degraded_when_review_unavailable(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setattr(critic_agent, "chat_json", _boom)
    draft = {"days": [{"day": 1, "city": "成都", "activities": [], "meals": []}], "total_cost": 0}

    out = critic_agent.run({"draft": draft})

    assert out["degraded"] is True
    assert out["review"]["verdict"] in ("pass", "revise")


def test_cross_border_framework_is_degraded():
    out = planner_agent.run(
        {
            "requirements": {
                "destinations": ["东京"],
                "cross_border": True,
                "days": 3,
                "nights": 2,
                "people": 2,
            },
            "research": {"cities": [{"name": "东京", "attractions": []}]},
        }
    )

    # 框架版是"有产出但能力不足"，必须和正常出稿区分开
    assert out["degraded"] is True
    assert "境外" in out["degraded_reason"]
