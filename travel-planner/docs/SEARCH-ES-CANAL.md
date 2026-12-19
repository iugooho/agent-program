# 全文检索（Elasticsearch + Canal）部署与验证

> **现状说明（较本文更新的部分以 [`search-strategy.md`](search-strategy.md) 为准）**：
> - 本文写于旧版 `travel.attractions` / `travel.hotels` 双索引时期；当前主力索引是 `travel_attractions_n5a`，
>   源表为独立 5A 景区库 `sc_national_5a.scenic_spot`（378 条），字段/分析器/语义向量维度和 `search_after` 深分页见 `search-strategy.md`。
> - 全量重建与一致性巡检脚本：`scripts/reindex-5a-to-es.py`（`--recreate` / `--check`）；增量同步配置：`docker/canal-adapter/es7/attractions-n5a.yml`。
> - 本地向量服务：`scripts/embed-server.py`（BGE `BAAI/bge-small-zh-v1.5`，512 维，端口 8101）。
> - 下文关于 ES 安装、IK/拼音插件、容器与网络的部分仍然适用。

面向对象：需要在本机或服务器上把「MySQL → ES」检索链路跑起来的人。
覆盖范围：ES 与中文插件安装、两个索引的 mapping 设计、Canal Server + canal-adapter 的配置要点、后端检索接口、完整验证清单、已知限制。

---

## 1. 为什么是这条链路

`travel-planner` 原来用 MySQL `FULLTEXT ... WITH PARSER ngram` 做中文检索（`MySqlSearchService`），
只能返回 `List<Long>`，做不了高亮、联想、纠错。因此新增一条独立的检索通道：

```
写路径（业务库为准，检索库可重建）
  MySQL travel.attractions / travel.hotels
      │ binlog（ROW 格式）
      ▼
  canal-server（伪装成 slave 消费 binlog）
      │ TCP 11111
      ▼
  canal-adapter（DML → ES DSL）
      ▼
  Elasticsearch 8.15.3（travel_attractions / travel_hotels）

读路径（后端只读 ES，ES 挂了自动降级）
  前端 → /api/v1/search/* → SearchFacade → ES
```

两条路径互不阻塞：**ES 写失败不影响业务事务**，ES 挂了 `NoopSearchFacade` 兜底返回空结果而不是 500。
`MySqlSearchService` 保留不动，仍是 `SearchService` 接口的 `@Primary` 实现，供工具层内部按 ID 检索用；
新的 `SearchFacade` 是给前端检索页用的、能返回高亮与纠错建议的门面。

---

## 2. 环境准备

### 2.1 容器与网络

| 组件 | 镜像 / 版本 | 端口 | 容器名 |
| --- | --- | --- | --- |
| Elasticsearch | `elasticsearch:8.15.3` | 9200 | `travel-es` |
| Canal Server | `canal/canal-server:v1.1.8` | 11111 / 11112 | `travel-canal-server` |
| Canal Adapter | 自建镜像 `canal/canal-adapter:1.1.8` | 8081 | `travel-canal-adapter` |

三个容器必须在同一 docker network 上，否则按容器名互相访问会 `UnknownHostException`：

```bash
docker network create travel-es-net
```

### 2.2 国内镜像站可用性（实测结论）

`registry-1.docker.io` 直连超时。实测清单：

| 镜像站 | ES | canal-server | canal-adapter |
| --- | --- | --- | --- |
| `docker.m.daocloud.io` | 可用 | 可用 | **不在白名单** |
| `docker.1ms.run` | 可用 | 可用 | 无该镜像 |
| `docker.1panel.live` | — | — | 不在白名单 |
| `hub.rat.dev` / `dockerpull.org` / `docker.unsee.tech` / `docker.ketches.cn` | 不可用 | 不可用 | 不可用 |

所以 **canal-adapter 只能自建**，见第 5 节。

拉取与重命名：

```bash
docker pull docker.m.daocloud.io/library/elasticsearch:8.15.3
docker tag  docker.m.daocloud.io/library/elasticsearch:8.15.3 elasticsearch:8.15.3

docker pull docker.m.daocloud.io/canal/canal-server:v1.1.8
docker tag  docker.m.daocloud.io/canal/canal-server:v1.1.8 canal/canal-server:v1.1.8

docker pull docker.m.daocloud.io/library/eclipse-temurin:8-jre
docker tag  docker.m.daocloud.io/library/eclipse-temurin:8-jre eclipse-temurin:8-jre
```

### 2.3 启动 ES

```bash
docker run -d --name travel-es \
  --network travel-es-net -p 9200:9200 \
  -e "discovery.type=single-node" \
  -e "xpack.security.enabled=false" \
  -e "ES_JAVA_OPTS=-Xms768m -Xmx768m" \
  elasticsearch:8.15.3
```

### 2.4 装中文分词与拼音插件

`analysis-ik`（中文分词）与 `analysis-pinyin`（拼音）必须**版本与 ES 完全一致**：

```bash
docker exec travel-es bin/elasticsearch-plugin install --batch \
  https://get.infini.cloud/elasticsearch/analysis-ik/8.15.3
docker exec travel-es bin/elasticsearch-plugin install --batch \
  https://get.infini.cloud/elasticsearch/analysis-pinyin/8.15.3
docker restart travel-es
```

或直接跑 `docker/es/install-plugins.sh`。验证：

```bash
curl -X POST "http://localhost:9200/_cat/plugins?v"
```

> 插件装在容器内 `/usr/share/elasticsearch/plugins`，容器删除即丢失。要长期保留就把该目录挂 volume。

---

## 3. 索引设计

### 3.1 分析器

| 名称 | 定义 | 用途 |
| --- | --- | --- |
| `cn_index_analyzer` | `ik_max_word` + `lowercase` + `pinyin_filter` | 主字段索引：中文粗粒度 + 逐字拼音 |
| `cn_search_analyzer` | `ik_smart` + `lowercase` | 主字段检索 |
| `prefix_index_analyzer` | `keyword` + `lowercase` + `edge_ngram(1..20)` | `name.prefix`：中文前缀联想 |
| `prefix_search_analyzer` | `keyword` + `lowercase` | `name.prefix` 检索侧（不切分，保证整串前缀匹配） |
| `pinyin_analyzer` | `keyword` + `lowercase` + `pinyin_filter` | `name.pinyin`：**整词**拼音（`西溪湿地` → `xixishidi`） |
| `initials_index_analyzer` | `keyword` + `initials_filter` + `edge_ngram_filter` | `name.initials`：首字母（`西溪湿地` → `x`/`xx`/`xxs`/`xxsd`） |
| `initials_search_analyzer` | `keyword` + `initials_filter` | 首字母检索侧 |

`initials_filter` 是 pinyin 插件的另一种配置：

```json
{
  "type": "pinyin",
  "keep_first_letter": true,
  "keep_separate_first_letter": true,
  "keep_full_pinyin": false,
  "keep_joined_full_pinyin": false,
  "keep_original": false,
  "limit_first_letter_length": 32,
  "lowercase": true,
  "remove_duplicated_term": false
}
```

关键取舍：**中文前缀、整词拼音、首字母分成三个独立字段**。
早期想用一个字段全包（`ik_max_word` + pinyin），实测 `pinyin_filter` 在大字段上会额外产出
`xi`/`hu`/`xihu` 这些游离 token，与文档里的单字拼音同位置冲突，检索全乱。拆开后每个字段职责单一：

```bash
# 中文前缀
curl -X POST "http://localhost:9200/travel_attractions/_analyze" \
  -H "Content-Type: application/json" -d '{"analyzer":"prefix_index_analyzer","text":"西溪湿地"}'
#   → 西 | 西溪 | 西溪湿 | 西溪湿地

# 整词拼音
curl -X POST "http://localhost:9200/travel_attractions/_analyze" \
  -H "Content-Type: application/json" -d '{"analyzer":"pinyin_analyzer","text":"西溪湿地"}'
#   → x | xi | 西溪湿地 | xixishidi | xxsd | s | shi | d | di

# 首字母前缀
curl -X POST "http://localhost:9200/travel_attractions/_analyze" \
  -H "Content-Type: application/json" -d '{"analyzer":"initials_index_analyzer","text":"西溪湿地"}'
#   → x | x | xx | xxs | xxsd | x | s | d
```

> 为什么 `name.prefix` 里没有拼音：它是 `keyword` + `edge_ngram`，只对名称原文产前缀。
> `suggest?q=xh` 早期返回空就是这个原因 —— 必须在 `initials_search_analyzer` 里先把 `xh`
> 归约成首字母串，再去匹配 `name.initials`。

### 3.2 字段清单（`travel_attractions`，20 个）

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `id` | long | MySQL 主键 |
| `name` | text（`cn_index_analyzer`） | 景点名 |
| `name.prefix` | text（edge_ngram） | 中文前缀联想 |
| `name.pinyin` | text（`pinyin_analyzer`） | 整词拼音 |
| `name.initials` | text（initials + edge_ngram） | 首字母 |
| `name.keyword` | keyword | 精确匹配 |
| `city` / `city.keyword` | text / keyword | 城市，过滤用 keyword |
| `address` | text | 地址（高亮来源之一） |
| `category` | keyword | 分类 |
| `tags` | text | 标签（检索用） |
| `tagsFlat` | keyword | 标签原文 JSON 串，`wildcard` 过滤用 |
| `openInfo` / `reservationNote` / `closedNotice` | text（`index:false`） | 仅存储，不索引 |
| `playDuration` | keyword | 建议游玩时长 |
| `ticket` | scaled_float(100) | 门票价，避免浮点误差 |
| `reservationRequired` | boolean | 是否需预约 |
| `latitude` / `longitude` | double | 坐标 |
| `sourceId` / `sourceName` | keyword | 数据来源 |
| `createTime` / `updateTime` | date | 兼容 `yyyy-MM-dd HH:mm:ss` 与 ISO |

`travel_hotels` 17 个字段，差异：`location`（位置描述文字）、`pricePerNight`、`score`、
`facilities`、`recommendReason`、`bookingUrl`。

### 3.3 `tags` 为什么多一个 `tagsFlat`

MySQL 里 `tags` 是 JSON 列（`["寺庙","5A"]`）。canal-adapter 写 ES 时会把整个 JSON
序列化成一个**字符串** `"[\"寺庙\", \"5A\"]"`，永远不会是数组。所以：

- `tags`（text）负责检索：`ik_max_word` 能把 JSON 串里的中文切出来，搜「寺庙」能命中；
- `tagsFlat`（keyword）负责过滤：值就是那段原文，用 `wildcard: "*寺庙*"` 做包含匹配。

代价是 `wildcard` 不走倒排，数据量大时要换成「标签关系表 / 多值字段」的方案。

### 3.4 建索引

```bash
curl -X PUT "http://localhost:9200/travel_attractions" \
  -H "Content-Type: application/json" \
  --data-binary "@travel-planner/docker/es/attractions-index.json"
curl -X PUT "http://localhost:9200/travel_hotels" \
  -H "Content-Type: application/json" \
  --data-binary "@travel-planner/docker/es/hotels-index.json"
```

或跑 `docker/es/create-indices.sh`（插件缺失时会自动降级成 `standard` 分词器版本，此时拼音与首字母联想不可用）。

> **必须用 `--data-binary "@文件"`**。PowerShell 里把中文 JSON 内联进命令行会被 GBK 破坏，
> 表现是索引里出现 `æ¹–` 这类乱码，且 `_analyze` 结果全是单字节。

---

## 4. MySQL 与 Canal Server

### 4.1 MySQL 必须开 binlog

`my.ini` 里确认：

```ini
log_bin = ON
binlog_format = ROW
binlog_row_image = FULL
server_id = 1
```

改完重启 MySQL 后 `SHOW VARIABLES LIKE 'binlog_format'` 应为 `ROW`。

### 4.2 建 canal 同步账号

```sql
CREATE USER 'canal'@'%' IDENTIFIED BY 'canal123456';
GRANT SELECT, REPLICATION SLAVE, REPLICATION CLIENT ON *.* TO 'canal'@'%';
GRANT SELECT, SHOW VIEW ON travel.* TO 'canal'@'%';
FLUSH PRIVILEGES;
```

### 4.3 Canal Server 配置

`docker/canal-server/canal.properties` 关键项：

```properties
canal.serverMode = tcp
canal.destinations = travel
```

`docker/canal-server/travel-instance.properties` 关键项：

```properties
canal.instance.master.address = host.docker.internal:3306
canal.instance.dbUsername = canal
canal.instance.dbPassword = canal123456
canal.instance.filter.regex = travel\\.attractions,travel\\.hotels
canal.instance.tsdb.enable = false
```

> **`canal.instance.tsdb.enable` 必须是 `false`**。设成 `true` 时 canal 用 polardbx druid
> 解析 MySQL 8 的 `CHECK` 约束，`MemoryTableMeta.snapshot` 会抛 NPE
> （`SQLASTOutputVisitor.visit:6029` ← `SQLCheck.accept0`），实例起不来。
> 代价：重启后从当前位点开始消费，不回补停机期间的数据 —— 停机数据用一次全量 ETL 补。

启动：

```bash
docker run -d --name travel-canal-server --network travel-es-net \
  -p 11111:11111 -p 11112:11112 \
  --add-host host.docker.internal:host-gateway \
  -v "$PWD/docker/canal-server/canal.properties:/home/admin/canal-server/conf/canal.properties" \
  -v "$PWD/docker/canal-server/travel-instance.properties:/home/admin/canal-server/conf/travel/instance.properties" \
  canal/canal-server:v1.1.8
```

> 挂载配置**不要加 `:ro`**，容器启动脚本会 `chown`，只读会报 `Read-only file system`。

日志里出现下面这行说明已连上 binlog：

```
find start position successfully, EntryPosition[included=false,journalName=binlog.000029,...],
the next step is binlog dump
```

---

## 5. canal-adapter（自建镜像）

### 5.1 为什么自建

官方 `canal/canal-adapter` 在 daocloud / 1panel 都不在白名单，aliyun 需认证。
只能下 tarball 自建。

**下载地址**（GitHub 直连只有 20–40KB/s，278MB 要 2 小时）：

```
https://ghfast.top/https://github.com/alibaba/canal/releases/download/canal-1.1.8/canal.adapter-1.1.8.tar.gz
```

实测 400KB/s，12 分钟下完。文件应 **291072978 字节**，`tar -tzf` 能列出 125 个条目。
**下载中断的包会 `Truncated input file`，必须重下**。放到 `docker/canal-adapter/` 下（已被 `.gitignore` 忽略）。

### 5.2 Dockerfile 的两个坑

```dockerfile
FROM eclipse-temurin:8-jre
ENV CANAL_HOME=/opt/canal-adapter LANG=C.UTF-8 TZ=Asia/Shanghai
WORKDIR /opt
COPY canal.adapter-1.1.8.tar.gz* /tmp/
RUN mkdir -p "$CANAL_HOME" \
 && tar -xzf /tmp/canal.adapter-1.1.8.tar.gz -C "$CANAL_HOME" \
 && chmod +x "$CANAL_HOME"/bin/*.sh
ENTRYPOINT ["/bin/sh","-c","exec java -Xms512m -Xmx1g \
  -Djava.awt.headless=true -Djava.net.preferIPv4Stack=true -Dfile.encoding=UTF-8 \
  -DappName=canal-adapter -classpath \"conf:lib/*\" \
  com.alibaba.otter.canal.adapter.launcher.CanalAdapterApplication"]
```

1. **tarball 解开后没有顶层目录**，`bin/conf/lib/logs/plugin` 直接落在当前目录。
   写成 `mv /opt/canal.adapter-1.1.8 $CANAL_HOME` 会 `mv: cannot stat`。
2. **不能用自带 `bin/startup.sh`**。它把 java 用 `&` 丢后台且 `1>>/dev/null 2>&1`，
   容器 PID 1 立刻退出 → 不停 `Restarting`，日志刷
   `THE PARAMETERS MUST BE TWO OR LESS.PLEASE CHECK AGAIN.`。
   必须自己前台 `exec java`。

构建：

```bash
docker build -t canal/canal-adapter:1.1.8 ./travel-planner/docker/canal-adapter
```

### 5.3 `application.yml` 三个必填项

```yaml
canal.conf:
  mode: tcp
  consumerProperties:
    canal.tcp.server.host: travel-canal-server:11111   # 容器名，不是 canal-server
  srcDataSources:
    defaultDS:
      url: jdbc:mysql://host.docker.internal:3306/travel?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false
      username: canal
      password: canal123456
  canalAdapters:
    - instance: travel
      groups:
        - groupId: g1
          outerAdapters:
            - name: es7
              key: es7                                  # ← mapping 里要引用这个 key
              hosts: http://travel-es:9200
              properties:
                cluster.name: docker-cluster
                es.version: es7
```

> **`srcDataSources` 必须是 `canal.conf` 的直接子节点**，与 `mode`、`canalAdapters` 同级。
> 写成嵌套更深的层级时 Spring 绑定拿不到，`DatasourceConfig.DATA_SOURCES` 为空，
> `ESAdapter.addSyncConfigToCache` 第 137 行会抛 `RuntimeException("No data source found: defaultDS")`。

### 5.4 mapping 文件（`conf/es7/attractions.yml`）

```yaml
dataSourceKey: defaultDS
outerAdapterKey: es7          # ← 缺这行整个同步链路静默失效
destination: travel
groupId: g1
esMapping:
  _index: travel_attractions
  _id: id
  upsert: true
  sql: "SELECT a.id, a.name, a.city, a.address, a.category,
               a.play_duration AS playDuration, a.ticket,
               a.tags, a.tags AS tagsFlat, a.latitude, a.longitude,
               a.source_id AS sourceId, a.source_name AS sourceName
        FROM attractions a"
  commitBatch: 100
```

四个实际踩过的坑：

1. **必须写 `outerAdapterKey: es7`**，与 `application.yml` 里 `outerAdapters[].key` 完全一致。
   缺这行 `ESAdapter.addConfig` 会走到 `ESAdapter.java:56 iconst_0; ireturn` 返回 false，
   `FileName2KeyMapping` 不登记，于是 `/etl/...` 全部返回 `Task not found`、`/count` 直接 NPE。
2. **不要写 `objFields`**。`objFields: {tags: "{tags}"}` 实测会让 `tags` 整列变 null。
3. **SQL 里的列必须在表里真实存在**。`attractions` 没有 `suggest` 列，写了就是
   `Unknown column 'a.suggest' in 'field list'`；`hotels` 没有 `facilities` 列（设施在 `tags` 里）。
4. **`hotels.yml` 与 `attractions.yml` 的 tags 处理必须一致**：都投 `a.tags, a.tags AS tagsFlat`。

### 5.5 启动 adapter

```bash
docker run -d --name travel-canal-adapter --restart unless-stopped \
  --network travel-es-net -p 8081:8081 \
  --add-host host.docker.internal:host-gateway \
  --mount "type=bind,source=D:/.../travel-planner/docker/canal-adapter,target=/opt/canal-adapter/conf" \
  canal/canal-adapter:1.1.8
```

> **用 `--mount` 而不是 `-v`**。PowerShell 里 `-v "$PWD\a:/x" -v "$PWD\b:/y"` 会因为反斜杠
> 被当成单字符串，两个挂载合并成一个，`docker inspect` 里 source 和 destination 糊在一起。
>
> 挂载整个 `docker/canal-adapter` 目录，镜像 entrypoint 会把其中的 `es7/` 复制到 `/opt/conf/es7`。

启动成功标志（真实日志在 `/opt/logs/adapter/adapter.log`，不是 `logs/`）：

```
Load canal adapter: es7 succeed
Start adapter for canal-client mq topic: travel-g1 succeed
=============> Subscribe destination: travel succeed <=============
Started CanalAdapterApplication in 33.263 seconds
```

### 5.6 改配置后必须重启

热加载日志会打印 `Change a es mapping config: attractions.yml of canal adapter`，
但 `esSyncConfig` 实际不替换 —— `/etl` 用的还是旧 SQL。改完一律：

```bash
docker restart travel-canal-adapter
```

---

## 6. 后端检索接口

### 6.1 开关

`application-search.yml`：

```yaml
app:
  search:
    es:
      enabled: ${APP_SEARCH_ES_ENABLED:false}
      uris: ${APP_SEARCH_ES_URIS:http://localhost:9200}
      index-prefix: ${APP_SEARCH_ES_INDEX_PREFIX:travel_}
      timeout: ${APP_SEARCH_ES_TIMEOUT:3s}
```

`enabled=false` 时装 `NoopSearchFacade`（接口正常返回空结果）；`true` 时装
`ElasticsearchSearchFacade`。装配用 `@ConditionalOnProperty` + `@ConditionalOnMissingBean` 互斥。

不用 ES Java Client，用手写 DSL + JDK `HttpClient`：省掉 20MB 依赖，也让 DSL 在代码里一眼可见。

### 6.2 五个端点

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| GET | `/api/v1/search/status` | `tool.attraction` | ES 是否可用 |
| GET | `/api/v1/search/suggest?q=&limit=` | `tool.attraction` | 联想（中文 / 全拼 / 首字母） |
| POST | `/api/v1/search/attractions` | `tool.attraction` | 景点检索（关键词 + 城市 + 标签 + 价区间 + 高亮） |
| POST | `/api/v1/search/hotels` | `tool.hotel` | 酒店检索 |
| GET | `/api/v1/search/correct?term=` | `tool.attraction` | 错别字纠错 |

### 6.3 三个查询的关键设计

**联想（suggest）** 走四路召回（`ElasticsearchSearchFacade#prefixSuggest`）：

```json
{"bool":{"should":[
  {"match_phrase_prefix":{"name.prefix":{"query":"q","boost":2.0}}},
  {"match_phrase_prefix":{"name.pinyin":{"query":"q","boost":2.0}}},
  {"match":{"name.initials":{"query":"q","boost":1.5}}},
  {"term":{"name.keyword":{"value":"q","boost":5.0}}}
],"minimum_should_match":1}}
```

首字母这路**必须用 `match` 不能用 `match_phrase`**：`initials_search_analyzer` 会把 `xh`
切成 `x`/`xh`/`h` 三个 token，`match_phrase` 要求位置连续且整串命中，实测返回 0 条。

**主检索** 的 `multi_match.fields` 是 `name^3, name.pinyin^3, name.prefix^2, tags^2, address, city`，
`fuzziness: AUTO`。整词拼音必须在列表里，否则 `{"keyword":"xixi"}` 查不到「西溪湿地」。

**标签过滤**用 `wildcard` 而不是 `terms`（原因见 3.3）：

```json
{"bool":{"should":[{"wildcard":{"tagsFlat":"*寺庙*"}},{"wildcard":{"tagsFlat":"*5A*"}}],
         "minimum_should_match":1}}
```

**纠错（correct）** 分两步，两步都有各自的陷阱：

第一步「原词是否已收录」，纯拉丁串与中文走不同判据：

```java
boolean latin = normalized.chars().allMatch(c -> c < 128);
if (latin) {
    // 拼音整词 + 完整名称 + 首字母整串相等
    exactClauses.add(Map.of("term", Map.of("name.pinyin", normalized)));
    exactClauses.add(Map.of("term", Map.of("name.keyword", normalized)));
    exactClauses.add(Map.of("match_phrase", Map.of("name.initials", normalized)));
} else {
    // 中文：前缀短语 + 拼音 + 主字段 + keyword
    exactClauses.add(Map.of("match_phrase", Map.of("name.prefix", normalized)));
    ...
}
```

- 为什么拉丁串不能碰 `name.prefix`：`edge_ngram` 会对**任意**长度串产出 1..20 的前缀，
  `xihuuu` 会命中 `xihu` 那一侧，于是任何拼写都不算错。
- 为什么首字母用 `match_phrase` 而不是 `match`：`match` 会把长串切出的短 token 与文档的
  短 token 配对，`zzzzzzzz` 能命中任何含 `z` 的景点（实测命中「同步验证景点B」，
  `_explain` 显示 `weight(Synonym(name.pinyin:z name.pinyin:zzzzzzzz) in 10)`）。

第二步 fuzzy 兜底，只查 `name.pinyin` 与 `name.keyword`，并加分数门槛：

```java
"fields", List.of("name.pinyin^5", "name.keyword^3"),
"fuzziness", "AUTO:4,8",       // 短词 1 次编辑，中词 2 次
"prefix_length", 1,
"type", "most_fields"
// body 级 "min_score": CORRECT_MIN_SCORE = 14.0
```

`min_score` 的值是实测标定的，必须放 **body 顶层**，放 `multi_match` 内部不生效。

标定过程：联调期库里有一批探针数据（`同步验证景点B`、`CanalSyncProbeA` 这类名字带随机字母的行），
那些行把噪音分数顶到了 13.3 分左右，于是先取了 14.0。清掉探针行、换成 6 条真实演示数据后重测：

| 词 | 性质 | fuzzy 最高分 | 结论 |
|---|---|---|---|
| `xihuuu` | 真拼错（多打一个 u） | 12.15 → 西湖风景名胜区 | 应纠 |
| `xihuu` | 少一个 u | 12.15 → 西湖风景名胜区 | 应纠 |
| `zzzz` | 无意义 | < 5 | 不纠 |
| `hhh` | 无意义 | < 5 | 不纠 |

真实数据下噪音只有 3～5 分，14.0 会把真拼错一起拦掉（`xihuuu` 直接返回 `corrected=false`）。
最终定为 **`CORRECT_MIN_SCORE = 10.0`**：真命中 12.15 过线，噪音 5 以下被拦。
换数据源或换索引后要重新标定这一个常量。

---

## 7. 验证清单

### 7.1 数据准备

`hotels` 表原本是空表，先灌演示数据（否则酒店检索只能验证到 total=0）：

```bash
mysql -u travel -p travel -e "source travel-planner/docker/es/seed-hotels.sql"
```

### 7.2 ES 侧

```bash
curl "http://localhost:9200/_cat/plugins?v"
curl "http://localhost:9200/_cat/indices?v&h=index,health,docs.count,pri.store.size"
# 三个分析器的 _analyze 见 3.1
```

### 7.3 同步链路

```bash
# 全量导入
curl -X POST "http://localhost:8081/etl/es7/attractions.yml" \
  -H "Content-Type: application/json" -d '{"sql":"SELECT ... FROM attractions a"}'
#   → {"succeeded":true,"resultMessage":"导入ES 数据：20 条"}

curl -X POST "http://localhost:8081/etl/es7/hotels.yml" \
  -H "Content-Type: application/json" -d '{"sql":"SELECT ... FROM hotels h"}'
#   → {"succeeded":true,"resultMessage":"导入ES 数据：3 条"}

# 增量：MySQL 里改一行，看 ES 是否跟着变
# 1) INSERT → ES count +1，能按新名称搜到
# 2) UPDATE city → ES 里 city 字段已更新
# 3) DELETE  → ES hits=0，count 回落
curl "http://localhost:9200/travel_attractions/_count"
```

adapter 日志里应能看到 `ESSyncService - DML: {...完整行数据...}`。

### 7.4 后端接口

```bash
TOKEN=...   # 用 admin 账号登录拿 accessToken（本地 MySQL 只有 admin，demo 已被删）

curl -H "Authorization: Bearer $TOKEN" "http://localhost:8080/api/v1/search/status"
curl -H "Authorization: Bearer $TOKEN" "http://localhost:8080/api/v1/search/suggest?q=千"
curl -H "Authorization: Bearer $TOKEN" "http://localhost:8080/api/v1/search/suggest?q=xh"
curl -H "Authorization: Bearer $TOKEN" "http://localhost:8080/api/v1/search/suggest?q=xixi"

curl -X POST -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"keyword":"千岛湖","page":1,"size":2}' \
  "http://localhost:8080/api/v1/search/attractions"

curl -H "Authorization: Bearer $TOKEN" "http://localhost:8080/api/v1/search/correct?term=xihuuu"
```

实测通过的行为矩阵：

| 输入 | 结果 | 说明 |
| --- | --- | --- |
| `suggest?q=千` | 千岛湖 | 中文前缀 |
| `suggest?q=xi` | 西溪湿地 | 全拼前缀 |
| `suggest?q=xixi` | 西溪湿地 | 全拼整词 |
| `suggest?q=xh` | 西溪湿地 | 首字母前缀 |
| `suggest?q=xxsd` | 西溪湿地 | 首字母整串 |
| `suggest?q=qdh` / `qian` | 千岛湖 | 首字母 / 全拼 |
| `search {"keyword":"千岛湖"}` | total=2，高亮 `<em>千岛湖</em>`，score 9.9 | 中文检索 |
| `search {"keyword":"xixi"}` | total=2 | 拼音检索 |
| `search {"keyword":"西湖"}` | total=4，高亮命中 address | 地址也参与高亮 |
| `search {"keyword":"","tags":["5A"]}` | total=6 | 景点标签过滤 |
| `search {"keyword":"","city":"杭州"}` | total=14 | 城市过滤 |
| `hotels {"keyword":"西湖"}` | total=3，高亮 `<em>西湖</em>国宾馆` | 酒店检索 |
| `hotels {"keyword":"","tags":["含早餐"]}` | total=3 | 酒店标签过滤 |
| `hotels {"keyword":"","maxPrice":700}` | total=1（620 元那家） | 价区间过滤 |
| `correct?term=xihuuu` | 西溪湿地 / fuzzy | 拼错容错 |
| `correct?term=xihu` | 西溪湿地 / fuzzy | 少字母 |
| `correct?term=xixi` | 西溪湿地 / fuzzy | 全拼 |
| `correct?term=qian dao hu` | 千岛湖 / fuzzy | 带空格拼音 |
| `correct?term=qdh` | 原样 / exact | 首字母已收录，不该纠错 |
| `correct?term=qiandaohu` | 原样 / exact | 全拼已收录 |
| `correct?term=千岛湖` / `灵隐寺` | 原样 / exact | 中文已收录 |
| `correct?term=zzzzzzzz` | 原样 / exact | 无对应记录，不乱配 |

---

## 8. 前端检索页

页面：`/search`（菜单「景点检索」，需要 `trip` 模块 + `tool.attraction` 权限）。

```
src/views/SearchView.vue          检索页本体
src/__tests__/SearchView.spec.ts  6 个组件用例
src/api/search.ts                 5 个接口的调用封装（不含 UI）
```

页面能力对应关系：

| 能力 | 交互 | 走的接口 |
|---|---|---|
| 联想提示 | 输入框停顿 220ms 后拉取，↑↓ 选择、Enter 确认、Esc 关闭 | `GET /v1/search/suggest` |
| 全文检索 + 高亮 | 列表项把 `highlights` 里的 `<em>` 还原成 `<mark>` 高亮块 | `POST /v1/search/attractions` / `hotels` |
| 城市 / 标签 / 价格过滤 | 标签用回车添加成 chip，价格两输入框 | 同一个检索接口的请求体 |
| 拼写纠错 | 零结果时额外查一次，命中就显示「你是不是要找」 | `GET /v1/search/correct` |
| 服务健康 | 挂载时查一次，不可用则在页头显示告警条 | `GET /v1/search/status` |

两个实现细节：

- **高亮片段是服务端拼好的 HTML 字符串**，前端不能直接 `v-html`（结果来自外部数据源，属于不可信内容）。
  `parseHighlight()` 用 `<em>...</em>` 正则切成 `[{text, marked}]` 再交给模板渲染，转义交给 Vue。
- **联想请求要防抖 + 防乱序**：220ms 防抖，另用自增 `suggestSeq` 标记请求序号，
  过期响应直接丢弃，避免慢请求覆盖新结果。

前端测试：`npx vitest run` 共 92 个用例，其中 `SearchView.spec.ts` 6 个覆盖挂载不自动检索、
服务不可用告警、检索渲染高亮、切页签走酒店接口、零结果纠错后重查、接口报错展示文案。

---

## 9. 已知限制

1. **拼音分词按字切**：`cn_index_analyzer`（`ik_max_word` + pinyin）产出的是逐字拼音
   （`西溪湿地` → `xi`/`xi`/`shi`/`di`），所以主字段里 `xihu` 能命中「西湖区」的地址，
   但整词拼音要靠 `name.pinyin` 字段。两者互补，不要指望一个字段全包。
2. **`tags` 无法做数组语义**：canal-adapter 把 MySQL JSON 列写成单个字符串，
   `terms`/`nested` 都用不了，只能用 `wildcard` 包含匹配。数据量大时考虑在 MySQL 侧
   建标签关系表，同步进 ES 的 `nested` 字段。
3. **`canal.instance.tsdb.enable=false` 的代价**：canal 重启后从当前 binlog 位点开始，
   停机期间的数据不会自动补。生产上要配 `canal.instance.meta.mode=spring` + 持久化 meta，
   或者固定用「每日全量 ETL + 实时增量」的组合。
4. **`suggest` 字段是 completion 类型但用不上**：completion suggester 需要
   `{input,weight}` 结构，canal-adapter 写不了。mapping 里保留该字段只是为了兼容未来接真实数据源，
   实际联想全部走 `name.prefix` / `name.pinyin` / `name.initials`。
5. **插件不持久**：`analysis-ik` / `analysis-pinyin` 装在容器 `plugins/` 目录，容器重建即丢失。
   要么挂 volume，要么写进自定义 Dockerfile。
6. **canal 增量不写向量**：es7 mapping 的 SQL 里没有 `embedding` 列（adapter 不会算向量），
   所以被 UPDATE 过的景区文档会被整篇覆盖成「无向量」，语义检索会漏掉它。
   后端 `EmbeddingBackfillScheduler`（`app.search.es.embedding-backfill-millis`，默认 60000，
   首次延迟 30s）每轮扫 `must_not exists embedding` 的文档，用同一套 `EmbeddingEncoder` 补回向量；
   全量重建仍以 `scripts/reindex-5a-to-es.py` 为准。若语义开关关闭则不补。
7. **语义检索已接入**：查询侧 `mode=semantic` → 本地 `scripts/embed-server.py`
   或远程 OpenAI 兼容 `/v1/embeddings`（`BAAI/bge-small-zh-v1.5`，512 维）→ ES `knn`（cosine，
   `semantic-min-score` 默认 0.20），详见 `docs/search-strategy.md`。

---

## 10. 文件清单

| 路径 | 作用 |
| --- | --- |
| `travel-planner/docker-compose.search.yml` | 三服务编排（ES / canal-server / canal-adapter） |
| `travel-planner/docker/es/attractions-index.json` | 景点索引 mapping（20 字段 / 7 分析器） |
| `travel-planner/docker/es/hotels-index.json` | 酒店索引 mapping（17 字段） |
| `travel-planner/docker/es/create-indices.sh` | 建索引脚本（含插件缺失降级） |
| `travel-planner/docker/es/install-plugins.sh` | 装 ik + pinyin 插件 |
| `travel-planner/docker/es/patch_pinyin_field.py` | 迁移脚本：加 `name.pinyin` |
| `travel-planner/docker/es/patch_initials_field.py` | 迁移脚本：加 `name.initials` |
| `travel-planner/docker/es/seed-hotels.sql` | 演示酒店数据 |
| `travel-planner/docker/canal-server/canal.properties` | Canal Server 全局配置 |
| `travel-planner/docker/canal-server/travel-instance.properties` | travel 实例配置 |
| `travel-planner/docker/canal-adapter/Dockerfile` | adapter 自建镜像 |
| `travel-planner/docker/canal-adapter/entrypoint.sh` | 前台启动脚本 |
| `travel-planner/docker/canal-adapter/application.yml` | adapter 主配置 |
| `travel-planner/docker/canal-adapter/logback.xml` | 日志配置 |
| `travel-planner/docker/canal-adapter/es7/attractions.yml` | 景点 DML → ES 映射 |
| `travel-planner/docker/canal-adapter/es7/hotels.yml` | 酒店 DML → ES 映射 |
| `backend/.../tool/application/SearchFacade.java` | 检索门面接口 |
| `backend/.../tool/application/{SearchQuery,SearchResult,SearchHit,Suggestion,CorrectionResult}.java` | 检索 DTO |
| `backend/.../tool/infrastructure/search/es/ElasticsearchSearchFacade.java` | ES 实现（手写 DSL） |
| `backend/.../tool/infrastructure/search/es/ElasticsearchSearchProperties.java` | 配置绑定 |
| `backend/.../tool/infrastructure/search/es/NoopSearchFacade.java` | 降级实现 |
| `backend/.../tool/infrastructure/search/es/SearchFacadeConfiguration.java` | 条件装配 |
| `backend/.../tool/api/SearchController.java` | 5 个 HTTP 端点 |
| `backend/src/main/resources/application-search.yml` | 检索配置 |
| `backend/src/test/.../SearchFacadeFallbackTest.java` | 8 个降级用例 |
| `frontend/src/api/search.ts` | 前端检索客户端（5 个函数） |
| `frontend/src/__tests__/search-api.spec.ts` | 9 个前端用例 |
