"""行程导出：Markdown / 微信长文 / PDF / 长图 PNG。

PDF 与长图都由同一份 Markdown 渲染，保证各格式内容一致。
"""

from __future__ import annotations

import os
import re
from datetime import datetime
from functools import lru_cache
from pathlib import Path
from typing import Any

from PIL import Image, ImageDraw, ImageFont
from reportlab.lib import colors
from reportlab.lib.enums import TA_LEFT
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle
from reportlab.lib.units import mm
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.cidfonts import UnicodeCIDFont
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.platypus import Paragraph, SimpleDocTemplate, Spacer, Table, TableStyle

from app.config import settings
from app.utils.text import strip_markdown

# ------------------------------------------------------------------ 字体
# 只写字体名，由 Pillow 按当前操作系统查找字体目录；不绑定盘符或机器路径。
# 需要指定私有字体时设置 APP_AGENT_FONT_FILE。
FONT_NAMES = (
    "simhei.ttf",
    "Deng.ttf",
    "msyh.ttc",
    "simsun.ttc",
    "wqy-zenhei.ttc",
    "NotoSansCJK-Regular.ttc",
    "PingFang.ttc",
)
CID_FONT_NAME = "STSong-Light"

_pdf_font_name: str | None = None


@lru_cache(maxsize=1)
def _discover_font_file() -> Path | None:
    configured = os.getenv("APP_AGENT_FONT_FILE", "").strip()
    if configured and Path(configured).is_file():
        return Path(configured)
    for name in FONT_NAMES:
        try:
            font = ImageFont.truetype(name, size=12)
        except OSError:
            continue
        resolved = getattr(font, "path", None)
        if resolved and Path(resolved).is_file():
            return Path(resolved)
    return None


def _register_pdf_font() -> str:
    global _pdf_font_name
    if _pdf_font_name:
        return _pdf_font_name
    path = _discover_font_file()
    if path:
        try:
            kwargs = {"subfontIndex": 0} if path.suffix.lower() == ".ttc" else {}
            pdfmetrics.registerFont(TTFont("CJKFont", str(path), **kwargs))
            _pdf_font_name = "CJKFont"
            return _pdf_font_name
        except Exception:
            pass
    # ReportLab 内置的中文 CID 字体：无系统 TTF 时仍能输出可选中文字的 PDF。
    pdfmetrics.registerFont(UnicodeCIDFont(CID_FONT_NAME))
    _pdf_font_name = CID_FONT_NAME
    return _pdf_font_name


def _pil_font(size: int) -> ImageFont.FreeTypeFont | ImageFont.ImageFont:
    path = _discover_font_file()
    if path:
        try:
            if path.suffix.lower() == ".ttc":
                return ImageFont.truetype(str(path), size=size, index=0)
            return ImageFont.truetype(str(path), size=size)
        except OSError:
            pass
    return ImageFont.load_default(size=size)


# ------------------------------------------------------------------ Markdown 解析
def md_blocks(markdown: str) -> list[tuple[str, Any]]:
    blocks: list[tuple[str, Any]] = []
    # 中文字体（msyh/wqy/noto）普遍没有半角 U+00A5，导出会渲染成方框；统一换成全角 ￥
    markdown = markdown.replace("\u00a5", "\uffe5")
    lines = markdown.splitlines()
    i = 0
    while i < len(lines):
        raw = lines[i].rstrip()
        line = raw.strip()
        if not line:
            i += 1
            continue
        if line.startswith("### "):
            blocks.append(("h3", _clean_inline(line[4:])))
        elif line.startswith("## "):
            blocks.append(("h2", _clean_inline(line[3:])))
        elif line.startswith("# "):
            blocks.append(("h1", _clean_inline(line[2:])))
        elif line.startswith(">"):
            blocks.append(("quote", _clean_inline(line.lstrip("> ").strip())))
        elif line.startswith(("- ", "* ")):
            blocks.append(("bullet", _clean_inline(line[2:])))
        elif line.startswith("|"):
            table_lines = []
            while i < len(lines) and lines[i].strip().startswith("|"):
                table_lines.append(lines[i].strip())
                i += 1
            rows = _parse_table(table_lines)
            if rows:
                blocks.append(("table", rows))
            continue
        elif re.match(r"^\d+\.\s", line):
            blocks.append(("bullet", _clean_inline(re.sub(r"^\d+\.\s", "", line))))
        else:
            blocks.append(("text", _clean_inline(line)))
        i += 1
    return blocks


def _clean_inline(text: str) -> str:
    text = text.replace("**", "").replace("`", "")
    text = re.sub(r"\[(.+?)\]\(.+?\)", r"\1", text)  # 链接变纯文本
    return text.strip()


def _parse_table(lines: list[str]) -> list[list[str]]:
    rows: list[list[str]] = []
    for line in lines:
        cells = [c.strip() for c in line.strip("|").split("|")]
        if all(re.fullmatch(r":?-{2,}:?", c) for c in cells if c):
            continue
        rows.append([_clean_inline(c) for c in cells])
    return rows


# ------------------------------------------------------------------ PDF
def export_pdf(markdown: str, path: Path) -> Path:
    font = _register_pdf_font()
    path.parent.mkdir(parents=True, exist_ok=True)
    doc = SimpleDocTemplate(
        str(path),
        pagesize=A4,
        leftMargin=18 * mm,
        rightMargin=18 * mm,
        topMargin=16 * mm,
        bottomMargin=16 * mm,
        title="TripPlanner 行程单",
        author="TripPlanner Agent",
    )
    width = A4[0] - 36 * mm

    base = ParagraphStyle(
        "body", fontName=font, fontSize=9.6, leading=15, textColor=colors.HexColor("#222222"),
        spaceAfter=5, wordWrap="CJK", alignment=TA_LEFT,
    )
    styles = {
        "h1": ParagraphStyle("h1", fontName=font, fontSize=21, leading=28, textColor=colors.HexColor("#125E4F"), spaceAfter=10),
        "h2": ParagraphStyle("h2", fontName=font, fontSize=14, leading=20, textColor=colors.HexColor("#125E4F"), spaceBefore=12, spaceAfter=6),
        "h3": ParagraphStyle("h3", fontName=font, fontSize=11.5, leading=17, textColor=colors.HexColor("#333333"), spaceBefore=8, spaceAfter=4),
        "bullet": ParagraphStyle("bullet", fontName=font, fontSize=9.6, leading=15, leftIndent=12, bulletIndent=0, spaceAfter=3, wordWrap="CJK"),
        "quote": ParagraphStyle("quote", fontName=font, fontSize=9.6, leading=15, textColor=colors.HexColor("#555555"), leftIndent=8, spaceAfter=8),
        "table": ParagraphStyle("tcell", fontName=font, fontSize=8.2, leading=12, wordWrap="CJK"),
        "thead": ParagraphStyle("thead", fontName=font, fontSize=8.4, leading=12, textColor=colors.white, wordWrap="CJK"),
    }

    flow: list[Any] = []
    for kind, value in md_blocks(markdown):
        if kind == "h1":
            flow.append(Paragraph(value, styles["h1"]))
        elif kind == "h2":
            flow.append(Spacer(1, 4))
            flow.append(Paragraph("▍" + value, styles["h2"]))
        elif kind == "h3":
            flow.append(Paragraph(value, styles["h3"]))
        elif kind == "quote":
            flow.append(Paragraph(value, styles["quote"]))
        elif kind == "bullet":
            flow.append(Paragraph(value, styles["bullet"], bulletText="•"))
        elif kind == "table":
            rows = value
            ncols = max(len(r) for r in rows) if rows else 1
            col_width = width / ncols
            data = []
            for ridx, row in enumerate(rows):
                cells = [Paragraph(c, styles["thead"] if ridx == 0 else styles["table"]) for c in row]
                cells += [""] * (ncols - len(cells))
                data.append(cells)
            table = Table(data, colWidths=[col_width] * ncols, repeatRows=1)
            table.setStyle(
                TableStyle(
                    [
                        ("BACKGROUND", (0, 0), (-1, 0), colors.HexColor("#1B6E5C")),
                        ("TEXTCOLOR", (0, 0), (-1, 0), colors.white),
                        ("GRID", (0, 0), (-1, -1), 0.4, colors.HexColor("#D5D0C4")),
                        ("VALIGN", (0, 0), (-1, -1), "MIDDLE"),
                        ("ROWBACKGROUNDS", (0, 1), (-1, -1), [colors.white, colors.HexColor("#F5F2EA")]),
                        ("LEFTPADDING", (0, 0), (-1, -1), 4),
                        ("RIGHTPADDING", (0, 0), (-1, -1), 4),
                        ("TOPPADDING", (0, 0), (-1, -1), 3),
                        ("BOTTOMPADDING", (0, 0), (-1, -1), 3),
                    ]
                )
            )
            flow.append(Spacer(1, 3))
            flow.append(table)
            flow.append(Spacer(1, 8))
        else:
            flow.append(Paragraph(value, base))

    def _footer(canvas, doc_):
        canvas.saveState()
        canvas.setFont(font, 7.5)
        canvas.setFillColor(colors.HexColor("#999999"))
        canvas.drawString(18 * mm, 10 * mm, "TripPlanner Agent · 行程单")
        canvas.drawRightString(A4[0] - 18 * mm, 10 * mm, f"第 {doc_.page} 页")
        canvas.restoreState()

    doc.build(flow, onFirstPage=_footer, onLaterPages=_footer)
    return path


# ------------------------------------------------------------------ 长图 PNG
PNG_WIDTH = 1080
PNG_MARGIN = 68
PNG_INK = (34, 34, 34)
PNG_MUTED = (110, 110, 110)
PNG_ACCENT = (20, 99, 83)
PNG_BG = (248, 246, 240)


def _wrap_by_px(text: str, font: ImageFont.FreeTypeFont, max_width: int) -> list[str]:
    if not text:
        return [""]
    lines: list[str] = []
    current = ""
    for char in text:
        if char == "\n":
            lines.append(current)
            current = ""
            continue
        candidate = current + char
        if font.getlength(candidate) <= max_width or not current:
            current = candidate
        else:
            # 优先在空格处断行
            space_idx = current.rfind(" ")
            if space_idx > len(current) * 0.6:
                lines.append(current[:space_idx])
                current = current[space_idx + 1 :] + char
            else:
                lines.append(current)
                current = char
    if current:
        lines.append(current)
    return lines


def export_png(markdown: str, path: Path) -> Path:
    blocks = md_blocks(markdown)
    content_width = PNG_WIDTH - PNG_MARGIN * 2
    layout: list[dict[str, Any]] = []
    total_h = PNG_MARGIN

    for kind, value in blocks:
        if kind == "h1":
            font = _pil_font(46)
            lines, line_h, gap = _wrap_by_px(value, font, content_width), 64, 26
        elif kind == "h2":
            font = _pil_font(31)
            lines, line_h, gap = _wrap_by_px(value, font, content_width), 48, 30
        elif kind == "h3":
            font = _pil_font(25)
            lines, line_h, gap = _wrap_by_px(value, font, content_width), 38, 22
        elif kind == "bullet":
            font = _pil_font(21)
            lines, line_h, gap = _wrap_by_px("· " + value, font, content_width), 34, 8
        elif kind == "table":
            font = _pil_font(18)
            lines = []
            for row in value:
                lines.extend(_wrap_by_px("  │  ".join(row), font, content_width))
            line_h, gap = 30, 10
        else:
            font = _pil_font(21)
            lines, line_h, gap = _wrap_by_px(value, font, content_width), 34, 10

        blocks_h = line_h * len(lines) + gap
        layout.append({"kind": kind, "lines": lines, "font": font, "line_h": line_h, "gap": gap, "height": blocks_h})
        total_h += blocks_h

    total_h += PNG_MARGIN + 60
    total_h = min(total_h, 20000)

    img = Image.new("RGB", (PNG_WIDTH, total_h), PNG_BG)
    draw = ImageDraw.Draw(img)

    # 顶部品牌条
    draw.rectangle([0, 0, PNG_WIDTH, 8], fill=PNG_ACCENT)
    y = PNG_MARGIN
    for block in layout:
        kind = block["kind"]
        font = block["font"]
        color = PNG_INK
        if kind == "h1":
            color = PNG_ACCENT
            # 标题居中
            for idx, line in enumerate(block["lines"]):
                w = font.getlength(line)
                draw.text(((PNG_WIDTH - w) / 2, y), line, font=font, fill=color)
                y += block["line_h"]
            y += block["gap"]
        elif kind == "h2":
            color = PNG_ACCENT
            draw.rectangle([PNG_MARGIN, y + 8, PNG_MARGIN + 6, y + 8 + 30], fill=PNG_ACCENT)
            for idx, line in enumerate(block["lines"]):
                draw.text((PNG_MARGIN + 18, y), line, font=font, fill=color)
                y += block["line_h"]
            y += block["gap"]
        elif kind == "h3":
            for line in block["lines"]:
                draw.text((PNG_MARGIN, y), line, font=font, fill=PNG_INK)
                y += block["line_h"]
            y += block["gap"]
        elif kind == "quote":
            draw.rectangle([PNG_MARGIN, y, PNG_MARGIN + 4, y + block["height"] - block["gap"]], fill=(190, 186, 174))
            for line in block["lines"]:
                draw.text((PNG_MARGIN + 18, y), line, font=font, fill=PNG_MUTED)
                y += block["line_h"]
            y += block["gap"]
        elif kind == "table":
            for line in block["lines"]:
                draw.text((PNG_MARGIN, y), line, font=font, fill=(70, 70, 70))
                y += block["line_h"]
            y += block["gap"]
        else:
            for line in block["lines"]:
                draw.text((PNG_MARGIN, y), line, font=font, fill=PNG_INK)
                y += block["line_h"]
            y += block["gap"]

    footer_y = max(y + 30, total_h - 50)
    draw.line([PNG_MARGIN, footer_y - 16, PNG_WIDTH - PNG_MARGIN, footer_y - 16], fill=(215, 210, 198), width=1)
    draw.text(
        (PNG_MARGIN, footer_y),
        f"TripPlanner Agent · 生成于 {datetime.now():%Y-%m-%d %H:%M} · 数据来源：高德地图",
        font=_pil_font(16),
        fill=(140, 136, 126),
    )
    img.save(path, "PNG", optimize=True)
    return path


# ------------------------------------------------------------------ 导出门面
def safe_filename(text: str, limit: int = 50) -> str:
    text = re.sub(r'[\\/:*?"<>|\r\n\t]', "", text).strip()
    text = re.sub(r"\s+", "_", text)
    return text[:limit] or "行程单"


def export_all(
    markdown: str,
    title: str,
    formats: list[str] | None = None,
    out_dir: Path | None = None,
    base_name: str | None = None,
) -> dict[str, str]:
    """导出多种格式，返回 {格式: 路径}。"""
    formats = formats or ["md", "txt", "pdf", "png"]
    out_dir = out_dir or settings.output_dir
    out_dir.mkdir(parents=True, exist_ok=True)
    stamp = datetime.now().strftime("%Y%m%d_%H%M")
    base = base_name or f"行程单_{safe_filename(title)}_{stamp}"
    results: dict[str, str] = {}

    md_path = out_dir / f"{base}.md"
    md_path.write_text(markdown, encoding="utf-8")
    results["md"] = str(md_path)

    if "txt" in formats:
        txt_path = out_dir / f"{base}_微信版.txt"
        txt_path.write_text(strip_markdown(markdown), encoding="utf-8")
        results["txt"] = str(txt_path)

    if "pdf" in formats:
        try:
            pdf_path = export_pdf(markdown, out_dir / f"{base}.pdf")
            results["pdf"] = str(pdf_path)
        except Exception as exc:  # noqa: BLE001
            results["pdf_error"] = f"PDF 导出失败：{exc}"

    if "png" in formats:
        try:
            png_path = export_png(markdown, out_dir / f"{base}.png")
            results["png"] = str(png_path)
        except Exception as exc:  # noqa: BLE001
            results["png_error"] = f"图片导出失败：{exc}"

    return results
