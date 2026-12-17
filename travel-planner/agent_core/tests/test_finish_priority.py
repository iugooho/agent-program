"""_finish 的状态优先级：问答/闲聊的回答不能被上一轮的底稿盖掉。"""

from __future__ import annotations

import server


class FakeRun:
    def __init__(self) -> None:
        self.cancelled = False
        self.answer = ""
        self.questions: list[dict] = []
        self.error = ""
        self.error_code = ""
        self.metrics: dict = {}
        self.state: dict = {}
        self.run_id = "t"
        # 成稿回调要按 trip_id 找会话，替身也得有这个字段
        self.trip_id = "trip-test"
        self.run_started = 0.0
        self.status = ""
        self.events: list[tuple[str, dict]] = []

    def patch(self, **kw):
        self.status = kw.get("status", self.status)
        if "answer" in kw:
            self.answer = str(kw["answer"])

    def emit(self, kind: str, payload: dict):
        self.events.append((kind, payload))


OLD_DRAFT = {"days": [{"day": 1, "city": "厦门市", "activities": []}], "total_cost": 7544}


def _state(intent: str, answer: str) -> dict:
    return {
        "intent": intent,
        "answer": answer,
        "draft": OLD_DRAFT,
        "review": {"verdict": "pass"},
        "requirements": {"destinations": ["厦门"], "days": 3},
        "missing_info": [],
    }


def test_ask_answer_wins_over_stale_draft():
    run = FakeRun()
    server._finish(run, _state("ask", "成都市区慢逛：宽窄巷子、武侯祠、熊猫基地。"))
    assert run.status == "answered"
    assert "成都" in run.answer
    assert not any(kind == "itinerary" for kind, _ in run.events)


def test_plan_still_returns_itinerary():
    run = FakeRun()
    server._finish(run, _state("plan", "排好了"))
    assert run.status == "completed"