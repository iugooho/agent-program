"""TripPlanner Agent · 终端入口。

用法：
    python main.py                              # 对话式规划（推荐）
    python main.py -q "成都出发，去云南5天4晚…"    # 一次性生成
    python main.py -q "…" --export all          # 生成并导出 PDF/图片/长文
    python main.py admin stats                  # 后台看板
    python main.py admin add-route --name "云南经典5日" --from-itinerary 3 --publish
"""

from __future__ import annotations
import argparse
import sys
from pathlib import Path

from rich.console import Console
from rich.markdown import Markdown
from rich.panel import Panel
from rich.table import Table

# 让 Windows 终端正常输出中文
try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")  # type: ignore[attr-defined]
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")  # type: ignore[attr-defined]
except Exception:
    pass

from app.admin import run as run_admin
from app.config import settings
from app.engine import TripPlannerEngine, create_engine

console = Console()


BANNER = """[bold cyan]TripPlanner Agent[/bold cyan]  ·  多智能体旅行规划系统
[dim]Supervisor + 需求解析 / 信息采集 / 行程编排 / 质检 / 调整 / 问答 / 收尾[/dim]
[dim]数据：高德地图 POI·天气·路径　+　DeepSeek 大模型[/dim]"""

HELP = """[bold]直接说需求[/bold]
  成都出发，去云南 5 天 4 晚，两个人，预算 8000，休闲不累
  加一天丽江、不要购物、住靠近景区、要吃当地特色

[bold]命令[/bold]
  /show            查看当前行程
  /edit <要求>      修改行程（如 /edit 把第2天的大理古城换成喜洲古镇）
  /ask <问题>       行前问答（如 /ask 玉龙雪山要带氧气瓶吗）
  /export [格式]    导出 md / txt / pdf / png / all
  /new             开始一段新行程
  /state           查看需求与采集数据概况
  /admin           后台统计概览
  /quit            退出"""

EXPORT_MAP = {
    "md": ["md"],
    "txt": ["txt"],
    "pdf": ["pdf"],
    "png": ["png"],
    "all": ["md", "txt", "pdf", "png"],
}


def check_env() -> bool:
    ok = True
    if not settings.has_llm:
        console.print("[bold red]未配置 DEEPSEEK_API_KEY[/bold red]，请在 .env 中填写。")
        ok = False
    if not settings.has_amap:
        console.print("[yellow]未配置 AMAP_API_KEY[/yellow]，景点/天气将退化为模型知识。")
    return ok


def print_result(state: dict, engine: TripPlannerEngine) -> None:
    answer = state.get("answer")
    if answer:
        title = "小风" if state.get("intent") == "smalltalk" else "旅行顾问"
        console.print()
        console.print(Panel(Markdown(str(answer)), title=title, border_style="green"))
        return

    markdown = state.get("final_markdown") or (
        engine.current_markdown() if state.get("draft") else ""
    )
    if not markdown:
        console.print("[yellow]还没有产出内容。[/yellow]")
        return
    console.print()
    console.print(Markdown(markdown))

    draft = state.get("draft") or {}
    review = state.get("review") or {}
    meta = Table(show_header=False, box=None, padding=(0, 1))
    issues = review.get("issues") or []
    p0 = [i for i in issues if str(i.get("level")) == "P0"]
    if review.get("verdict") == "pass":
        status = "通过"
    elif p0:
        status = f"未完全通过（{len(p0)} 项 P0 待确认）"
    else:
        status = "已修订（仅余建议项）"
    meta.add_row("质检", f"{review.get('score', '-')} 分 / {status}")
    meta.add_row("总费用", f"¥{float(draft.get('total_cost') or 0):.0f}（人均 ¥{float(draft.get('per_person') or 0):.0f}）")
    if state.get("saved_path"):
        meta.add_row("已保存", str(state["saved_path"]))
    console.print(meta)


def export_files(engine: TripPlannerEngine, fmt: str) -> None:
    formats = EXPORT_MAP.get(fmt) or ["md", "txt", "pdf", "png"]
    try:
        results = engine.export(formats)
    except Exception as exc:  # noqa: BLE001
        console.print(f"[red]导出失败：{exc}[/red]")
        return
    table = Table(title="导出结果", header_style="bold cyan")
    table.add_column("格式")
    table.add_column("路径")
    for key, value in results.items():
        table.add_row(key, str(value))
    console.print(table)


def handle_missing(state: dict, engine: TripPlannerEngine) -> bool:
    missing = state.get("missing_info") or []
    if not missing:
        return False
    console.print(f"[yellow]还缺少关键信息：{'、'.join(missing)}[/yellow]")
    return True


def repl(engine: TripPlannerEngine) -> None:
    console.print(Panel(BANNER, border_style="cyan"))
    console.print("[dim]输入 /help 查看命令。Ctrl+C 退出。[/dim]\n")

    while True:
        try:
            text = console.input("[bold green]你 ›[/bold green] ").strip()
        except (KeyboardInterrupt, EOFError):
            console.print("\n[dim]再见，祝旅途顺利。[/dim]")
            break
        if not text:
            continue

        if text.startswith("/"):
            cmd, _, rest = text[1:].partition(" ")
            cmd, rest = cmd.lower(), rest.strip()
            if cmd in ("quit", "exit", "q"):
                console.print("[dim]再见，祝旅途顺利。[/dim]")
                break
            if cmd == "help":
                console.print(Panel(HELP, title="帮助", border_style="cyan"))
                continue
            if cmd == "show":
                console.print(Markdown(engine.current_markdown()))
                continue
            if cmd == "new":
                engine.reset()
                console.print("[green]已开启新行程，说说你想去哪。[/green]")
                continue
            if cmd == "state":
                state = engine.snapshot()
                req = state.get("requirements") or {}
                if not req:
                    console.print("[yellow]还没有解析出需求。[/yellow]")
                else:
                    console.print(
                        Panel(
                            f"出发：{req.get('origin')} → {'、'.join(req.get('destinations') or [])}\n"
                            f"时间：{req.get('days')} 天 {req.get('nights')} 晚 / {req.get('start_date')}\n"
                            f"人数：{req.get('people')}　预算：{req.get('budget') or '未设'}\n"
                            f"风格：{req.get('travel_type')} / {req.get('pace')}\n"
                            f"禁忌：{'、'.join(req.get('taboos') or []) or '无'}　饮食：{'、'.join(req.get('dietary') or []) or '无'}",
                            title="当前需求",
                            border_style="cyan",
                        )
                    )
                research = state.get("research") or {}
                for city in research.get("cities", []):
                    console.print(
                        f"  · {city.get('name')}：景点 {len(city.get('attractions') or [])} / "
                        f"住宿 {len(city.get('hotels') or [])} / 餐饮 {len(city.get('foods') or [])}"
                    )
                continue
            if cmd == "export":
                export_files(engine, rest or "all")
                continue
            if cmd == "edit":
                if not rest:
                    console.print("[yellow]用法：/edit 把第2天的大理古城换成喜洲古镇[/yellow]")
                    continue
                state = engine.adjust(rest)
                if not handle_missing(state, engine):
                    print_result(state, engine)
                continue
            if cmd == "ask":
                if not rest:
                    console.print("[yellow]用法：/ask 玉龙雪山要带氧气瓶吗[/yellow]")
                    continue
                state = engine.ask(rest)
                print_result(state, engine)
                continue
            if cmd == "admin":
                run_admin("overview")
                continue
            console.print(f"[yellow]未知命令：/{cmd}，输入 /help 查看可用命令。[/yellow]")
            continue

        try:
            state = engine.chat(text)
        except Exception as exc:  # noqa: BLE001
            console.print(f"[red]执行失败：{exc}[/red]")
            continue

        if handle_missing(state, engine):
            try:
                supplement = console.input("[bold green]补充 ›[/bold green] ").strip()
            except (KeyboardInterrupt, EOFError):
                break
            if supplement:
                engine.reset()
                state = engine.plan(f"{text}；{supplement}")
        print_result(state, engine)


def _build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="trip-planner",
        description="TripPlanner Agent：基于 LangGraph 的多智能体旅行规划系统（终端版）",
    )
    parser.add_argument("-q", "--query", help="一次性生成行程的自然语言需求")
    parser.add_argument("--thread", help="会话 ID（用于恢复/区分多段对话）")
    parser.add_argument(
        "--export",
        nargs="?",
        const="all",
        choices=["all", "md", "txt", "pdf", "png"],
        help="生成后自动导出（默认 all）",
    )
    parser.add_argument("--no-echo", action="store_true", help="不打印智能体执行过程")

    sub = parser.add_subparsers(dest="command")
    admin_p = sub.add_parser("admin", help="后台管理：统计/行程记录/线路库/风格配置")
    admin_p.add_argument(
        "action",
        nargs="?",
        default="overview",
        choices=["overview", "stats", "itineraries", "routes", "styles", "publish", "add-route"],
    )
    admin_p.add_argument("target", nargs="?", type=int, help="publish 时的线路 ID")
    admin_p.add_argument("--route-id", type=int, default=0)
    admin_p.add_argument("--name", help="线路名")
    admin_p.add_argument("--days", type=int, default=0)
    admin_p.add_argument("--price", type=float, default=0)
    admin_p.add_argument("--tags", default="")
    admin_p.add_argument("--from-itinerary", type=int, default=0, help="从已有行程复制成线路")
    admin_p.add_argument("--publish", action="store_true", help="创建后直接上架")
    return parser


def main() -> None:
    args = _build_parser().parse_args()

    if args.command == "admin":
        if args.action == "publish":
            args.route_id = args.route_id or args.target or 0
        run_admin(args.action, args)
        return

    if not check_env():
        raise SystemExit(1)

    mode = "off" if args.no_echo else "on"
    engine = create_engine(thread_id=args.thread, echo=(mode == "on"))

    if args.query:
        # 走 auto 判定：闲聊/身份提问直接回复，完整需求照常规划
        state = engine.chat(args.query)
        if state.get("intent") == "smalltalk":
            print_result(state, engine)
            return
        if handle_missing(state, engine):
            console.print("[red]缺少目的地，无法生成。请把目的地写进需求后重试。[/red]")
            raise SystemExit(2)
        print_result(state, engine)
        if args.export:
            export_files(engine, args.export)
        return

    repl(engine)


if __name__ == "__main__":
    main()
