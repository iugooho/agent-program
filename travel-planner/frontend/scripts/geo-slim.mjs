#!/usr/bin/env node
/**
 * 构建产物地图瘦身（frontend 构建步骤）。
 *
 * 与 ../perf/geo-postbuild.mjs 同源：那份给 PR 门禁做 --check 报告，从仓库根按
 * `frontend/dist/geo` 找文件；这份要进 Docker 镜像（build context 是 frontend/ 目录），
 * 所以放在 frontend 内部、默认处理 `dist/geo`。**改动其中一份时，另一份要同步。**
 *
 * 大屏要拉 /geo/china.json（569 KB）与 /geo/city-point.json（630 KB），合计占首屏六成以上。
 * 页面里这两个路径写死，为了不动 DashboardView.vue，只在构建产物上替换：
 * 文件名、路径、字段名全部不变，源码零改动，重新 build 一次即还原。
 *
 * 用法：node scripts/geo-slim.mjs [--tolerance 0.03] [--dist dist/geo]
 */
import { existsSync, readFileSync, statSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { Buffer } from 'node:buffer'
import process from 'node:process'

const args = process.argv.slice(2)
const option = (name, fallback) => {
  const index = args.indexOf(`--${name}`)
  return index >= 0 && args[index + 1] && !args[index + 1].startsWith('--')
    ? args[index + 1]
    : fallback
}

const geoDir = option('dist', 'dist/geo')
const tolerance = Number(option('tolerance', 0.01))
const precision = 4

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

/** 闭合环首尾必须同点且至少 4 个点，被压坏时退回原始环（只降精度），否则 ECharts 会画断口。 */
function simplifyRing(points) {
  const original = dedupe(points.map(roundPoint))
  if (original.length < 4) {
    return original
  }
  const closed =
    points[0][0] === points[points.length - 1][0] && points[0][1] === points[points.length - 1][1]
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

/** 大屏只读 name（省份配色）与 adcode，其余属性丢掉。 */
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

/** 城市索引只留 lng/lat/province，去掉与键重复的 full。 */
function slimCityPoints(payload) {
  const point = (entry) => ({
    lng: round(entry.lng),
    lat: round(entry.lat),
    province: entry.province
  })
  const slimMap = (map) =>
    Object.fromEntries(Object.entries(map).map(([key, entry]) => [key, point(entry)]))
  return {
    provinceCenters: Object.fromEntries(
      Object.entries(payload.provinceCenters ?? {}).map(([key, value]) => [
        key,
        [round(value[0]), round(value[1])]
      ])
    ),
    cities: slimMap(payload.cities ?? {}),
    areas: slimMap(payload.areas ?? {})
  }
}

const kb = (bytes) => `${(bytes / 1024).toFixed(0)} KB`

if (!existsSync(geoDir)) {
  console.log(`[geo-slim] 找不到 ${geoDir}，先跑 vite build（这一步跳过，不算失败）`)
  process.exit(0)
}

const rows = []
for (const name of ['china.json', 'city-point.json']) {
  const file = join(geoDir, name)
  if (!existsSync(file)) {
    console.log(`[geo-slim] 产物里没有 ${file}，跳过`)
    continue
  }
  const original = readFileSync(file, 'utf8')
  let slimmed
  try {
    const parsed = JSON.parse(original)
    slimmed = JSON.stringify(
      Array.isArray(parsed?.features) ? simplifyGeoJson(parsed) : slimCityPoints(parsed)
    )
  } catch (error) {
    // 地图文件异常时保留原样，绝不让构建挂掉
    console.log(`[geo-slim] ${name} 解析失败，保留原文件：${error.message}`)
    continue
  }
  const before = statSync(file).size
  const after = Buffer.byteLength(slimmed, 'utf8')
  writeFileSync(file, slimmed, 'utf8')
  rows.push({ name, before, after })
}

console.log(
  `[geo-slim] 容差 ${tolerance} 度（约 ${(tolerance * 111).toFixed(1)} km），坐标 ${precision} 位小数`
)
rows.forEach((row) => {
  const saved = ((1 - row.after / row.before) * 100).toFixed(0)
  console.log(`  ${row.name.padEnd(18, ' ')} ${kb(row.before)} → ${kb(row.after)}（省 ${saved}%）`)
})
if (rows.length) {
  const before = rows.reduce((acc, row) => acc + row.before, 0)
  const after = rows.reduce((acc, row) => acc + row.after, 0)
  console.log(
    `  合计 ${kb(before)} → ${kb(after)}（省 ${((1 - after / before) * 100).toFixed(0)}%）`
  )
}
