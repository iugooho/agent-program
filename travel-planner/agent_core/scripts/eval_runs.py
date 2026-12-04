"""回归评估：拿 eval/cases.json 跑真实流水线，输出通过率报告。

为什么需要它：改 prompt、改排程规则、换模型之后，"变好了还是变坏了"目前只能靠
手测——同一句话可能要复述四遍才收敛。这个脚本把"合格"写成可计算的断言，
每次改动跑一遍，通过率就是基线，掉下来的那几条直接看 detail 定位。

用法（在 agent_core 目录下）：
    ..\\.venv\\Scripts\\python.exe scripts\\eval_runs.py                 # 跑全部 20 条
    ..\\.venv\\Scripts\\python.exe scripts\\eval_runs.py --only cd-dali-5d
    ..\\.venv\\Scripts\\python.exe scripts\\eval_runs.py --tags adjust --jobs 2
    ..\\.venv\\Scripts\\python.exe scripts\\eval_runs.py --replay eval\\reports\\20261202-101500.json

`--replay` 不调模型：用上次报告里存下的 draft 重跑断言，适合"只改了断言规则"时复核。
退出码：全部通过 0，有失败 1（可以直接挂到 CI 或 pre-commit）。
"""

from __future__ import annotations

import argparse
import json
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from langgraph.checkpoint.memory import MemorySaver  # noqa: E402

from app.config import settings  # noqa: E402
from app.engine import TripPlannerEngine  # noqa: E402
from app.eval_assertions import case_passed, run_assertions  # noqa: E402
from app.llm import chat_text  # noqa: E402

CASES_PATH = ROOT / "eval" / "cases.json"
REPORT_DIR = ROOT / "eval" / "reports"


def load_cases() -> list[dict]:
    data = json.loads(CASES_PATH.read_text(encoding="utf-8"))
    return list(data.get("cases") or [])


def _state_view(state: dict) -> dict:
    """只留断言和 replay 需要的字段，避免把 messages 等大对象写进报告。"""
    return {
        "intent": state.get("intent") or "",
        "error": state.get("error") or "",
        "answer": state.get("answer") or "",
        "draft": state.get("draft") or {},
        "requirements": state.get("requirements") or {},
        "review": state.get("review") or {},
    }


def _auto_answer(missing: list[str]) -> list[dict[str, str]]:
    """评估里的"配合用户"：缺什么就照常见值补什么。

    为什么要自动补：澄清现在是 interrupt 原地挂起，评估若不回答就会停在追问上，
    测不到排程质量。真实用户会答，这里模拟答得最平常的那个版本。
    缺目的地无法猜——那种 case 本来就该失败，让它失败。
    """
    defaults = {
        "天数": "3", "days": "3",
        "人数": "2", "people": "2",
        "预算": "不限", "budget": "不限",
        "出发地": "", "origin": "",
    }
    return [
        {"field": field, "value": defaults[field]}
        for field in missing
        if field in defaults and defaults[field]
    ]


def run_case(case: dict, stamp: str) -> dict:
    thread_id = f"eval-{case['id']}-{stamp}"
    turns = list(case.get("turns") or [case.get("query") or ""])
    started = time.perf_counter()
    state: dict = {}
    crash = ""
    clarifies = 0
    # 降级统计：不看 draft 内容，只看每个节点的 status。
    # 这是"模型跑的"和"规则兜底跑的"唯一的客观区分口径，评估必须带上。
    agent_status = {"steps": 0, "ok": 0, "degraded": 0, "error": 0}
    # 节点耗时按 agent 累计：不量到节点，"P50 42s"就只是个结果，不知道压哪儿。
    by_agent: dict[str, dict[str, int]] = {}

    def _count(kind: str, agent: str, extra: dict | None = None) -> None:
        if kind != "agent.result":
            return
        agent_status["steps"] += 1
        status = str((extra or {}).get("status") or "ok")
        if status in agent_status:
            agent_status[status] += 1
        bucket = by_agent.setdefault(agent or "unknown", {"count": 0, "ms": 0, "degraded": 0})
        bucket["count"] += 1
        try:
            bucket["ms"] += int((extra or {}).get("ms") or 0)
        except (TypeError, ValueError):
            pass
        if status == "degraded":
            bucket["degraded"] += 1

    try:
        # 评估自带内存存档：不依赖 PG 是否起着，也不会把评估数据混进生产 thread
        engine = TripPlannerEngine(thread_id=thread_id, echo=False, checkpointer=MemorySaver())
        engine.on_event = _count
        for index, text in enumerate(turns):
            intent = str(case.get("intent") or "plan") if index == 0 else "auto"
            state = engine.chat(text, intent=intent)
            # interrupt 追问：按默认值补答后继续，最多两轮（与产品口径一致）
            while state.get("interrupted") and clarifies < 2:
                missing: list[str] = []
                for item in state.get("pending") or []:
                    if isinstance(item, dict):
                        missing.extend(str(x) for x in (item.get("missing") or []))
                answers = _auto_answer(missing)
                if not answers:
                    break
                state = engine.resume({"answers": answers, "text": ""})
                clarifies += 1
    except Exception as exc:  # noqa: BLE001
        crash = f"{type(exc).__name__}: {exc}"
        state = {"error": crash}

    elapsed = round(time.perf_counter() - started, 1)
    view = _state_view(state)
    results = run_assertions(case, view)
    return {
        "id": case["id"],
        "tags": case.get("tags") or [],
        "turns": turns,
        "elapsed_s": elapsed,
        "passed": case_passed(results),
        "assertions": results,
        "crash": crash,
        "clarify_rounds": clarifies,
        "agent_status": agent_status,
        "agent_ms": dict(sorted(by_agent.items(), key=lambda kv: -kv[1]["ms"])),
        **_state_view(state),
    }


def replay_case(case: dict, record: dict) -> dict:
    state = {
        "intent": record.get("intent") or "",
        "error": record.get("error") or "",
        "answer": record.get("answer") or "",
        "draft": record.get("draft") or {},
        "requirements": record.get("requirements") or {},
        "review": record.get("review") or {},
    }
    results = run_assertions(case, state)
    return {
        "id": case["id"],
        "tags": case.get("tags") or [],
        "turns": record.get("turns") or [],
        "elapsed_s": 0.0,
        "passed": case_passed(results),
        "assertions": results,
        "crash": record.get("crash") or "",
        # replay 只复核断言，没有真实节点执行，度量按 0 记，避免和老报告口径混淆
        "agent_status": {"steps": 0, "ok": 0, "degraded": 0, "error": 0},
        "agent_ms": {},
        **state,
    }


def summarize(records: list[dict]) -> dict:
    total = len(records)
    passed = sum(1 for r in records if r["passed"])
    by_tag: dict[str, dict[str, int]] = {}
    for record in records:
        for tag in record.get("tags") or ["untagged"]:
            bucket = by_tag.setdefault(tag, {"total": 0, "passed": 0})
            bucket["total"] += 1
            bucket["passed"] += int(bool(record["passed"]))
    failed_checks: dict[str, int] = {}
    for record in records:
        for item in record.get("assertions") or []:
            if not item["ok"]:
                failed_checks[item["type"]] = failed_checks.get(item["type"], 0) + 1

    # 降级口径：分母是所有节点执行次数，不是 case 数。
    # 一个 case 里 6 个节点、1 个走规则兜底，降级率是 1/6，不是 100%。
    steps = sum(int((r.get("agent_status") or {}).get("steps") or 0) for r in records)
    degraded = sum(int((r.get("agent_status") or {}).get("degraded") or 0) for r in records)
    node_errors = sum(int((r.get("agent_status") or {}).get("error") or 0) for r in records)
    degraded_cases = [r["id"] for r in records if int((r.get("agent_status") or {}).get("degraded") or 0)]
    elapsed = sorted(float(r.get("elapsed_s") or 0) for r in records)

    # 各节点总耗时：回答"42 秒花在哪"，跨 case 累加后排序
    agent_totals: dict[str, dict[str, int]] = {}
    for record in records:
        for agent, bucket in (record.get("agent_ms") or {}).items():
            slot = agent_totals.setdefault(agent, {"ms": 0, "count": 0})
            slot["ms"] += int(bucket.get("ms") or 0)
            slot["count"] += int(bucket.get("count") or 0)

    def _pct(ratio: float) -> float:
        return round(ratio * 100, 1)

    def _quantile(values: list[float], q: float) -> float:
        if not values:
            return 0.0
        index = min(len(values) - 1, max(0, int(round(q * (len(values) - 1)))))
        return round(values[index], 1)

    return {
        "total": total,
        "passed": passed,
        "failed": total - passed,
        "pass_rate": round(passed / total * 100, 1) if total else 0.0,
        "by_tag": by_tag,
        "top_failed_checks": dict(sorted(failed_checks.items(), key=lambda kv: -kv[1])),
        "steps": steps,
        "degraded_steps": degraded,
        "degraded_rate": _pct(degraded / steps) if steps else 0.0,
        "degraded_cases": degraded_cases,
        "node_errors": node_errors,
        "elapsed_p50": _quantile(elapsed, 0.5),
        "elapsed_p95": _quantile(elapsed, 0.95),
        "agent_ms_total": dict(sorted(agent_totals.items(), key=lambda kv: -kv[1]["ms"])),
    }


def _print_report(report: dict, verbose: bool) -> None:
    summary = report["summary"]
    print(f"\n通过 {summary['passed']}/{summary['total']}（{summary['pass_rate']}%）")
    if summary.get("steps"):
        print(
            f"节点执行 {summary['steps']} 次，降级 {summary['degraded_steps']} 次"
            f"（{summary['degraded_rate']}%），异常 {summary['node_errors']} 次"
            f"｜耗时 P50 {summary['elapsed_p50']}s / P95 {summary['elapsed_p95']}s"
        )
    if summary.get("degraded_cases"):
        print("降级过的 case：" + "、".join(summary["degraded_cases"]))
    totals = summary.get("agent_ms_total") or {}
    if totals:
        top = list(totals.items())[:4]
        print("节点耗时：" + "、".join(f"{k} {v['ms'] / 1000:.1f}s/{v['count']}次" for k, v in top))
    print("-" * 68)
    for record in report["cases"]:
        mark = "PASS" if record["passed"] else "FAIL"
        status = record.get("agent_status") or {}
        tag = f"降级{status['degraded']}" if status.get("degraded") else ""
        print(
            f"[{mark}] {record['id']:<26} {record['elapsed_s']:>6.1f}s  "
            f"{'/'.join(record['tags'])}  {tag}"
        )
        if record["passed"] and not verbose:
            continue
        for item in record["assertions"]:
            if item["ok"] and not verbose:
                continue
            flag = "ok  " if item["ok"] else "FAIL"
            print(f"        {flag} {item['type']:<22} {item['detail']}")
        if record.get("crash"):
            print(f"        crash: {record['crash']}")
    if summary["top_failed_checks"]:
        print("-" * 68)
        print("失败最多的断言：" + "、".join(f"{k}×{v}" for k, v in summary["top_failed_checks"].items()))


def _write_report(report: dict) -> Path:
    REPORT_DIR.mkdir(parents=True, exist_ok=True)
    stamp = report["generated_at"].replace(":", "").replace("-", "")[:15]
    path = REPORT_DIR / f"eval-{stamp}.json"
    path.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    return path


def _llm_alive() -> tuple[bool, str]:
    """开跑前探一次模型；不可用就直接中止。

    真实踩过：DeepSeek 余额耗尽（402）时，整条流水线按设计静默走规则兜底，
    20 条 case 仍然全绿——但那份报告里的耗时、降级率、成稿质量全是"没有模型"的数字。
    这种报告比没有报告更危险：它会让一次降级事故看起来像一次正常回归。
    """
    try:
        text = chat_text("你是连通性探针，只回 ok。", "ping", temperature=0, max_tokens=8)
    except Exception as exc:  # noqa: BLE001 - 探针就是要把异常翻译成"不可用"
        return False, f"{type(exc).__name__}: {exc}"
    if not str(text or "").strip():
        return False, "模型返回空内容"
    return True, ""


def main() -> int:
    parser = argparse.ArgumentParser(description="TripStar agent 回归评估")
    parser.add_argument("--only", default="", help="逗号分隔的 case id")
    parser.add_argument("--tags", default="", help="逗号分隔的标签，命中任一即跑")
    parser.add_argument("--limit", type=int, default=0, help="只跑前 N 条")
    parser.add_argument("--jobs", type=int, default=1, help="并发 case 数（每条独立 thread）")
    parser.add_argument("--replay", default="", help="用上次报告里的 draft 重跑断言，不调模型")
    parser.add_argument(
        "--skip-preflight", action="store_true", help="跳过模型连通性探测（专门测降级链时才用）"
    )
    parser.add_argument("--verbose", action="store_true", help="打印每条断言，而不只是失败项")
    args = parser.parse_args()

    cases = load_cases()
    if args.only:
        wanted = {x.strip() for x in args.only.split(",") if x.strip()}
        cases = [c for c in cases if c["id"] in wanted]
    if args.tags:
        wanted_tags = {x.strip() for x in args.tags.split(",") if x.strip()}
        cases = [c for c in cases if wanted_tags & set(c.get("tags") or [])]
    if args.limit:
        cases = cases[: args.limit]
    if not cases:
        print("没有匹配的 case", file=sys.stderr)
        return 2

    if args.replay:
        previous = json.loads(Path(args.replay).read_text(encoding="utf-8"))
        records_by_id = {r["id"]: r for r in previous.get("cases") or []}
        # 只复核报告里确实有存档的 case：上次可能只跑了几条，不该因此报错
        cases = [c for c in cases if c["id"] in records_by_id]
        if not cases:
            print("报告里没有可复核的 case 存档", file=sys.stderr)
            return 2
        records = [replay_case(c, records_by_id[c["id"]]) for c in cases]
        mode = "replay"
    else:
        if not settings.has_llm:
            print("未配置 DEEPSEEK_API_KEY，无法跑真实流水线；改用 --replay 复核既有报告", file=sys.stderr)
            return 2
        if not args.skip_preflight:
            alive, why = _llm_alive()
            if not alive:
                print("模型不可用，评估会全部走规则兜底（通过率与耗时都会失真），已中止：", file=sys.stderr)
                print(f"  {why}", file=sys.stderr)
                print(
                    "排查：DEEPSEEK_API_KEY 是否有效、账户余额是否充足（402 = Insufficient Balance）。\n"
                    "如果就是要测降级链，加 --skip-preflight。",
                    file=sys.stderr,
                )
                return 2
        stamp = datetime.now().strftime("%Y%m%d-%H%M%S")
        if args.jobs > 1:
            with ThreadPoolExecutor(max_workers=args.jobs) as pool:
                records = list(pool.map(lambda c: run_case(c, stamp), cases))
        else:
            records = []
            for case in cases:
                print(f"→ {case['id']} ...", flush=True)
                records.append(run_case(case, stamp))
        mode = "live"

    report = {
        "generated_at": datetime.now().isoformat(timespec="seconds"),
        "mode": mode,
        "cases_file": str(CASES_PATH.relative_to(ROOT)),
        "summary": summarize(records),
        "cases": records,
    }
    path = _write_report(report)
    _print_report(report, args.verbose)
    print(f"\n报告：{path}")
    return 0 if report["summary"]["failed"] == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
