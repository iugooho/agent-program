"""后台管理：行程记录、咨询/转化统计、线路库与风格配置（旅行社会员版雏形）。"""

from __future__ import annotations

from typing import Any

from rich.console import Console
from rich.table import Table

from app.config import settings
from app.storage.db import db

console = Console()


def show_stats() -> None:
    stats = db.stats()
    table = Table(title="经营看板", show_header=True, header_style="bold cyan")
    table.add_column("指标")
    table.add_column("数值", justify="right")
    for key, value in stats.items():
        if key == "热门目的地":
            continue
        table.add_row(str(key), str(value))
    console.print(table)

    top = stats.get("热门目的地") or []
    if top:
        console.print("[bold]热门目的地 Top[/bold]")
        for item in top:
            console.print(f"  · {item.get('destinations')}（{item.get('c')} 单）")


def show_itineraries(limit: int = 15) -> None:
    rows = db.list_itineraries(limit)
    table = Table(title="用户行程记录", header_style="bold cyan")
    for col in ("ID", "创建时间", "行程", "目的地", "天数", "总费用", "文件"):
        table.add_column(col)
    for row in rows:
        table.add_row(
            str(row["id"]),
            str(row["created_at"]),
            str(row["title"] or "")[:24],
            str(row["destinations"] or ""),
            str(row["days"] or ""),
            f"¥{float(row['total_cost'] or 0):.0f}",
            str(row["markdown_path"] or ""),
        )
    if not rows:
        console.print("[yellow]还没有行程记录，先跑一单规划吧。[/yellow]")
    else:
        console.print(table)


def show_routes(limit: int = 20) -> None:
    rows = db.list_routes(limit)
    table = Table(title="线路库", header_style="bold cyan")
    for col in ("ID", "线路名", "目的地", "天数", "参考价", "标签", "状态"):
        table.add_column(col)
    for row in rows:
        table.add_row(
            str(row["id"]),
            str(row["name"] or ""),
            str(row["destinations"] or ""),
            str(row["days"] or ""),
            f"¥{float(row['price'] or 0):.0f}" if row["price"] else "-",
            str(row["tags"] or ""),
            "已上架" if row["published"] else "草稿",
        )
    if not rows:
        console.print("[yellow]线路库为空。可用 `python main.py admin add-route --name ... --from-itinerary ID` 上架。[/yellow]")
    else:
        console.print(table)


def show_styles() -> None:
    table = Table(title="智能体话术 / 风格配置（data/styles.json）", header_style="bold cyan")
    for col in ("风格", "住宿预算带", "每日景点数", "餐饮预算", "话术基调"):
        table.add_column(col)
    for name, style in settings.styles.items():
        if name.startswith("_"):
            continue
        band = style.get("hotel_band") or [0, 0]
        meals = style.get("meal_budget") or [0, 0]
        table.add_row(
            name,
            f"¥{band[0]}-{band[1]}",
            str(style.get("pois_per_day", "")),
            f"¥{meals[0]}-{meals[1]}",
            str(style.get("tone", "")),
        )
    console.print(table)


def add_route(args: Any) -> None:
    content: dict[str, Any] = {}
    destinations: list[str] = []
    days = int(args.days or 0)
    price = float(args.price or 0)
    if args.from_itinerary:
        record = db.get_itinerary(int(args.from_itinerary))
        if not record:
            console.print(f"[red]找不到行程 #{args.from_itinerary}[/red]")
            return
        content = record["itinerary"]
        destinations = [d.strip() for d in str(record["destinations"] or "").replace("、", ",").split(",") if d.strip()]
        days = days or int(record["days"] or 0)
        price = price or float(record["total_cost"] or 0)
    if not args.name:
        console.print("[red]缺少 --name 线路名[/red]")
        return
    route_id = db.add_route(
        args.name,
        destinations,
        days,
        price,
        [t for t in str(args.tags or "").replace("，", ",").split(",") if t],
        content,
        published=bool(args.publish),
    )
    console.print(f"[green]已写入线路库 #{route_id}（{'已上架' if args.publish else '草稿'}）[/green]")


def publish(route_id: int) -> None:
    db.set_route_published(route_id, True)
    console.print(f"[green]线路 #{route_id} 已上架[/green]")


def run(action: str = "overview", args: Any | None = None) -> None:
    if action == "stats":
        show_stats()
    elif action == "itineraries":
        show_itineraries()
    elif action == "routes":
        show_routes()
    elif action == "styles":
        show_styles()
    elif action == "publish" and args:
        publish(int(args.route_id))
    elif action == "add-route" and args:
        add_route(args)
    else:
        show_stats()
        console.print()
        show_itineraries(5)
        console.print()
        show_routes(5)
        console.print("\n[dim]子命令：stats | itineraries | routes | styles | publish <id> | add-route --name ...[/dim]")
