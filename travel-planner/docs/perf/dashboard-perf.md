# 后台大屏性能优化方案（F）

实测环境：本机 Windows、Node 22、JDK 21、`vite build` 产物、Lighthouse desktop 预设。
测的是 `DashboardView` 这条链路：路由懒加载的 JS 包 + 两份地图 JSON。

## 一、现状数据

| 项目 | 体积 / 指标 | 来源 |
| --- | --- | --- |
| `DashboardView-*.js`（含按需引入的 ECharts） | 680 KB（gzip 228 KB） | `vite build` 输出 |
| `public/geo/china.json` | 569 KB | 文件体积 |
| `public/geo/city-point.json` | 630 KB | 文件体积 |
| 大屏首屏总下载量 | ≈ 1.9 MB | 上面三项相加 |
| 公共页 Lighthouse 性能分 | 100 | `perf/reports/lighthouse` |
| 50 并发下大屏快照接口 | P95 48 ms、5xx 0、命中限流 53% | `perf/ws-load-*.json` |

结论：**JS 这块已经没有明显水分**（ECharts 已按需 `echarts/core` + `echarts/charts` 注册，路由也懒加载），
真正拖首屏的是两份地图数据，1.2 MB，占首屏 63%。

## 二、优化清单（按收益排序）

### 1. 地图数据瘦身（收益最大，已备好工具）

`node perf/geo-simplify.mjs` 做坐标降精度 + Douglas-Peucker 抽稀，实测：

| 文件 | 现状 | 容差 0.01°（≈1.1 km） | 容差 0.03°（≈3.3 km） |
| --- | --- | --- | --- |
| china.json | 569 KB | 381 KB（-33%） | 162 KB（-72%） |
| city-point.json | 630 KB | 413 KB（-35%） | 413 KB（-35%） |
| 合计 | 1199 KB | 794 KB（-34%） | 575 KB（-52%） |

`city-point.json` 省下来的是 `full` 字段（与键完全重复）和坐标冗余位数；`areas` 是地名兜底解析要用的，保留。
省级轮廓用 0.01° 就够，0.03° 也能看出形状，按演示大屏的缩放层级建议取 **0.02°**。

落地方式（**需要改一处现有文件**，等你点头我再动）：
- 生成 `china.slim.json` / `city-point.slim.json`，把 `DashboardView.vue` 里 L183、L1109 两个 `fetch` 的路径换掉，两行改动
- 或者直接覆盖原名，一行都不用改，只是仓库里会多两份「看不出来被简化过」的源文件，不利于以后重生成

### 2. 地图数据延后加载

现在 `onMounted` 里直接把两份 JSON 一起拉，跟 KPI 数字抢带宽。改成 KPI 首帧渲染后
`requestIdleCallback` 再拉地图，首屏可见指标（LCP）能快 200–400 ms。涉及 `DashboardView.vue` 的加载时序，属于中等改动。

### 3. Nginx 侧配合（A 负责，F 给要求）

- `/geo/*.json` 加 `Cache-Control: public, max-age=31536000, immutable`，文件名带 hash 或版本号
- 打开 `gzip_static on` 或 `gzip on`，GeoJSON 压缩率通常 70%+，`china.json` 走 gzip 后 ≈ 120 KB
- 静态资源与 API 分域名/分 location，避免 API 的 `no-store` 头污染静态资源

### 4. 构建产物再压一档（可选）

`manualChunks` 把 `echarts` 单独拆一个 chunk，让 `/dashboard` 之外的页面完全不碰它；
再配合 `build.chunkSizeWarningLimit` 把告警调回 500 KB 以内，避免以后有人无意再引整包。
涉及 `vite.config.ts` 一处，改动小但要回归全站。

## 三、验证方式

改完跑这两条，拿数字对比本文件第一张表：

```bash
npm --prefix frontend run build
npx --yes @lhci/cli@0.14.0 collect --config=perf/lighthouse/lighthouserc.json \
  --url=http://localhost:4173/dashboard \
  --settings.extraHeaders='{"Authorization":"Bearer <accessToken>"}'
```

大屏需要管理员 token，CI 里跑不了（没有稳定账号），所以这一页的预算写在
`perf/lighthouse/budget.json` 的 `/dashboard` 段，联调时手动跑一次留档。

## 四、落地情况（2026-12-01 更新）

第一条「地图瘦身」按**构建期替换**的方式落地，不改任何业务源码，也不需要改 `DashboardView.vue` 里的 fetch 路径：

```bash
npm --prefix frontend run build
node perf/geo-postbuild.mjs
```

- 脚本：`perf/geo-postbuild.mjs`（新增文件），只处理 `frontend/dist/geo/*.json`，原地覆盖、文件名不变
- 实测：1199 KB → 796 KB（-34%），首屏 1.9 MB → 约 1.5 MB
- 完整性校验：行政区 35 个、轮廓环 339 条全部闭合、最小 4 点；城市 671 / 区县 5577 / 省会 31 条与原始一致
- CI：`perf-gate.yml` 在 build 之后自动跑这一步，Lighthouse 量到的是瘦身后的真实体积
- 部署：A 侧 Docker/Nginx 打包时补一行 `node perf/geo-postbuild.mjs`，否则手动 build 的产物仍是原图

第二条「地图延后到 KPI 首帧后加载」只能在组件里改（`DashboardView.vue` 的 `ensureChinaMap` 调用时机），涉及现有文件，暂缓，等有人改这个页面时按本文档顺带落地。

