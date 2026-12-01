#!/usr/bin/env node
/**
 * 构建期地图瘦身（F：大屏页面优化）。
 *
 * <p>大屏要拉 <code>/geo/china.json</code>（569 KB）和 <code>/geo/city-point.json</code>（630 KB），
 * 加起来 1.2 MB，占首屏 63%。页面代码里写死了这两个路径，为了不动 <code>DashboardView.vue</code>
 * （组内约定：改现有文件容易冲突，要先打招呼），这里改成在构建产物上动手：</p>
 *
 * <ul>
 *   <li><b>不碰源码</b>：<code>frontend/public/geo/*.json</code> 原样保留，仓库里的数据文件不变；</li>
 *   <li><b>只处理 dist</b>：<code>vite build</code> 之后把 <code>dist/geo/*.json</code> 原地换成瘦身版，
 *       文件名、路径、字段名全部不变，页面代码零改动；</li>
 *   <li><b>可回退</b>：dist 是构建产物，重新 build 一次就还原，不影响任何提交内容。</li>
 * </ul>
 *
 * <p>瘦身手段与 <code>geo-simplify.mjs</code> 一致：坐标保留 4 位小数（约 11 m）+ Douglas-Peucker 抽稀；
 * 城市索引只保留大屏真正读取的 <code>lng/lat/province</code>，去掉与键重复的 <code>full</code>。</p>
 *
 * 用法：
 *   node perf/geo-postbuild.mjs                    # 处理 frontend/dist/geo（默认容差 0.01 度）
 *   node perf/geo-postbuild.mjs --tolerance 0.03   # 抽稀更狠，体积更小、轮廓更粗
 *   node perf/geo-postbuild.mjs --check            # 只报告体积，不写文件（给 PR 用）
 *   node perf/geo-postbuild.mjs --dist <dir>       # 指定产物目录
 */
import { readFileSync, writeFileSync, statSync, existsSync } from 'node:fs'
import { join, basename } from 'node:path'

const args = process.argv.slice(2)
const option = (name, fallback) => {
  const index = args.indexOf(`--${name}`)
  return index >= 0 && args[index + 1] && !args[index + 1].startsWith('--') ? args[index + 1] : fallback
}

const geoDir = option('dist', 'frontend/dist/geo')
const tolerance = Number(option('tolerance', 0.01))
const precision = 4
const checkOnly = args.includes('--check')

/** 点到线段距离的平方。 */
function squaredSegmentDistance(point, start, end) {
  let x = start[0]
  let y = start[1]
  let dx = end[0] - x
  let dy = end[1] - y
  if (dx !== 0 || dy !== 0) {
    const t = ((point[0] - x) * dx + (point[1] - y) * dy) / (dx * dx + dy * dy)
    if (t > 1) {
      x = end[0]
      y = end[1]
    } else if (t > 0) {
      x += dx * t
      y += dy * t
    }
  }
  dx = point[0] - x
  dy = point[1] - y
  return dx * dx + dy * dy
}

/** Douglas-Peucker 抽稀。 */
function simplifyLine(points, squaredTolerance) {
  if (points.length <= 2) {
    return points
  }
  let maxDistance = squaredTolerance
  let index = -1
  for (let i = 1; i < points.length - 1; i += 1) {
    const distance = squaredSegmentDistance(points[i], points[0], points[points.length - 1])
    if (distance > maxDistance) {
      index = i
      maxDistance = distance
    }
  }
  if (index === -1) {
    return [points[0], points[points.length - 1]]
  }
  const head = simplifyLine(points.slice(0, index + 1), squaredTolerance)
  const tail = simplifyLine(points.slice(index), squaredTolerance)
  return [...head.slice(0, -1), ...tail]
}

const round = (value) => Number(value.toFixed(precision))
const roundPoint = (point) => [round(point[0]), round(point[1])]

/** 去掉降精度后重合的相邻点，否则抽稀会留下零长度线段。 */
function dedupe(points) {
  const result = []
  for (const point of points) {
    const last = result[result.length - 1]
    if (!last || last[0] !== point[0] || last[1] !== point[1]) {
      result.push(point)
    }
  }
  return result
}

/**
 * 行政区轮廓是闭合环：首尾必须同点，且至少 4 个点才构成有效多边形。
 * 抽稀可能把一个小岛压成 2 个点，这里做兜底——环被压坏时退回原始环（只降精度），
 * 否则 ECharts 画出来会出现断口和飞线。
 */
function simplifyRing(points) {
  const original = dedupe(points.map(roundPoint))
  if (original.length < 4) {
    return original
  }
  const closed = points[0][0] === points[points.length - 1][0] && points[0][1] === points[points.length - 1][1]
  const body = closed ? points.slice(0, -1) : points
  const simplified = dedupe(simplifyLine(body, tolerance * tolerance).map(roundPoint))
  if (simplified.length < (closed ? 3 : 2)) {
    return original
  }
  return closed ? [...simplified, simplified[0]] : simplified
}

function simplifyCoordinates(coordinates) {
  if (typeof coordinates[0] === 'number') {
    return roundPoint(coordinates)
  }
  if (Array.isArray(coordinates[0]) && typeof coordinates[0][0] === 'number') {
    return simplifyRing(coordinates)
  }
  return coordinates.map(simplifyCoordinates)
}

/** 大屏只读 name（省份名做底图配色）与 adcode，其余字段丢掉。 */
const KEEP_PROPERTIES = new Set(['name', 'adcode', 'city', 'province'])

function simplifyGeoJson(geojson) {
  const features = (geojson.features ?? []).map((feature) => {
    const properties = Object.fromEntries(
      Object.entries(feature.properties ?? {}).filter(([key]) => KEEP_PROPERTIES.has(key))
    )
    return {
      type: 'Feature',
      properties,
      geometry: {
        ...feature.geometry,
        coordinates: simplifyCoordinates(feature.geometry.coordinates)
      }
    }
  })
  return { type: 'FeatureCollection', features }
}

/** 城市索引：只保留 lng/lat/province，去掉与键重复的 full 与多余的 city 字段。 */
function slimCityPoints(payload) {
  const point = (entry) => ({ lng: round(entry.lng), lat: round(entry.lat), province: entry.province })
  const slimMap = (map) => Object.fromEntries(Object.entries(map).map(([key, entry]) => [key, point(entry)]))
  return {
    provinceCenters: Object.fromEntries(
      Object.entries(payload.provinceCenters ?? {}).map(([key, value]) => [key, [round(value[0]), round(value[1])]])
    ),
    cities: slimMap(payload.cities ?? {}),
    areas: slimMap(payload.areas ?? {})
  }
}

const kb = (bytes) => `${(bytes / 1024).toFixed(0)} KB`
const targets = ['china.json', 'city-point.json']
const rows = []

if (!existsSync(geoDir)) {
  console.log(`找不到产物目录 ${geoDir}，先跑 vite build（这一步跳过，不算失败）`)
  process.exit(0)
}

for (const name of targets) {
  const file = join(geoDir, name)
  if (!existsSync(file)) {
    console.log(`跳过（产物里没有）：${file}`)
    continue
  }
  const original = readFileSync(file, 'utf8')
  let simplified
  try {
    const parsed = JSON.parse(original)
    simplified = JSON.stringify(Array.isArray(parsed?.features) ? simplifyGeoJson(parsed) : slimCityPoints(parsed))
  } catch (error) {
    // 产物里的地图不是合法 JSON：宁可保留原样，也不要让构建挂掉
    console.log(`⚠ 解析失败，保留原文件：${file}（${error.message}）`)
    continue
  }
  const before = statSync(file).size
  const after = Buffer.byteLength(simplified, 'utf8')
  if (!checkOnly) {
    writeFileSync(file, simplified, 'utf8')
  }
  rows.push({ name, before, after })
}

console.log(`构建期地图瘦身：容差 ${tolerance} 度（约 ${(tolerance * 111).toFixed(1)} km），坐标 ${precision} 位小数`)
for (const row of rows) {
  const saved = ((1 - row.after / row.before) * 100).toFixed(0)
  console.log(`  ${row.name.padEnd(18, ' ')} ${kb(row.before)} → ${kb(row.after)}（省 ${saved}%）`)
}
if (rows.length) {
  const before = rows.reduce((acc, row) => acc + row.before, 0)
  const after = rows.reduce((acc, row) => acc + row.after, 0)
  console.log(`  合计 ${kb(before)} → ${kb(after)}（省 ${((1 - after / before) * 100).toFixed(0)}%）`)
}
if (checkOnly) {
  console.log('（--check 模式：只报告，没有写文件）')
}
