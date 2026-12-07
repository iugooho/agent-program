#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 5A 景区检索从「拉下来还得手工灌数据」变成「跑一遍就能用」。

做四件事，每件都可跳过、都可重复执行：
  1. 检查 MySQL 里 sc_national_5a.scenic_spot 有没有数据（没有就提示跑 init-5a-db）
  2. 检查 Elasticsearch 是否可达、IK/Pinyin 插件是否装上
  3. 建索引 travel_attractions_n5a（--recreate 才重建，否则已存在就跳过）
  4. 全量导入 377 条 + 计算语义向量（调用 reindex-5a-to-es.py，不重复实现）

用法（在 travel-planner 目录下）：
  python scripts/bootstrap-search.py                    # 常态：缺什么补什么
  python scripts/bootstrap-search.py --recreate          # 强制删索引重建
  python scripts/bootstrap-search.py --skip-es           # 只查 MySQL 状态
  python scripts/bootstrap-search.py --mysql-root         # 用 root 账号而不是 travel

前置：
  pip install pymysql pypinyin          # reindex 脚本用
  Elasticsearch 8.x 已起（docker compose -f docker-compose.search.yml up -d elasticsearch）
  MySQL 已起且已跑过 scripts/init-5a-db.ps1

退出码：
  0  全部就绪
  1  有环节不可用（信息打印在 stderr）
"""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import urllib.error
import urllib.request
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
REINDEX_SCRIPT = SCRIPT_DIR / "reindex-5a-to-es.py"
ES_INDEX = "travel_attractions_n5a"


def http(method: str, url: str, timeout: float = 10.0):
    """极简 HTTP，失败返回 (status, None)，不抛异常——引导脚本要能继续往下走。"""
    req = urllib.request.Request(url, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            return resp.status, (json.loads(raw) if raw.strip() else {})
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="replace")
        try:
            parsed = json.loads(body) if body.strip() else {}
        except json.JSONDecodeError:
            parsed = {"raw": body}
        return exc.code, parsed
    except (urllib.error.URLError, OSError):
        return 0, None


def step(title: str) -> None:
    print(f"\n== {title} ==")


def check_mysql(args) -> int | None:
    """返回景区行数；连不上返回 None。"""
    try:
        import pymysql
    except ImportError:
        print("[mysql] 缺少 pymysql，请先 pip install pymysql pypinyin", file=sys.stderr)
        return None

    try:
        conn = pymysql.connect(
            host=args.mysql_host,
            port=args.mysql_port,
            user=args.mysql_user,
            password=args.mysql_password,
            database=args.database,
            charset="utf8mb4",
            connect_timeout=8,
        )
    except Exception as exc:  # noqa: BLE001 - 引导脚本要把各种失败都变成提示
        print(f"[mysql] 连接失败: {exc}", file=sys.stderr)
        return None

    try:
        with conn.cursor() as cur:
            cur.execute(f"SELECT COUNT(*) FROM `{args.table}`")
            rows = cur.fetchone()[0]
            cur.execute("SELECT COUNT(*) FROM information_schema.COLUMNS "
                        "WHERE TABLE_SCHEMA=%s AND TABLE_NAME=%s", (args.database, args.table))
            cols = cur.fetchone()[0]
        return rows, cols
    except Exception as exc:  # noqa: BLE001
        print(f"[mysql] 查询 {args.database}.{args.table} 失败: {exc}", file=sys.stderr)
        print("[mysql] 这个库还没建好，先跑: "
              "powershell -ExecutionPolicy Bypass -File scripts/init-5a-db.ps1", file=sys.stderr)
        return None
    finally:
        conn.close()


def check_es(args) -> bool:
    status, health = http("GET", args.es.rstrip("/") + "/_cluster/health")
    if status == 0 or health is None:
        print(f"[es] 连不上 {args.es}，先起容器: "
              "docker compose -f docker-compose.search.yml up -d elasticsearch", file=sys.stderr)
        return False
    print(f"[es] status={health.get('status')} nodes={health.get('number_of_nodes')}")

    # 插件检查：pinyin 与 ik 都必须在，否则索引建得出来但检索行为不对
    status, plugins = http("GET", args.es.rstrip("/") + "/_cat/plugins?format=json")
    if status >= 400 or plugins is None:
        print("[es] 读不到插件列表，跳过检查", file=sys.stderr)
        return True
    names = {p.get("component", "") for p in plugins}
    missing = [n for n in ("analysis-ik", "analysis-pinyin") if n not in names]
    if missing:
        print(f"[es] 缺少插件 {missing}，索引的 analyzer 会创建失败。", file=sys.stderr)
        print("[es] 用自建镜像重装：docker build -t travel-es:8.15.3 docker/es", file=sys.stderr)
        return False
    print(f"[es] 插件齐全 ({len(names)} 个)")
    return True


def index_exists(es: str, index: str) -> bool:
    status, _ = http("HEAD", es.rstrip("/") + "/" + index)
    return status == 200


def run_reindex(args) -> int:
    """转调 reindex-5a-to-es.py —— 导入逻辑只有一份，避免两处漂移。"""
    cmd = [
        sys.executable,
        str(REINDEX_SCRIPT),
        "--es", args.es,
        "--index", ES_INDEX,
        "--mysql-host", args.mysql_host,
        "--mysql-port", str(args.mysql_port),
        "--mysql-user", args.mysql_user,
        "--mysql-password", args.mysql_password,
        "--database", args.database,
        "--table", args.table,
        "--embed-with", args.embed_with,
    ]
    if args.recreate:
        cmd.append("--recreate")
    print("[reindex] " + " ".join(cmd[1:]))
    completed = subprocess.run(cmd, cwd=str(SCRIPT_DIR.parent))
    return completed.returncode


def main() -> int:
    parser = argparse.ArgumentParser(
        description="5A 景区检索一键引导：检查 MySQL/ES，建索引，灌数据，算向量"
    )
    parser.add_argument("--es", default=os.getenv("ES_URL", "http://localhost:9200"))
    parser.add_argument("--mysql-host", default=os.getenv("DB_HOST", "127.0.0.1"))
    parser.add_argument("--mysql-port", type=int, default=int(os.getenv("DB_PORT", "3306")))
    parser.add_argument("--mysql-user", default=os.getenv("DB_USERNAME", "travel"))
    parser.add_argument("--mysql-password", default=os.getenv("DB_PASSWORD", "Travel@123456"))
    parser.add_argument("--database", default="sc_national_5a")
    parser.add_argument("--table", default="scenic_spot")
    parser.add_argument("--recreate", action="store_true", help="删掉索引重建后再导入")
    parser.add_argument("--skip-es", action="store_true", help="只检查 MySQL，不碰 ES")
    parser.add_argument(
        "--embed-with",
        choices=["none", "es", "local", "hash", "remote"],
        default="hash",
        help="语义向量来源，默认 hash（与 Java EmbeddingEncoder 逐位一致，零依赖）",
    )
    parser.add_argument(
        "--mysql-root",
        action="store_true",
        help="用 root 连 MySQL（库还没建、travel 账号还没有时用）",
    )
    args = parser.parse_args()

    if args.mysql_root:
        args.mysql_user = "root"
        args.mysql_password = os.getenv("MYSQL_ROOT_PASSWORD", "123456")

    failed = False

    step("1/4 MySQL 景区库")
    info = check_mysql(args)
    if info is None:
        failed = True
    else:
        rows, cols = info
        print(f"[mysql] {args.database}.{args.table} rows={rows} columns={cols}")
        if rows == 0:
            print("[mysql] 表存在但没有数据 —— 索引即使建好也是空的。", file=sys.stderr)
            print("[mysql] 请先跑: powershell -ExecutionPolicy Bypass "
                  "-File scripts/init-5a-db.ps1", file=sys.stderr)
            failed = True
        elif rows != 377:
            print(f"[warn] 期望 377 条，实际 {rows} 条；继续，但检索结果会与文档不符")

    if args.skip_es:
        step("2/4-4/4 跳过（--skip-es）")
        return 1 if failed else 0

    step("2/4 Elasticsearch")
    if not check_es(args):
        return 1

    step("3/4 索引 " + ES_INDEX)
    exists = index_exists(args.es, ES_INDEX)
    if exists and not args.recreate:
        print(f"[es] 索引已存在，只做增量覆盖写（要重建加 --recreate）")
    elif exists and args.recreate:
        print("[es] 按 --recreate 删索引重建")
    else:
        print("[es] 索引不存在，将创建")

    step("4/4 导入数据 + 计算向量")
    code = run_reindex(args)
    if code != 0:
        print(f"[reindex] 退出码 {code}", file=sys.stderr)
        return code

    # 收尾确认：语义开关能不能亮，取决于 mapping 里有没有 dense_vector
    status, mapping = http("GET", args.es.rstrip("/") + "/" + ES_INDEX + "/_mapping")
    has_vector = False
    if status == 200 and mapping:
        props = (
            mapping.get(ES_INDEX, {})
            .get("mappings", {})
            .get("properties", {})
        )
        has_vector = props.get("embedding", {}).get("type") == "dense_vector"
    print(f"[es] dense_vector={has_vector} -> 前端「智能搜索」开关"
          f"{'可用' if has_vector else '不可用（向量没写进去）'}")

    status, count = http("GET", args.es.rstrip("/") + "/" + ES_INDEX + "/_count")
    docs = count.get("count") if count else "?"
    print(f"\n[完成] {ES_INDEX} docs={docs} 向量={has_vector}")
    print("[提示] Canal 增量同步是可选组件，需本地构建 canal-adapter 镜像，"
          "不做也不影响上面这套检索。")
    return 0 if has_vector else 2


if __name__ == "__main__":
    raise SystemExit(main())
