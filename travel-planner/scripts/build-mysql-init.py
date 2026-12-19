#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 db/sc-national-5a/ 下的三份 SQL 合并成 docker/mysql/init/02-create-5a-database.sql。

为什么要合并：MySQL 官方镜像的 entrypoint 按文件名顺序执行
/docker-entrypoint-initdb.d 下所有 .sql/.sh，但三个文件分别叫 01/02/03，
会和已有的 01-create-databases.sql 撞号（01 只能有一个）。所以把三份并成一份，
挂载进去就只有 01-create-databases.sql + 02-create-5a-database.sql 两个。

用法（在 travel-planner 目录下）：
  python scripts/build-mysql-init.py            # 重新生成
  python scripts/build-mysql-init.py --check    # 只校验现有文件是否最新（CI 用）

改了 01-schema / 02-data / 03-grant 任意一份，都要重跑这个脚本，
否则容器初始化出来的表结构与数据会跟仓库里的 SQL 不一致。
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
PLANNER_DIR = SCRIPT_DIR.parent
SRC_DIR = PLANNER_DIR / "db" / "sc-national-5a"
OUT_FILE = PLANNER_DIR / "docker" / "mysql" / "init" / "02-create-5a-database.sql"

HEADER = """-- 全国 5A 级景区库（sc_national_5a）
--
-- ⚠ 本文件由 scripts/build-mysql-init.py 生成，不要手改。
--   改 db/sc-national-5a/ 下的 01-schema.sql / 02-data.sql / 03-grant.sql，
--   然后重跑 python scripts/build-mysql-init.py。
--
-- 为什么单独一份：MySQL 官方镜像的 /docker-entrypoint-initdb.d 按文件名顺序执行，
-- 三份 SQL 会和已有的 01-create-databases.sql 撞号，所以合并成 02 这一个文件。
--
-- 内容 = 建库建表 + 377 条 5A 景区数据 + 应用账号授权。
-- 容器首次初始化（数据目录为空）时自动执行；已有数据卷不会重跑。

"""

GRANT_TAIL = """
-- ---------------------------------------------------------------------------
-- 授权（来自 03-grant.sql 的逻辑，内联成条件判断）
-- ---------------------------------------------------------------------------
-- 容器里 MYSQL_USER（默认 travel）由官方 entrypoint 先建好，这里补 sc_national_5a 的 SELECT。
-- 不用 CREATE USER IF NOT EXISTS：entrypoint 建的密码来自 MYSQL_PASSWORD，重复 CREATE 会把它
-- 改写成占位串，反而连不上。账号不存在时（例如在宿主机实例上手工跑这份脚本）直接跳过授权，
-- 避免 MySQL 8 的 ERROR 1410 让整个 import 中断。
SET @has_travel := (SELECT COUNT(*) FROM mysql.user WHERE user = 'travel' AND host = '%');
SET @grant_sql := IF(@has_travel > 0,
  'GRANT SELECT ON sc_national_5a.* TO ''travel''@''%''',
  'DO 0');
PREPARE grant_stmt FROM @grant_sql;
EXECUTE grant_stmt;
DEALLOCATE PREPARE grant_stmt;
FLUSH PRIVILEGES;
"""


def read(name: str) -> str:
    path = SRC_DIR / name
    if not path.is_file():
        raise SystemExit(f"缺少源文件：{path}")
    return path.read_text(encoding="utf-8")


def strip_comments(sql: str) -> list[str]:
    """去掉行首注释和空行，但保留 SQL 本体（含行内注释）。"""
    out = []
    for line in sql.splitlines():
        stripped = line.strip()
        if not stripped or stripped.startswith("--"):
            continue
        out.append(line)
    return out


def build() -> str:
    schema_lines = strip_comments(read("01-schema.sql"))
    data_lines = strip_comments(read("02-data.sql"))

    # data.sql 自带 USE sc_national_5a;，schema.sql 已经 USE 过，去掉重复的一条
    data_lines = [ln for ln in data_lines if ln.strip().lower() != "use sc_national_5a;"]

    parts = [HEADER]
    # MySQL 官方镜像的 entrypoint 直接执行 .sql 时客户端默认字符集可能是 latin1；
    # 5A 长中文名会按 latin1→utf8mb4 膨胀后超过 VARCHAR 长度。先固定连接字符集再灌数。
    parts.append("SET NAMES utf8mb4;\n")
    parts.append("-- ===== 01-schema.sql：建库 + 建表 + 索引 =====\n")
    parts.append("\n".join(schema_lines))
    parts.append("\n\n-- ===== 02-data.sql：377 条 5A 景区 =====\n")
    parts.append("\n".join(data_lines))
    parts.append("\n")
    parts.append(GRANT_TAIL)
    return "".join(parts).replace("\r\n", "\n").replace("\n", "\r\n")


def main() -> int:
    parser = argparse.ArgumentParser(description="合并 5A 景区 SQL 供容器初始化")
    parser.add_argument("--check", action="store_true", help="只校验，不写文件")
    args = parser.parse_args()

    content = build()

    def normalize(text: str) -> str:
        # 写入用 newline="\r\n" 时 Python 会把 \r\n 再转成 \r\r\n，
        # 读回来统一折成 \n 再比，否则 --check 永远报 diff。
        return text.replace("\r\n", "\n").replace("\r", "\n")

    current = ""
    if OUT_FILE.is_file():
        current = OUT_FILE.read_text(encoding="utf-8")

    if args.check:
        if normalize(current) == normalize(content):
            print(f"[ok] {OUT_FILE.name} 与源文件一致")
            return 0
        print(f"[diff] {OUT_FILE.name} 已过期，请重跑 python scripts/build-mysql-init.py",
              file=sys.stderr)
        return 1

    OUT_FILE.parent.mkdir(parents=True, exist_ok=True)
    with OUT_FILE.open("w", encoding="utf-8", newline="") as handle:
        handle.write(content)
    inserts = content.count("INSERT INTO")
    print(f"[write] {OUT_FILE}")
    print(f"[stats] bytes={len(content.encode('utf-8'))} inserts={inserts}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
