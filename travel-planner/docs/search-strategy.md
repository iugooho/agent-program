# 全文检索实现说明

> 对应 5A 景区库（MySQL `sc_national_5a.scenic_spot`，378 条）的检索链路：MySQL 全量/增量同步到
> Elasticsearch，后端 `ElasticsearchSearchFacade` 提供关键词检索、浏览、补全与向量语义检索。

## 1. 索引与 DB 一致性

同一条景区数据有两条进入 ES 的路，职责不同、字段口径必须一致：

| 链路 | 组件 | 说明 |
| --- | --- | --- |
| 全量重建 / 校验 | `travel-planner/scripts/reindex-5a-to-es.py` | 读 MySQL 全量写 ES；`--recreate` 会按脚本内 mapping 删索引重建；`--check` 只比对 DB 与 ES 的 id 集合，输出 `{"db":..,"es":..,"missingInEs":[..],"extraInEs":[..],"consistent":true}` |
| 增量 | `travel-planner/docker/canal-adapter/es7/attractions-n5a.yml` | MySQL binlog → canal-adapter → ES，`upsert: true`，SQL 里 `full_pinyin AS namePinyin`、`alias AS nameInitials`、`100 AS popularity`、`'attraction' AS category`，与脚本 `build_doc` 字段一一对应 |

- 运维顺序：库表结构/文档字段变化 → 改脚本 `build_index_body` / `build_doc` 与 canal SQL → 执行 `python reindex-5a-to-es.py --recreate --embed-endpoint http://127.0.0.1:8101/v1/embeddings --model BAAI/bge-small-zh-v1.5 --dims 512` → `--check` 确认 `consistent:true`。
- 脚本在用 `--recreate` 时对 404（索引尚不存在）做了容错，首次建索引可直接执行。
- 已知缺口：没有定时巡检任务，`--check` 需要人工或 CI 触发；canal-adapter 需单独容器部署，本地联调默认只跑脚本。

## 2. 深分页（search_after）

- 控制器/查询对象：`SearchQuery` 增加 `cursor` 分量（`String cursor`，可空），`hasCursor()` / `withCursor()`；`SearchResult` 增加 `nextCursor` 分量（最后一页为空字符串），保留旧构造以兼容调用方。
- `ElasticsearchSearchFacade` 在所有带 `from/size` 的检索 DSL 中加入稳定排序 tiebreaker（`popularity`/相关度之后用 `id` 或 `name.keyword` 兜底），当请求带 `cursor` 时改用 `search_after: [上次最后一条的 sort 值]`，不再传 `from`；响应解析最后一条命中的 `sort` 值回填 `nextCursor`。
- 前端 `SearchView.vue` 有「下一页」时把 `result.nextCursor` 存起来，请求下一页时带 `cursor`；`api/search.ts` 的 `SearchPayload` 已包含 `cursor?: string`。
- 限制：`from + size` 超过 `index.max_result_window`（默认 10000）的深翻页只认 cursor 路径；cursor 与 `keyword/city/mode` 等查询条件强绑定，换了条件要重新从第一页开始。

## 3. 分词器选型

索引 settings 中的分析器（与 `reindex-5a-to-es.py` 的 `build_index_body` 一致）：

| 分析器 / 过滤器 | 组成 | 用途 |
| --- | --- | --- |
| `cn_index_analyzer` | `ik_max_word` + `lowercase` + `pinyin_filter` | `name`、`fullName`、`summary` 字段的索引期分词（中文细粒度 + 拼音） |
| `cn_search_analyzer` | `ik_smart` + `lowercase` | 同一批字段的检索期分词（粗粒度，提高召回准确度） |
| `pinyin_analyzer` | `keyword` + `pinyin_filter` | `fullPinyin` / `namePinyin` 全拼字段 |
| `initials_index_analyzer` / `initials_search_analyzer` | `keyword` + `pinyin_filter(keep_first_letter)` + `edge_ngram` / `keyword` + `lowercase` | 首字母缩写索引/检索（`nameInitials`、`name.initials`） |
| `prefix_index_analyzer` / `prefix_search_analyzer` | `keyword` + `edge_ngram(1..20)` / `keyword` + `lowercase` | 前缀补全（`name.prefix`） |
| `edge_ngram_filter` | `min_gram=1, max_gram=20` | 前缀/首字母匹配 |
| `pinyin_filter` | `keep_original`、`keep_first_letter`、`keep_full_pinyin`、`limit_first_letter_length=16`、`remove_duplicated_term` | 拼音与首字母混合召回 |

- 插件依赖：`analysis-ik`、`analysis-pinyin`（`GET /_cat/plugins` 确认已安装）。
- 选型理由：5A 景区名以纯中文为主、用户常输入拼音/首字母（如 `xh` → 西湖），`ik` 负责中文分词、`pinyin` 负责拼音召回，两者组合在一个字段上，再用 `edge_ngram` 做前缀补全，避免额外引入 `completion` 字段的存储开销。

## 4. 相关性排序与字段类型

- 关键词模式（`mode=lexical`）：`bool.should` 组合——`multi_match`（`name^3`、`name.prefix^2`、`fullName^2`、`address`、`city`、`summary`，`best_fields`、`operator=and`）、全拼前缀 `fullPinyin^5`、`match_phrase name.pinyin^4`、首字母 `name.initials^2`、精确名 `name.keyword^6`；过滤条件 `city.keyword`、`category`、`tags`、价格区间；高亮字段 `name`/`summary` 用 `<em>` 包裹，前端按标签拆成 `<mark>` 渲染，不用 `v-html`。
- 浏览模式（无关键词）：按 `popularity` 降序 + `name.keyword` 升序 + `id` 兜底，保证分页顺序稳定。
- 语义模式（`mode=semantic`）：`knn` 字段为 `embedding`（`dense_vector`，`dims=512`，`similarity=cosine`，`index_options=int8_hnsw`），查询向量来自本地 BGE 服务 `BAAI/bge-small-zh-v1.5`（`http://127.0.0.1:8101/v1/embeddings`），`k` 与 `num_candidates` 按页大小放大，`similarity` 下限取 `app.search.es.semantic-min-score`（默认 `0.20`）；命中分数换算为 `(1+cos)/2` 后作为 `score` 返回，响应 `semantic=true`。
- 字段类型注意点：`name` 是 `text` + `name.keyword`/`name.prefix`/`name.pinyin`/`name.initials` 多子字段（不要把它当 keyword 用）；`city`/`province`/`district`/`level`/`category`/`sourceName` 是 `keyword`（过滤必须用 `.keyword` 或原字段的 keyword 类型，不要对它们做分词匹配）；`id` 是 `long`、`ratedYear`/`popularity` 是 `integer`、`latitude`/`longitude`/`rating`/`ticket` 是 `double`、`createTime` 是 `date`；`alias` 是 `keyword`，`summary`/`address` 是 `text`。
- 已知缺口：无关键词时相关度排序的 tiebreaker 依赖 `popularity`/`name.keyword`，若两者都相同会出现不稳定排序；`category=attraction` 目前只有 5A 景区一类，酒店/其他类目索引存在但检索入口只暴露景点。

## 5. 配置项

| 配置 | 默认 | 说明 |
| --- | --- | --- |
| `app.search.es.enabled` | `false` | `true` 用 ES 实现，`false` 退回 MySQL 全量 LIKE 检索 `JdbcTravelSearchFacade` |
| `app.search.es.uris` | `http://localhost:9200` | 多个逗号分隔；启动时经 `OutboundUrlPolicy` 校验 |
| `app.search.es.attraction-index` | `travel_attractions_n5a` | 与脚本/canal 的 `_index` 一致 |
| `app.search.es.semantic-enabled` | `true` | 仅在 `app.search.es.enabled=true` 时生效；两者都 `true` 才装配 `EmbeddingEncoder`。ES 关闭时不创建编码器，启动日志不会出现「向量编码器就绪」，语义开关走 MySQL 的词典意图扩展 |
| `app.search.es.embedding-endpoint` | 空 | 空则用本地确定性哈希编码（仅调试）；本地联调指向 `http://127.0.0.1:8101/v1/embeddings` |
| `app.search.es.embedding-dims` | `384`（本地联调配 `512`） | 必须与索引 `embedding.dims` 一致 |
| `app.search.es.semantic-min-score` | `0.20` | kNN 余弦下限 |

`travel-planner/.env.local`（本机文件，不入库）里可放本地联调值：`APP_SEARCH_ES_ENABLED=true`、`APP_SEARCH_ES_URIS=http://127.0.0.1:9200`、`APP_SEARCH_ES_ATTRACTION_INDEX=travel_attractions_n5a`、`APP_SEARCH_EMBEDDING_DIMS=512`、`APP_SEARCH_EMBEDDING_ENDPOINT=http://127.0.0.1:8101/v1`、`APP_SEARCH_EMBEDDING_MODEL=BAAI/bge-small-zh-v1.5`。新克隆的仓库没有 `.env.local`，默认 `app.search.es.enabled=false`，检索直接走 MySQL，不需要 ES / 向量服务；仓库内 `.run/backend-prod-mysql-jdk21.run.xml` 也不再强制打开 ES。

ES 开启但实例没起 / 网络不通 / 集群不健康时，`SearchFacadeConfiguration` 给 ES 实现外包了一层 `ResilientSearchFacade`：健康探测（`/_cluster/health`，结果缓存 10s）判定 ES 不可用，自动把联想、关键词检索、纠错、城市下拉转给 MySQL 直连实现 `JdbcTravelSearchFacade`，语义检索降级为词典意图扩展，检索页不会因为 ES 没起而变成空结果。

## 6. 相关测试

- `ElasticsearchSearchFacadeHttpTest`（11）：关键词/浏览/补全/`search_after` 深分页/语义 kNN 的 DSL 与响应解析。
- `ResilientSearchFacadeTest`（4）：ES 不可用时转兜底、ES 健康时走 ES、探测结果缓存、探测抛异常按不可用处理。
- `EmbeddingEncoderTest`（8）、`EmbeddingParityTest`：远程 embedding 与回退编码一致性。
- `SearchControllerTest` 等接口测试：`/api/v1/search/{attractions,suggest,status,cities,correct}` 的权限与响应结构。
