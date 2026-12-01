# 质量门禁与压测（F：前端质量工程师 / 测试）

这个目录是 F 的交付物，只放**新增文件**，不改动任何业务源码。两块内容：

1. `lighthouse/` + `summarize-lighthouse.mjs` + 仓库根的 `.github/workflows/perf-gate.yml`：页面效率测试与 PR 门禁
2. `ws-loadtest.mjs` + 仓库根的 `.github/workflows/perf-ws-load.yml`：实时聊天通道 50 并发压测

## 一、页面效率门禁（Lighthouse CI）

### 门槛

`lighthouse/lighthouserc.json` 里的断言，PR 不达标即失败：

| 维度 | 门槛 |
| --- | --- |
| 性能 Performance | ≥ 85 |
| 可访问性 Accessibility | ≥ 90 |
| 最佳实践 Best Practices | ≥ 90 |
| SEO | ≥ 90（仅告警，不拦合并） |
| FCP | ≤ 1800 ms |
| LCP | ≤ 2500 ms |
| TBT | ≤ 200 ms |
| CLS | ≤ 0.1 |
| Speed Index | ≤ 3400 ms（仅告警） |

资源预算另见 `lighthouse/budget.json`：首屏 JS ≤ 380 KB、总量 ≤ 900 KB、第三方资源 ≤ 5 个；`/dashboard` 因为要加载 ECharts 和地图 JSON，单独放宽到 JS ≤ 700 KB、总量 ≤ 1.6 MB。

跑的是 `desktop` 预设、每个 URL 3 次取中位数，避免一次抖动就把 PR 判死。审计页面是 `/`、`/login`、`/demo`——后台大屏需要管理员 token，普通 CI 抓不到，放在 `budget.json` 里留一档预算，联调时手动跑（见下）。

### 产物地图瘦身（构建期，不改源码）

大屏要拉 `/geo/china.json`（569 KB）和 `/geo/city-point.json`（630 KB），合计 1.2 MB，占首屏 63%。页面里这两个路径是写死的，为了不动 `DashboardView.vue`（组内约定：改现有文件要先打招呼），瘦身放在**构建产物**上做：

```bash
npm --prefix frontend run build      # 产物落到 frontend/dist
node perf/geo-postbuild.mjs          # 原地替换 dist/geo/*.json，文件名与路径不变
node perf/geo-postbuild.mjs --check  # 只报告体积，不写文件
```

- 手段：坐标保留 4 位小数（约 11 m）+ Douglas-Peucker 抽稀（默认容差 0.01°）；城市索引只留大屏真正读取的 `lng/lat/province`，去掉与键重复的 `full`
- 实测：1199 KB → 796 KB（-34%），行政区环数 339 条全部闭合、最小 4 点，城市 671 / 区县 5577 / 省会 31 条一条不少
- 只碰 `dist`，`frontend/public/geo` 原文件不变；重新 build 一次即还原，不影响任何提交内容
- `frontend/public/geo/{china.json,city-point.json}` 已随本分支入库（569 KB / 630 KB，原始精度），clean 检出后直接 build 就有地图，不再需要本地自备；来源与坐标系说明见 `frontend/public/geo/README.md`
- `frontend/package.json` 的 build 已接 `scripts/geo-slim.mjs`（Docker build context 只有 frontend/，所以镜像内那份必须放在 frontend 里），`npm run build` 出来的产物就是瘦过的；`perf/geo-postbuild.mjs` 保留给本地核对，`--check` 只报告体积不写文件
- 部署侧（A）如果绕过 npm build 直接拷 dist，记得补跑一次 `node scripts/geo-slim.mjs`（在 frontend 目录下）

### 本地怎么跑

```bash
# 1) 先构建（CI 里也是这一步）
npm --prefix frontend ci
npm --prefix frontend run build

# 2) 一条命令搞定：起 preview 服务 → 采集 → 断言 → 归档
npx --yes @lhci/cli@0.14.0 autorun --config=perf/lighthouse/lighthouserc.json
```

Windows 本机没有 Chrome 时把 `CHROME_PATH` 指到 Edge 也能跑：

```powershell
$env:CHROME_PATH = "C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe"
npx --yes @lhci/cli@0.14.0 autorun --config=perf/lighthouse/lighthouserc.json
```

单独复核大屏（需要先登录拿 token，token 放 header 里让 LHCI 带着走）：

```bash
npx @lhci/cli collect --config=perf/lighthouse/lighthouserc.json ^
  --url=http://127.0.0.1:4173/dashboard ^
  --settings.extraHeaders='{"Authorization":"Bearer <accessToken>"}'
```

### 报告归档

- 每次运行按 `%%DATETIME%%-%%URL%%-report.%%EXTENSION%%` 落在 `perf/reports/lighthouse/`，含 HTML 与 JSON
- CI 里同时上传为 artifact `lighthouse-report`，保留 30 天
- `node perf/summarize-lighthouse.mjs perf/reports/lighthouse` 会把代表结果汇总成一张 Markdown 表，CI 直接写进 Job Summary

### PR 门禁怎么开

`.github/workflows/perf-gate.yml`（在仓库根目录）在 PR 时自动跑。要让它在合并按钮上真正拦人，需要仓库管理员在
**Settings → Branches → main → Require status checks** 里勾上 `lighthouse-ci`，之后不达标就只有红叉。

## 二、实时聊天 50 并发压测

压的是 B 的链路：`POST /api/v1/auth/login` 拿 JWT → `ws://host:8080/ws?token=...` 握手 → STOMP `CONNECT` → `SUBSCRIBE /topic/stats/realtime`（行程进度把 `--topic` 换成 `/topic/trips/{tripId}`）→ 持续收帧。

```bash
# 默认 50 连接、60 秒、连本机 8080，顺带拍 5×50 次大屏快照接口做对照
node perf/ws-loadtest.mjs

node perf/ws-loadtest.mjs --connections 50 --duration 30 --skip-http
node perf/ws-loadtest.mjs --base http://192.168.1.20:8080 --topic /topic/trips/1
```

采集与门槛：

| 指标 | 门槛 | 说明 |
| --- | --- | --- |
| 连接成功率 | ≥ 98% | 握手 + CONNECT 都成功才算 |
| 握手耗时 P95 | ≤ 1500 ms | 从 `new WebSocket` 到收到 `CONNECTED` 帧 |
| 异常断开 | ≤ 1 | close 码非 1000/1005 的连接数 |
| 快照接口成功率 | ≥ 99% | REST 对照，`--skip-http` 可关 |

任何一条不过，脚本退出码为 1，可直接当门禁。原始数据落在 `perf/reports/ws-load-<时间戳>.json`，含每个连接的握手耗时、收帧数、心跳数、关闭码和错误分布。

脚本用 Node 22 自带的 `WebSocket` 与 `fetch`，没有 npm 依赖，本机、CI、临时机器都能跑。

## 三、注意

- 压测别打生产：鉴权用的是真实账号密码，`PERF_USERNAME` / `PERF_PASSWORD` 走环境变量注入，提交代码里不留口令
- 后端没起 Redis / RabbitMQ 也能跑（项目本身有降级），但压测数字只代表「无 MQ 直写库」的性能，报告里要写清楚环境
- 报告目录已加 `.gitignore`，只留目录结构，不把 HTML 报告提交进仓库
