# 全国 5A 级景区库（sc_national_5a）

景点检索的**唯一数据源**。搜索页（`/search`）的联想、检索、纠错都直接读这一张表，不再依赖 Elasticsearch。

## 为什么单独一个库

| 原因 | 说明 |
|---|---|
| 数据归属清晰 | 5A 名单是「事实数据」，不属于任何业务库；单独一个 schema 便于独立备份与更新 |
| 检索不拖累业务库 | ngram 全文索引 + 拼音字段索引只建在这张表上，业务库 `travel` 不受影响 |
| 与 ES 解耦 | 不需要跑 ES 容器也能检索；ES 相关代码保留但不再被装配 |
| 换数据不动代码 | 表名与库名由 `APP_SEARCH_5A_SCHEMA` / `APP_SEARCH_5A_TABLE` 覆盖 |

## 表结构

`scenic_spot`

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | BIGINT | 主键 |
| `name` | VARCHAR(120) | 景区名，已剥离行政区前缀（「杭州市西湖区西湖风景区」→「西湖风景区」） |
| `full_name` | VARCHAR(200) | 名单原名，用于展示出处 |
| `province` / `city` / `district` | VARCHAR | 省 / 市 / 区县，从名称前缀解析 |
| `level` | VARCHAR(8) | 固定 `5A` |
| `rated_year` | SMALLINT | 评定年份 |
| `longitude` / `latitude` | DECIMAL(10,7) | 坐标 |
| `alias` | VARCHAR(200) | 拼音首字母串，`西湖风景区` → `xhfjq`，供 `xh` 命中 |
| `full_pinyin` | VARCHAR(200) | 名称全拼，`西湖风景区` → `xihufengjingqu`，供 `xihu`、`xixi` 命中 |
| `summary` | VARCHAR(500) | 省市区县拼接的副标题 |
| `source` | VARCHAR(200) | 来源标注 |

索引：`idx_spot_city`、`idx_spot_province`、`idx_spot_name`、`idx_spot_alias`、`idx_spot_pinyin`，以及
`FULLTEXT ftx_spot_name (name, full_name, city, province) WITH PARSER ngram`。

## 初始化

三个脚本在本目录，按顺序执行：

```bash
mysql -u root -p < 01-schema.sql     # 建库 + 建表 + 索引
mysql -u root -p < 02-data.sql       # 377 条数据
mysql -u root -p < 03-grant.sql      # 授权给应用账号（只给 SELECT）
```

或者用仓库里的一键脚本：

```powershell
.\travel-planner\scripts\init-5a-db.ps1
.\travel-planner\scripts\init-5a-db.ps1 -DbUser root -DbPassword 123456 -MySQLHome "D:\mysql-8.0.46"
```

Docker 起 MySQL 时，`travel-planner/docker/mysql/init/02-create-5a-database.sql` 会在首次初始化时自动建库并授权；数据仍需跑一次 `02-data.sql`（容器不会自动导入 166KB 的种子文件）。

## 后端怎么接的

| 层 | 文件 | 作用 |
|---|---|---|
| 配置 | `backend/src/main/resources/application-search.yml` | `app.search.tourism.schema/table`，默认 `sc_national_5a` / `scenic_spot` |
| 装配 | `tool/infrastructure/search/jdbc/TourismSearchConfiguration.java` | `@Primary` 覆盖 ES 与 Noop 实现 |
| 实现 | `tool/infrastructure/search/jdbc/JdbcTravelSearchFacade.java` | 中文走 `MATCH ... AGAINST`，字母走 `alias` / `full_pinyin` 前缀 |
| 接口 | `tool/api/SearchController.java` | `/api/v1/search/{suggest,attractions,correct,status}` |

酒店检索已从链路中移除：`POST /api/v1/search/hotels` 不再存在（404），前端搜索页只有景点一个页签。

## 检索行为

| 输入 | 走的路径 | 结果 |
|---|---|---|
| `西湖` | ngram 全文索引 + `LIKE` | 西湖风景区、瘦西湖风景区、惠州西湖旅游景区、西溪湿地旅游区 |
| `千岛湖` | 同上 | 千岛湖风景区 |
| `xixi` | `full_pinyin LIKE 'xixi%'` | 西溪湿地旅游区、西夏陵景区 |
| `xihu` | 同上 | 西湖风景区 |
| `xh` | `alias LIKE 'xh%'` | 西湖风景区、星湖旅游景区 |
| `西胡`（错别字） | 零命中后用首字包含匹配纠正 | `corrected=true`，建议「西湖风景区」 |

`GET /api/v1/search/status` 的 `available` 表示这张表能否查通；库没初始化时页面会显示「景区库当前不可用」。

## 数据更新

名单每年会变（新增、摘牌）。更新时：

1. 改 `01-schema.sql` 里的建表语句（如需加字段）
2. 重导 `02-data.sql`（脚本会 `DROP TABLE` 重建，重复执行安全）
3. 重启后端即可，无需改代码

`alias` / `full_pinyin` 两列是写入时生成的，重新导入后不会自动计算——如果是整表重灌，需要重新跑一次拼音回填（见 `D:\mysql-dev\add_pinyin.py`，或用 `pypinyin` 自行生成）。

## 数据从哪里来（重建流程）

`02-data.sql` 不是手写的，它由脚本从原始名单重建后导出：

| 步骤 | 命令 |
|---|---|
| 1. 保存原始名单 HTML | 把含 `<table>` 的名单页另存为 `sohu-raw.html` |
| 2. 重建数据 | `python travel-planner/scripts/rebuild-5a-dataset.py --html sohu-raw.html` |
| 3. 写回 MySQL | 上一步加 `--apply`（默认连 `127.0.0.1:3306` root） |
| 4. 导出 SQL | `python export_5a_sql.py`（导出 01 / 02 / 03 三个文件） |

`rebuild-5a-dataset.py` 的三个关键处理，改之前务必理解：

1. **表格是残缺 HTML**：每个省的首行才是 4 列（省份 / 数量 / 名称 / 年份），其余行只有
   2 列（名称 / 年份）。省份必须「向后继承」，否则会把景区名当成省份、进而把名字切坏
   （历史 bug：「青海湖风景区」被剥成「湖风景区」）。
2. **剥离行政区前缀有三道护栏**：剩下那段必须以景区类后缀收尾（`ends_with_site_suffix`）、
   去掉后缀后核心地名至少 2 字（`core_name_length`）、不能以单字地名后缀开头
   （`name_leftover`）。三者缺一就会切坏名字。
3. **全角归一**：原文混着全角符号，`norm()` 先把 `U+FF01`–`U+FF5E` 折回半角再匹配，
   否则「风景区」的「区」可能是全角码位、所有后缀判定都会落空。

`alias` / `full_pinyin` / `summary` 由 `with_pinyin()` 用 pypinyin 生成
（先 `pip install pypinyin`）。
