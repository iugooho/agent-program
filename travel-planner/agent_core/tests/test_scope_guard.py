"""范围守卫：乱输入与话题切换的判定，以及 engine 把它们路由到哪条路。"""

from __future__ import annotations

from types import SimpleNamespace

from langchain_core.messages import AIMessage, HumanMessage

from app import scope_guard
from app.agents import intake_agent
from app.agents.adjust_agent import _heuristic_ops
from app.agents.supervisor import supervisor_node
from app.engine import TripPlannerEngine


# ---------------------------------------------------------------- 判定层
def test_off_topic_catches_garbage_and_off_domain():
    assert scope_guard.off_topic("去厕所")
    assert scope_guard.off_topic("帮我改一下简历")
    assert scope_guard.off_topic("电脑蓝屏了怎么办")
    assert scope_guard.off_topic("？？？")
    assert scope_guard.off_topic("asdfghjk")


def test_off_topic_keeps_travel_inputs():
    for text in ("成都天气怎么样", "加一天丽江", "日本有什么好玩的", "预算8000两个人", "云南五日游"):
        assert not scope_guard.off_topic(text), text
    # 带行程时短句按"接着改"处理，不拦
    assert not scope_guard.off_topic("换个酒店", has_context=True)
    assert not scope_guard.off_topic("太贵了", has_context=True)
    # 短问句没带地名，但明显是接着这一轮在问
    assert not scope_guard.off_topic("有推荐吗", has_context=True)
    assert not scope_guard.off_topic("那边几点天黑", has_context=True)


def test_places_and_related():
    assert scope_guard.places_in("台湾有什么好玩的") == ["台湾"]
    assert scope_guard.places_in("那台北呢") == ["台北"]
    # 省与省内城市算同一片，换个说法不是换话题
    assert scope_guard.related("台湾", "台北")
    assert scope_guard.related("日本", "东京")
    assert not scope_guard.related("台湾", "日本")


def test_inspect_detects_switch_to_abroad_scope():
    verdict = scope_guard.inspect("国外有什么好玩的", topic=["台湾"])
    assert verdict["kind"] == "shift"
    assert verdict["scope"] == "境外"
    assert verdict["scope_only"] is True
    assert verdict["answer_only"] is True


def test_inspect_keeps_same_topic():
    assert scope_guard.inspect("那台北呢", topic=["台湾"])["kind"] == "ok"
    assert scope_guard.inspect("那边几点天黑", topic=["台湾"])["kind"] == "ok"
    # 没有上文时谈不上"切换"
    assert scope_guard.inspect("国外有什么好玩的", topic=[])["kind"] == "ok"


def test_inspect_off_topic_and_delegating():
    assert scope_guard.inspect("去厕所")["kind"] == "off_topic"
    # 问候交给闲聊，守卫不插手
    assert scope_guard.inspect("你好", delegating=True)["kind"] == "ok"


def test_off_topic_keeps_places_outside_whitelist():
    """白名单只有省市，淄博/阿那亚/莫干山不在里面，但它们是真实需求。"""
    for text in ("去淄博吃烧烤", "去阿那亚", "莫干山", "去稻城亚丁"):
        assert not scope_guard.off_topic(text), text
    # 日常动作不能被当成目的地
    for text in ("去厕所", "去睡觉", "去上班"):
        assert scope_guard.off_topic(text), text


def test_off_topic_keeps_number_followups():
    """用户在补预算/人数时只回一个数字，不能判成乱输入。"""
    assert not scope_guard.off_topic("8000", has_context=True)
    assert not scope_guard.off_topic("三个人", has_context=True)


def test_emotional_chat_is_recognised():
    assert scope_guard.emotional("今天好累啊")
    assert not scope_guard.emotional("云南五日游")


def test_add_on_is_not_a_topic_switch():
    """“顺便去趟成都吧”是往云南行程上加一站，不是换话题重排。"""
    verdict = scope_guard.inspect("顺便去趟成都吧", topic=["云南"])
    assert verdict["shift"] is True
    assert verdict["add_on"] is True
    assert "补一站" in verdict["reason"]


def test_last_place_keeps_scope_words():
    messages = [HumanMessage(content="国外有什么好玩的"), AIMessage(content="……")]
    assert scope_guard.last_place(messages) == ["境外"]


def test_useless_answer_judges_clarify_replies():
    """追问卡里乱填一句词，不该被当成有效答案拼进需求。"""
    for text in ("不知道", "算了吧", "你说的算", "?"):
        assert scope_guard.useless_answer(text), text
    for text in ("2", "8000", "都行", "从成都出发", "预算 8000", "三个人"):
        assert not scope_guard.useless_answer(text), text


def test_intake_marks_off_topic_when_model_says_so(monkeypatch):
    """长句吐槽规则拦不住，交给 intake 的 is_travel_request 判。"""
    monkeypatch.setattr(
        intake_agent,
        "chat_json",
        lambda *a, **k: {"is_travel_request": False, "destinations": [], "days": 3, "people": 2},
    )
    out = intake_agent.run({"query": "我今天被领导安排了一堆活不想干了"})
    assert out["off_topic"] is True
    assert out["requirements"] is None
    assert "旅行" in out["answer"]


def test_intake_keeps_normal_request(monkeypatch):
    monkeypatch.setattr(
        intake_agent,
        "chat_json",
        lambda *a, **k: {
            "is_travel_request": True,
            "destinations": ["淄博"],
            "days": 2,
            "people": 2,
            "origin": "成都",
        },
    )
    out = intake_agent.run({"query": "去淄博吃烧烤，两天"})
    assert not out.get("off_topic")
    assert out["requirements"]["destinations"] == ["淄博"]


def test_supervisor_ends_round_when_off_topic():
    out = supervisor_node({"off_topic": True, "intent": "plan"})
    assert out["next_agent"] == "__end__"


# ---------------------------------------------------------------- 路由层
class _FakeGraph:
    """记录每轮发给图的 payload；不真的跑节点。"""

    def __init__(self, state: dict) -> None:
        self.state = state
        self.payloads: list[dict] = []
        self.updates: list[dict] = []

    def stream(self, payload, config, stream_mode):
        self.payloads.append(payload)
        return iter(())

    def get_state(self, config):
        return SimpleNamespace(values=dict(self.state))

    def update_state(self, config, values):
        self.updates.append(values)
        self.state.update(values)


def _engine(state: dict) -> tuple[TripPlannerEngine, _FakeGraph]:
    engine = TripPlannerEngine.__new__(TripPlannerEngine)  # 跳过 __init__ 的建图
    graph = _FakeGraph(state)
    engine.graph = graph
    engine.thread_id = "t-guard"
    engine.base_thread = "t-guard"
    engine.echo = False
    engine.on_event = None
    engine.user_id = ""
    engine.console = SimpleNamespace(print=lambda *a, **k: None)
    return engine, graph


def test_garbage_does_not_enter_graph():
    engine, graph = _engine({})
    out = engine.chat("去厕所")
    assert out["intent"] == "smalltalk"
    assert "旅行" in out["answer"]
    assert graph.payloads == []  # 没进流水线
    assert graph.updates and "messages" in graph.updates[0]  # 但记进了对话


def test_emotional_chat_goes_to_smalltalk_not_guard_reply():
    engine, graph = _engine({})
    engine._smalltalk = lambda text: {"intent": "smalltalk", "answer": "累就先歇会儿"}  # type: ignore[method-assign]
    out = engine.chat("今天好累啊")
    assert out["answer"] == "累就先歇会儿"
    assert graph.payloads == []


def test_add_on_goes_to_adjust_instead_of_replanning():
    state = {"requirements": {"destinations": ["云南"]}, "draft": {"title": "云南 5 日", "days": []}}
    engine, graph = _engine(state)
    engine.chat("顺便去趟成都吧")
    payload = graph.payloads[0]
    assert payload["intent"] == "adjust"
    # 走改稿就不重置底稿：只有 plan 分支才会把 draft 清成 None
    assert "draft" not in payload
    assert payload["topic_shift"] is False


def test_topic_switch_to_question_does_not_reuse_old_place():
    state = {"messages": [HumanMessage(content="台湾有什么好玩的"), AIMessage(content="……")]}
    engine, graph = _engine(state)
    engine.chat("国外有什么好玩的")
    payload = graph.payloads[0]
    assert payload["intent"] == "ask"
    assert payload["topic_shift"] is True
    assert payload["topic_places"] == ["境外"]
    assert payload["topic_from"] == ["台湾"]


def test_topic_switch_to_plan_resets_draft():
    state = {
        "requirements": {"destinations": ["台湾"], "days": 5, "people": 2},
        "draft": {"title": "台湾 5 日", "days": []},
    }
    engine, graph = _engine(state)
    engine.chat("去日本玩5天")
    payload = graph.payloads[0]
    assert payload["intent"] == "plan"
    assert payload["requirements"] is None and payload["draft"] is None
    assert payload["topic_places"] == ["日本"]
    assert "台湾" in payload["topic_note"]


def test_adjust_wording_after_switch_stays_adjust():
    state = {"requirements": {"destinations": ["台湾"]}, "draft": {"title": "台湾 5 日", "days": []}}
    engine, graph = _engine(state)
    engine.chat("改成日本吧")
    payload = graph.payloads[0]
    assert payload["intent"] == "adjust"
    assert payload["topic_shift"] is False


def test_scope_only_question_goes_to_qa_not_plan():
    engine, graph = _engine({})
    engine.chat("国外有什么好玩的")
    payload = graph.payloads[0]
    assert payload["intent"] == "ask"
    assert payload["topic_places"] == ["境外"]


def test_explicit_intent_cannot_bypass_guard():
    """前端写死 intent=plan 时，"去厕所"也不能一路排下去。"""
    engine, graph = _engine({})
    out = engine.chat("去厕所", intent="plan")
    assert out["intent"] == "smalltalk"
    assert graph.payloads == []


def test_degraded_adjust_recognises_add_on_city():
    """模型不可用时，"顺便去趟成都吧"也要能解析成加一站。"""
    ops = _heuristic_ops("顺便去趟成都吧", {})
    assert ops["new_destinations"] == ["成都"]
    # 省级名不猜城市：说"去四川"时猜哪座城市容易错
    assert _heuristic_ops("顺便去趟四川吧", {})["new_destinations"] == []