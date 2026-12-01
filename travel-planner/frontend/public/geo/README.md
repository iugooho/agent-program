# public/geo — 大屏地图数据

`DashboardView` 首屏的地图底图，两个文件合计 1.2 MB，属于静态资源，直接随前端镜像发布。
页面里路径写死为 `/geo/china.json` 与 `/geo/city-point.json`，所以文件名不要改。

## 文件说明

| 文件 | 体积 | 内容 |
|---|---|---|
| `china.json` | 569 KB | 全国省级行政区 GeoJSON，`FeatureCollection`，35 个 feature。`properties` 含 `adcode`（6 位行政区划码）、`name`、`center`、`centroid`、`childrenNum`、`level`。大屏只用 `name` 做省份配色、`adcode` 做点击定位 |
| `city-point.json` | 630 KB | 城市/区县坐标索引，自带 `source` 与 `note` 字段。顶层是 `provinceCenters`（省级中心点）、`cities`（市级）、`areas`（区县级），每项是 `{lng, lat, province}`，另注 `full` 为全名。键是简称，省份用全名兜底着色 |

`city-point.json` 的 `source` 是 `https://cdn.jsdelivr.net/gh/88250/city-geo@master/data.json`，
坐标系经 BD-09 → GCJ-02 → WGS-84 三级转换，生成于 2026-11-24，这些信息原样留在文件里。
`china.json` 的原始下载地址仓库内没有留档，若需替换，请保证 `properties.name` 与 `properties.adcode` 两个字段仍在，
否则大屏配色和点击事件会静默失效。

## 为什么入库

之前这两份文件只在本地存在，clean 检出后构建出来的大屏没有地图，`geo-slim.mjs` 会静默跳过、不报错，
等于每个人拿到的产物不一致。1.2 MB 的体积换来「谁 clone 下来都能跑出同样的页面」，值得。

## 构建期瘦身

`frontend/scripts/geo-slim.mjs` 在 `vite build` 之后处理 `dist/geo`：

- 对 `china.json` 做 Douglas-Peucker 抽稀（默认容差 0.01°，约 1.1 km），坐标保留 4 位小数，
  只保留 `name` / `adcode` / `city` / `province` 四个属性；
- 对 `city-point.json` 只留 `lng` / `lat` / `province`，去掉 `full`。

源文件保持原精度，瘦身只作用于构建产物，重新 build 一次即还原。需要核对压缩效果时跑
`perf/geo-postbuild.mjs --check`，它只报告不写文件。

## 维护约定

- 不要把抽稀后的产物提交回这个目录，这里只放原始数据。
- 修改数据后请跑一次 `npm run build`，确认 `[geo-slim]` 输出的压缩比仍在正常范围。当前基线：
  `china.json` 569 → 383 KB（-33%），`city-point.json` 630 → 413 KB（-35%），合计 1199 → 796 KB（-34%）；
  若想更激进，`perf/geo-postbuild.mjs` 用容差 0.03 可压到 162 KB，但那是给门禁出报告用的，不要用在发布产物上。
- 目录内的 `.gitattributes` 关掉了换行转换，避免同一份 JSON 在不同平台出现整文件 diff。
