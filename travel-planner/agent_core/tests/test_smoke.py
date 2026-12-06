"""离线冒烟测试：不调用大模型与高德，覆盖解析、地理、排程、渲染、导出。

运行：python -m pytest tests -q   （或 python tests/test_smoke.py）
"""

from __future__ import annotations

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from app.agents.adjust_agent import _heuristic_ops  # noqa: E402
from app.agents.supervisor import supervisor_node  # noqa: E402
from app.engine import _static_reply, looks_like_consult, looks_like_smalltalk  # noqa: E402
from app.render import render_markdown, short_city  # noqa: E402
from app.tools.export import export_all  # noqa: E402
from app.utils.geo import haversine_km, nearest_neighbor_order, route_legs  # noqa: E402
from app.utils.text import extract_json, strip_markdown  # noqa: E402


def test_extract_json_plain_and_fenced():
    raw = '```json\n{"days": [{"day": 1, "morning": ["a"]}]}\n```'
    assert extract_json(raw)["days"][0]["day"] == 1


def test_extract_json_with_chatter():
    raw = '这是排程：{"days": []} 请查收'
    assert extract_json(raw)["days"] == []


def test_haversine_known_distance():
    chengdu = (104.066, 30.572)
    kunming = (102.833, 24.880)
    km = haversine_km(chengdu, kunming)
    assert 600 < km < 700


def test_short_city():
    assert short_city("大理白族自治州") == "大理"
    assert short_city("丽江市") == "丽江"


def test_nearest_neighbor_not_backtracking():
    start = (104.0, 30.60)
    pois = [
        {"name": "A", "location": (104.01, 30.61)},
        {"name": "B", "location": (104.02, 30.62)},
        {"name": "C", "location": (104.03, 30.63)},
    ]
    ordered, total = route_legs(pois, start)
    assert [p["name"] for p in ordered] == ["A", "B", "C"]
    assert total < 5
    assert len(nearest_neighbor_order(pois, start)) == 3


FAKE_DRAFT = {
    "title": "成都 → 丽江 3 天 2 晚",
    "requirements": {"origin": "成都", "destinations": ["丽江市"], "days": 3, "nights": 2, "people": 2, "budget": 4000},
    "days": [
        {
            "day": 1,
            "date": "2026-12-01",
            "city": "丽江市",
            "theme": "古城漫步",
            "weather": "晴 8°C",
            "intensity": "轻松",
            "activities": [
                {
                    "period": "上午",
                    "time": "09:30-11:30",
                    "title": "丽江古城",
                    "duration_min": 120,
                    "cost": 0,
                    "address": "古城区",
                }
            ],
            "meals": [
                {"slot": "午餐", "time": "12:30", "name": "阿妈意", "unit_cost": 60, "avg_cost": 120, "why": "就近"},
                {"slot": "晚餐", "time": "18:30", "name": "腊排骨火锅", "unit_cost": 80, "avg_cost": 160, "why": "本地特色"},
            ],
            "hotel": {"name": "古城民宿", "city": "丽江市", "price": 300, "rooms": 1},
            "day_cost": 660,
        }
    ],
    "total_cost": 1200,
    "per_person": 600,
    "long_transport": [{"leg": "成都 → 丽江", "mode": "飞机", "detail": "约 1.5 小时", "price": "约 ¥900（2 人）"}],
    "budget_breakdown": {"大交通": 900, "住宿": 300, "门票": 0, "餐饮": 280},
    "emergency": {"numbers": [{"name": "报警", "number": "110"}], "hospitals": [{"city": "丽江市", "name": "市医院"}]},
}


def test_render_markdown_contains_blocks():
    md = render_markdown(FAKE_DRAFT, {"verdict": "revise", "score": 62, "issues": [{"level": "P0", "msg": "第 1 天过紧"}]})
    assert "## 一、行程总览" in md
    assert "人均 ¥60" in md and "2 人约 ¥120" in md
    assert "**上午**\n\n" in md
    assert "丽江市" not in md.split("### D1")[-1].split("\n")[0]
    assert "第 1 天过紧" in md
    assert "未完全通过" in md or "已达修订上限" in md or "已修订" in md


def test_strip_markdown_plain():
    txt = strip_markdown(render_markdown(FAKE_DRAFT))
    assert "**" not in txt
    assert "丽江古城" in txt


def test_export_all(tmp_path: Path):
    md = render_markdown(FAKE_DRAFT)
    files = export_all(md, "测试行程", formats=["md", "txt", "pdf", "png"], out_dir=tmp_path, base_name="smoke")
    for key in ("md", "txt", "pdf", "png"):
        assert key in files, files
        assert Path(files[key]).exists() and Path(files[key]).stat().st_size > 1000
        assert f"{key}_error" not in files


def test_supervisor_routing():
    assert supervisor_node({"intent": "plan"})["next_agent"] == "intake"
    base = {"intent": "plan", "requirements": {"destinations": ["丽江"]}}
    assert supervisor_node(base)["next_agent"] == "research"
    base["research"] = {"cities": [{"name": "丽江市"}]}
    assert supervisor_node(base)["next_agent"] == "planner"
    base["draft"] = {"days": [{"day": 1}]}
    assert supervisor_node(base)["next_agent"] == "critic"
    base["review"] = {"verdict": "pass", "issues": []}
    assert supervisor_node(base)["next_agent"] == "finalize"
    assert supervisor_node({"intent": "ask"})["next_agent"] == "qa"


def test_adjust_heuristics():
    ops = _heuristic_ops("加一天丽江，不要购物，不吃辣", {"days": [{"activities": []}]})
    assert ops["add_days"] == 1
    assert ops["requirements_patch"]["taboos"] == ["不购物"]
    assert ops["requirements_patch"]["dietary"] == ["不吃辣"]


def test_smalltalk_detection():
    # 身份/问候/感谢一律走闲聊
    for text in ("你是谁", "你叫什么名字", "你好", "在吗", "谢谢", "再见", "你能做什么"):
        assert looks_like_smalltalk(text), text
    # 任何带旅行信号的都不能误判成闲聊（这条比漏判更重要）
    for text in (
        "成都出发，去云南5天4晚，两个人，预算8000",
        "你好，成都出发去云南5天4晚",
        "谢谢，帮我排个成都3天的行程",
        "谢谢，帮我加一天丽江",
        "加一天丽江",
        "住靠近景区",
        "大理好玩吗",
        "我想去丽江玩",
        "云南明天天气怎么样",
    ):
        assert not looks_like_smalltalk(text), text
    # 只是打招呼、顺带提到地名，不该被当成需求
    assert looks_like_smalltalk("你好，我在成都")
    # 超长输入不做闲聊判定
    assert not looks_like_smalltalk("我想问一下你这个系统是怎么实现的，" * 3)


def test_smalltalk_static_reply():
    assert "小风" in _static_reply("你好")
    assert "不客气" in _static_reply("谢谢")
    assert _static_reply("你是谁") == ""  # 身份类交给模型，保留个性


def test_short_question_is_not_smalltalk():
    # 短句只有在"不带问题"时才算闲聊，否则会被回一句"报天数人数"、答非所问
    assert looks_like_smalltalk("在的")
    assert not looks_like_smalltalk("成都怎么样")
    assert not looks_like_smalltalk("成都天气怎么样")
    assert not looks_like_smalltalk("大理好玩吗")


def test_consult_goes_to_qa_instead_of_planning():
    # 只要答案、没给天数人数的问句，应该直接答
    for text in ("成都天气怎么样", "故宫门票多少钱", "西安值得去吗", "什么时候去合适"):
        assert looks_like_consult(text), text
    # 带了硬参数就是规划，不能当咨询
    for text in ("去西安玩5天，2个人，预算5000", "帮我排个成都3天行程", "大理5天怎么排"):
        assert not looks_like_consult(text), text


def test_session_name_uses_trip_shape():
    from adapter import session_name

    req = {"origin": "成都", "destinations": ["西安"], "days": 4, "people": 2,
           "budget": 5000, "travel_type": "", "pace": "轻松"}
    assert session_name(req) == "成都_西安_4天_2人_5000_轻松"
    # 缺项跳过，不留空下划线；出发地不重复进目的地
    assert session_name({"origin": "成都", "destinations": ["成都", "西安"], "days": 3}) == "成都_西安_3天"
    assert session_name({"destinations": ["西安"], "people": 1}) == "西安_1人"
    assert session_name(None) == ""
    # 风格优先取 travel_type（亲子/情侣/美食…），没有才用 pace
    assert session_name({"origin": "成都", "destinations": ["三亚"], "days": 5, "people": 3,
                         "budget": 12000, "travel_type": "亲子", "pace": "轻松"}) == "成都_三亚_5天_3人_12000_亲子"
    # "自由行"是默认填充，不算风格，退回节奏；城市名带"市"要去掉
    assert session_name({"origin": "成都市", "destinations": ["西安市"], "days": 4, "people": 2,
                         "budget": 5000, "travel_type": "自由行", "pace": "轻松"}) == "成都_西安_4天_2人_5000_轻松"


TRAIN_ROW = {
    "trainno": "G3418", "type": "G", "station": "成都东", "endstation": "西安北",
    "departuretime": "06:34", "arrivaltime": "09:52", "costtime": "3小时18分", "day": 1,
    "canbuy": "Y", "numwz": "有", "pricewz": 300, "numed": "有", "priceed": 300,
    "numyd": "有", "priceyd": 481, "numsw": "2", "pricesw": 884,
}


def test_train_normalize_picks_best_seat():
    from app.tools.train import _normalize

    train = _normalize(dict(TRAIN_ROW))
    assert train["trainno"] == "G3418"
    assert train["seat"] == "二等座" and train["price"] == 300
    assert train["available"] is True
    assert train["from_station"] == "成都东" and train["to_station"] == "西安北"
    assert _normalize({"trainno": "X1"}) is None  # 没有价格的车次丢掉


def test_train_normalize_falls_back_when_sold_out():
    from app.tools.train import _normalize

    row = dict(TRAIN_ROW, numed="-", numyd="-", numwz="-")  # 全部无票
    train = _normalize(row)
    assert train["seat"] == "二等座" and train["available"] is False


def test_train_rank_prefers_same_day():
    from app.tools.train import _rank

    early = {"depart": "07:12", "days": 1, "duration_text": "4小时30分", "available": True}
    slow = {"depart": "06:01", "days": 1, "duration_text": "16小时47分", "available": True}
    overnight = {"depart": "22:10", "days": 2, "duration_text": "9小时", "available": True}
    ordered = sorted([overnight, slow, early], key=_rank)
    assert ordered[0]["depart"] == "07:12" and ordered[-1]["days"] == 2


def test_train_client_without_appcode_is_silent():
    from app.tools.train import search_trains

    assert search_trains("", "西安", "2026-12-05") == []
    assert search_trains("成都", "西安", "") == []


def test_agent_state_paths_use_runtime_env(monkeypatch, tmp_path: Path):
    from app.config import Settings

    db_path = tmp_path / "state" / "trip_planner.db"
    cache_dir = tmp_path / "cache"
    output_dir = tmp_path / "outputs"
    monkeypatch.setenv("APP_AGENT_DB_PATH", str(db_path))
    monkeypatch.setenv("APP_AGENT_CACHE_DIR", str(cache_dir))
    monkeypatch.setenv("APP_AGENT_OUTPUT_DIR", str(output_dir))

    config = Settings()

    assert config.db_path == db_path
    assert config.cache_dir == cache_dir
    assert config.output_dir == output_dir
    assert config.cache_dir.is_dir()
    assert config.output_dir.is_dir()


if __name__ == "__main__":
    import tempfile

    test_extract_json_plain_and_fenced()
    test_extract_json_with_chatter()
    test_haversine_known_distance()
    test_short_city()
    test_nearest_neighbor_not_backtracking()
    test_render_markdown_contains_blocks()
    test_strip_markdown_plain()
    test_supervisor_routing()
    test_adjust_heuristics()
    test_smalltalk_detection()
    test_smalltalk_static_reply()
    test_train_normalize_picks_best_seat()
    test_train_normalize_falls_back_when_sold_out()
    test_train_rank_prefers_same_day()
    test_train_client_without_appcode_is_silent()
    with tempfile.TemporaryDirectory() as d:
        test_export_all(Path(d))
    print("all smoke tests passed")


def test_origin_understood_from_common_phrasings():
    """"从成都去西安"和"成都到西安"都要认出出发地，否则会白问一句"从哪儿出发"。"""
    from app.agents.intake_agent import _origin_from_text, _origin_stated

    assert _origin_from_text("从成都去西安玩4天") == "成都"
    assert _origin_from_text("从成都出发，西安4天") == "成都"
    assert _origin_from_text("成都到西安三天两晚") == "成都"
    # 非城市的"到"不能当出发地
    assert _origin_from_text("酒店到景区怎么走") == ""

    assert _origin_stated("从成都去西安玩4天")
    assert not _origin_stated("西安玩三天，两个人")


def test_origin_not_counted_as_destination():
    """规则兜底会把文本里出现的城市全当目的地，出发城市必须剔掉，否则排出"成都→成都"。"""
    from app.agents.intake_agent import _heuristic_parse

    parsed = _heuristic_parse("从成都去西安玩4天，两个人，预算5000，想看兵马俑")
    assert parsed["origin"] == "成都"
    assert parsed["destinations"] == ["西安"]
