# 全国 5A 级景区检索库（sc_national_5a）

搜索页 `/search` 的联想、检索、纠错直接读取本 MySQL schema 的唯一事实表 `scenic_spot`。它与业务库 `travel` 位于同一 MySQL 8 实例，不需要 Elasticsearch、Canal 或向量服务。

## 表结构

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `id` | BIGINT | 自增主键 |
| `name` / `full_name` | VARCHAR | 景区常用名与名单原名 |
| `province` / `city` / `district` | VARCHAR | 行政区 |
| `level` / `rated_year` | VARCHAR / SMALLINT | 5A 等级与评定年份 |
| `longitude` / `latitude` | DECIMAL(10,7) | 坐标 |
| `alias` / `full_pinyin` | VARCHAR | 拼音首字母与全拼，用于 `xh`、`xihu` 等搜索 |
| `summary` / `source` | VARCHAR | 副标题和来源 |

索引含城市、省、名称、别名、全拼，以及 MySQL 8 的 `FULLTEXT ftx_spot_name (...) WITH PARSER ngram`。

## 初始化

- **Docker 主栈（自动）**：`docker compose up -d --build`。首次空卷执行 `docker/mysql/init/01-create-databases.sql` 建 `travel`、`tripstar_agent` 并授权，再执行 `02-create-5a-database.sql` 建 `sc_national_5a`、表和 377 条数据。已存在的数据卷不会重跑 init。
- **已有本机 MySQL**：先建 `sc_national_5a`，再把 `01-schema.sql`、`02-data.sql` 导入该库；`03-grant.sql` 的账号密码按本机设置，不要提交真实密码。项目统一用 `travel-planner/.env.local` 的 `DB_USERNAME` / `DB_PASSWORD`，不需要单独的搜索服务配置。
- `docker/mysql/init/02-create-5a-database.sql` 由 `scripts/build-mysql-init.py` 从 `01-schema.sql`、`02-data.sql`、`03-grant.sql` 生成，不手改生成物。

## 后端使用

| 层 | 位置 | 作用 |
| --- | --- | --- |
| 配置 | `backend/src/main/resources/application-search.yml` | `app.search.tourism.schema/table`，默认 `sc_national_5a.scenic_spot` |
| 装配 | `tool/infrastructure/search/jdbc/TourismSearchConfiguration.java` | 唯一装配 `JdbcTravelSearchFacade` |
| 实现 | `JdbcTravelSearchFacade.java` | 中文 `MATCH ... AGAINST`，拼音走 `alias/full_pinyin` 前缀，错字按首字包含纠正 |
| 第二检索入口 | `tool/infrastructure/search/MySqlSearchService.java` | 业务主库 `attractions`/`hotels` 的 MySQL FULLTEXT，供工具调用；不维护外部索引 |
| 接口 | `tool/api/SearchController.java` | `/api/v1/search/{suggest,attractions,correct,status}` |

输入 `西湖` 命中杭州西湖等；`xihu`/`xh` 从全拼/首字母命中；错别字 `西胡` 会得到纠正建议。`GET /api/v1/search/status` 的 `available` 表示表是否可查。
