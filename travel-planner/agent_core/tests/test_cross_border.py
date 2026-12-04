"""跨境框架：识别境外目的地、给清单、绝不编签证结论或假景点。

边界：签证/入境政策不接入实时数据，只输出"必须自己去官方渠道核实"的动作项；
境外城市没有 POI 数据源时，出框架版行程（城市+日期+国际交通），不拿假数据凑。
"""

from __future__ import annotations

from app import cross_border
from app.agents.critic_agent import rule_issues
from app.agents.planner_agent import build_framework_draft
from app.render import render_markdown
from app.tools.gather import _overseas_bundle


def test_detect_country_from_city_and_country_names() -> None:
    assert cross_border.detect(["东京"]) == ["日本"]
    assert cross_border.detect(["日本"]) == ["日本"]
    assert cross_border.detect(["成都", "巴黎", "罗马"]) == ["法国", "意大利"]
    assert cross_border.detect(["西安", "重庆"]) == []
    assert cross_border.detect([]) == []


def test_checklist_never_asserts_visa_result() -> None:
    items = cross_border.checklist(["日本"])
    text = "".join(items)
    assert "驻华使领馆" in text
    assert "签证结论" in text
    # 可以点名"免签/落地签"这类资格类别，但不能给结论（如"可免签""无需签证"）
    assert "可免签" not in text
    assert "无需签证" not in text
    assert "落地签入境" not in text


def test_facts_and_packing_are_objective() -> None:
    facts = cross_border.facts(["日本"])
    assert "UTC+9" in facts[0]
    packing = cross_border.packing_extra(["日本"])
    assert any("护照" in item for item in packing)


def test_overseas_bundle_has_no_fake_poi() -> None:
    bundle = _overseas_bundle("东京", "日本")
    assert bundle["attractions"] == []
    assert bundle["hotels"] == []
    assert "未接入境外 POI" in bundle["notes"][0]


def test_framework_draft_has_days_but_no_invented_attractions() -> None:
    req = {
        "origin": "成都",
        "destinations": ["东京"],
        "days": 4,
        "nights": 3,
        "people": 2,
        "start_date": "2026-12-10",
        "cross_border": True,
        "countries": ["日本"],
    }
    research = {"cities": [_overseas_bundle("东京", "日本")], "errors": []}
    draft = build_framework_draft(req, research)
    assert draft["framework"] is True
    assert len(draft["days"]) == 4
    assert all(not d["activities"] for d in draft["days"])
    assert draft["long_transport"] and draft["long_transport"][0]["mode"].startswith("国际航班")
    assert any("使领馆" in a for a in draft["assumptions"])


def test_framework_passes_critic_without_p0() -> None:
    req = {"origin": "成都", "destinations": ["东京"], "days": 3, "people": 2}
    draft = build_framework_draft(req, {"cities": [_overseas_bundle("东京", "日本")]})
    issues = rule_issues(draft)
    assert [i for i in issues if i["level"] == "P0"] == []
    assert any("跨境框架版" in i["msg"] for i in issues)


def test_framework_render_shows_checklist_and_placeholder() -> None:
    req = {
        "origin": "成都",
        "destinations": ["东京"],
        "days": 2,
        "people": 2,
        "cross_border": True,
        "countries": ["日本"],
    }
    draft = build_framework_draft(req, {"cities": [_overseas_bundle("东京", "日本")]})
    # 收尾节点会补跨境清单，这里模拟它补完后的渲染
    draft["cross_border"] = {"countries": ["日本"], "facts": cross_border.facts(["日本"])}
    draft["booking_checklist"] = cross_border.checklist(["日本"])
    markdown = render_markdown(draft, {"issues": rule_issues(draft)})
    assert "待补充" in markdown
    assert "跨境提示" in markdown
    assert "驻华使领馆" in markdown
