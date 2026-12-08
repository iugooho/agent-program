"""承接上文的口径继承：先问"济南有什么好玩的"，再说"根据这个帮我排行程"。

这类句子本身零信息，以前会被当成"什么都没说"，把天数人数重新问一遍。
这里守住两条线：用户自己说过的照用；助手说的只在用户明确"按你说的"时才采信。
"""

from __future__ import annotations

from langchain_core.messages import AIMessage, HumanMessage

from app.agents import intake_agent
from app.schemas import default_requirements

# 上一轮问答里那份"济南攻略"的关键特征：给了 1-2 天和一天版/两天版，但没说人数和预算
ANSWER_JINAN = (
    "结论：济南的核心玩法是「泉 + 山 + 湖」，市区 1-2 天就能玩得比较充实。\n"
    "一天版：上午天下第一泉景区，下午去大明湖、芙蓉街。\n"
    "两天版：第二天上午爬佛慧山。\n"
    "如果你愿意告诉我打算几月去、玩几天，我可以帮你排成具体到半天的路线。"
)


def _fake_llm(raw: dict):
    """替换 chat_json：只回固定结构，其余交给规则层补。"""

    def fake(system, user, **kwargs):
        assert "用户本轮输入" in user
        return dict(raw)

    return fake


def _run_intake(monkeypatch, query: str, messages: list, raw: dict) -> dict:
    from app.agents import intake_agent as mod

    monkeypatch.setattr(mod, "chat_json", _fake_llm(raw))
    state = {
        "query": query,
        "messages": messages + [HumanMessage(content=query)],
        "intent": "plan",
        "draft": None,
        "requirements": None,
    }
    return mod.run(state)


def test_elder_turn_adopts_answer_days(monkeypatch):
    """"根据这个" + 上一轮答案里的 1-2 天 → 不再追问天数。"""
    messages = [
        HumanMessage(content="济南有什么好玩的"),
        AIMessage(content=ANSWER_JINAN),
    ]
    out = _run_intake(monkeypatch, "根据这个帮我生成行程", messages, {"destinations": ["济南"]})
    assert out["requirements"]["destinations"] == ["济南"]
    assert out["requirements"]["days"] == 2, "应采信上一轮建议的 1-2 天里的上限"
    assert "天数" not in out["missing_info"]
    # 答案里没提人数和预算，这两项还是要问的
    assert "人数" in out["missing_info"]
    assert "预算" in out["missing_info"]


def test_no_adopt_does_not_take_assistant_numbers(monkeypatch):
    """没有承接语就不采信助手的数字：用户这轮问的是别的事。"""
    messages = [
        HumanMessage(content="济南有什么好玩的"),
        AIMessage(content=ANSWER_JINAN),
    ]
    out = _run_intake(monkeypatch, "那济南冬天冷吗", messages, {"destinations": ["济南"]})
    assert "天数" in out["missing_info"]


def test_adopt_overrides_model_default_days(monkeypatch):
    """模型总会把天数填成默认 3：承接时必须以"上文建议的 2 天"为准，否则前面白聊。"""
    messages = [
        HumanMessage(content="济南有什么好玩的"),
        AIMessage(content=ANSWER_JINAN),
    ]
    out = _run_intake(
        monkeypatch,
        "根据这个帮我生成行程",
        messages,
        {"destinations": ["济南"], "days": 3, "nights": 2},
    )
    assert out["requirements"]["days"] == 2
    assert out["requirements"]["nights"] == 1


def test_user_stated_days_win_over_answer(monkeypatch):
    """用户自己说了 3 天，就不该被上一轮建议的 2 天改掉。"""
    messages = [
        HumanMessage(content="济南有什么好玩的"),
        AIMessage(content=ANSWER_JINAN),
    ]
    out = _run_intake(monkeypatch, "根据这个排，我们玩 3 天", messages, {"destinations": ["济南"]})
    assert out["requirements"]["days"] == 3
    assert "天数" not in out["missing_info"]


def test_history_people_and_budget_count_as_stated(monkeypatch):
    """上一轮用户自己说过"两个人、预算 8000"，这轮只说"排一下"就不该再问。"""
    messages = [
        HumanMessage(content="我和老婆两个人去济南，预算 8000"),
        AIMessage(content=ANSWER_JINAN),
    ]
    out = _run_intake(monkeypatch, "帮我排个行程", messages, {"destinations": ["济南"]})
    req = out["requirements"]
    assert req["people"] == 2
    assert req["budget"] == 8000
    assert "人数" not in out["missing_info"]
    assert "预算" not in out["missing_info"]


def test_answer_prices_do_not_count_as_budget(monkeypatch):
    """答案里"人均约 75 元"是茶馆价：预算没问清就得问，不能悄悄按默认值排。"""
    messages = [
        HumanMessage(content="济南有什么好玩的"),
        AIMessage(content=ANSWER_JINAN + "\n想坐下喝茶：人均约 75 元；住泉城路约 199 元。"),
    ]
    out = _run_intake(monkeypatch, "根据这个排个行程", messages, {"destinations": ["济南"]})
    assert "预算" in out["missing_info"]
    assert out["requirements"]["budget"] in (None, 0)
    # 人数也不会被答案里的人数词带跑
    assert "人数" in out["missing_info"]


def test_history_origin_counts_as_stated(monkeypatch):
    """出发地在上文说过，就不该再问。"""
    messages = [
        HumanMessage(content="我周末从西安出发去济南"),
        AIMessage(content=ANSWER_JINAN),
    ]
    out = _run_intake(monkeypatch, "按这个排行程", messages, {"destinations": ["济南"]})
    assert out["requirements"]["origin"] == "西安"
    assert "出发地" not in out["missing_info"]


def test_snack_price_is_not_budget(monkeypatch):
    """答案里"人均约 11 元"是包子价格，不能当预算。"""
    assert "budget" not in intake_agent._numbers_in("泉边小吃人均约 11 元，米家牛肉人均约 25 元")
    assert intake_agent._numbers_in("预算大概 8000")["budget"] == 8000


def test_numbers_in_handles_ranges_and_cn(monkeypatch):
    assert intake_agent._numbers_in("1-2 天")["days"] == 2
    assert intake_agent._numbers_in("两天版")["days"] == 2
    assert intake_agent._numbers_in("玩三天")["days"] == 3
    assert intake_agent._numbers_in("我们两个人")["people"] == 2
    assert intake_agent._numbers_in("2大1小")["people"] == 3


def test_adopt_regex_is_not_too_greedy():
    assert intake_agent._ADOPT_RE.search("根据这个帮我生成行程")
    assert intake_agent._ADOPT_RE.search("就按你说的排吧")
    assert not intake_agent._ADOPT_RE.search("这个景点要门票吗")
    assert not intake_agent._ADOPT_RE.search("济南有什么好玩的")