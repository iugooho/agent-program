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

### 路径一：Docker 起库（推荐，全自动）

```bash
cd travel-planner
docker compose -f docker-compose.db.yml up -d mysql
```

`docker/mysql/init/` 下的两个脚本会在**首次初始化**（数据目录为空）时按序执行：

| 脚本 | 内容 |
|---|---|
| `01-create-databases.sql` | 建 `travel` / `travel_tp`，授 `travel` 账号 |
| `02-create-5a-database.sql` | 建 `sc_national_5a` + 建表 + **377 条数据** + 授权 |

即 `docker compose up` 之后 `scenic_spot` 就有 377 行，不需要再手工灌数据。
`02-create-5a-database.sql` 是 `01-schema.sql` + `02-data.sql` + `03-grant.sql` 的合并产物，
由 `scripts/build-mysql-init.py` 生成，改那三份之后要重新生成一次。

数据目录已经存在的卷不会重跑 init 脚本——那种情况走路径二。

### 路径二：宿主机已有 MySQL

三个脚本在本目录，按顺序执行：

```bash
mysql -u root -p < 01-schema.sql     # 建库 + 建表 + 索引
mysql -u root -p < 02-data.sql       # 377 条数据
mysql -u root -p < 03-grant.sql      # 建账号（如需要）+ 授权 SELECT
```

或者用仓库里的一键脚本：

```powershell
.\travel-planner\scripts\init-5a-db.ps1
.\travel-planner\scripts\init-5a-db.ps1 -DbUser root -DbPassword 123456 -MySQLHome "D:\mysql-8.0.46"
.\travel-planner\scripts\init-5a-db.ps1 -AppUser travel -AppPassword 'Travel@123456'
```

`03-grant.sql` 会先查 `mysql.user` 再决定 `CREATE USER` 还是只 `GRANT`：
账号已存在时**不会**改密码（否则会覆盖你设好的密码），不存在时才按 `-AppPassword` 建。
这样在宿主机上跑不会撞 MySQL 8 的 `ERROR 1410 You are not allowed to create a user with GRANT`。

### 路径三：要 ES 的语义检索

前面两步只让**关键词检索**可用。语义检索（前端「智能搜索」开关）需要 ES 里有向量：

```bash
cd travel-planner
docker compose -f docker-compose.search.yml up -d elasticsearch   # 等 health 变 green
python scripts/bootstrap-search.py                                # 建索引 + 灌 377 条 + 算 384 维向量
```

`bootstrap-search.py` 会先检查 MySQL 有没有数据、ES 有没有装 `analysis-ik` 与
`analysis-pinyin`，缺什么就提示先补什么；确认无误后转调 `reindex-5a-to-es.py` 完成导入，
最后读 `_mapping` 确认 `embedding` 是 `dense_vector`，据此打印「智能搜索开关可用/不可用」。

| 参数 | 作用 |
|---|---|
| （无参数） | 缺什么补什么，索引已存在时做增量覆盖写 |
| `--recreate` | 删索引重建后全量导入 |
| `--embed-with hash` | 默认；本地确定性哈希，零依赖，与 Java `EmbeddingEncoder` 逐位一致 |
| `--embed-with remote --endpoint URL --api-key KEY` | 接真 embedding 模型（语义质量更好） |
| `--skip-es` | 只检查 MySQL，不碰 ES |

没接真 embedding 时，`local-hash` 只让「字面相近」的文本聚拢，「历史文化古迹」这类纯抽象词
仍然搜不到——这是兜底方案的边界，不是 bug。

### Docker 起 MySQL 时自动就绪的边界

`docker/mysql/init/02-create-5a-database.sql` 已经包含建表与 377 条数据，容器首次初始化后
景区表开箱可用；但**ES 索引和向量不会自动出现**，语义检索仍需跑一次
`scripts/bootstrap-search.py`。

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
