#!/usr/bin/env node
/**
 * 地图数据瘦身（F：大屏页面优化）。
 *
 * <p>大屏首屏要拉两份 GeoJSON：<code>china.json</code> 569 KB + <code>city-point.json</code> 630 KB，
 * 加起来 1.2 MB，比整个 JS 包还大。省级轮廓其实用不到小数点后十位的精度，
 * 这里做两件事：坐标降精度 + Douglas-Peucker 抽稀，输出新文件，**不覆盖原文件**。</p>
 *
 * 用法：
 *   node perf/geo-simplify.mjs                     # 默认处理 frontend/public/geo 下两份文件
 *   node perf/geo-simplify.mjs --tolerance 0.02    # 抽稀更狠（度为单位，0.01 度约 1.1 km）
 *   node perf/geo-simplify.mjs --write             # 真的写文件（默认只试算，不落盘）
 */
import { readFileSync, writeFileSync, statSync } from 'node:fs'
import { join, basename, extname } from 'node:path'

const args = process.argv.slice(2)
const option = (name, fallback) => {
  const index = args.indexOf(`--${name}`)
  return index >= 0 && args[index + 1] && !args[index + 1].startsWith('--') ? args[index + 1] : fallback
}

const geoDir = option('dir', 'frontend/public/geo')
const tolerance = Number(option('tolerance', 0.01))
const precision = 4 // 小数点后 4 位，约 11 m，省级轮廓够用
const write = args.includes('--write')

/** 点到线段距离的平方，抽稀时判断"这个点离直线够不够近"。 */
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

/** Douglas-Peucker：递归保留"拐得最狠"的点，其余丢掉。 */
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

/** 坐标降精度：1e-4 度足够，多余的位数纯属浪费带宽。 */
const round = (value) => Number(value.toFixed(precision))

/** 递归处理任意层级的 coordinates。 */
function simplifyCoordinates(coordinates) {
  if (typeof coordinates[0] === 'number') {
    return [round(coordinates[0]), round(coordinates[1])]
  }
  if (Array.isArray(coordinates[0]) && typeof coordinates[0][0] === 'number') {
    const simplified = simplifyLine(coordinates, tolerance * tolerance)
    return simplified.map((point) => [round(point[0]), round(point[1])])
  }
  return coordinates.map(simplifyCoordinates)
}

/** 省份名之类的属性保留，站点用不到的字段丢掉。 */
const KEEP_PROPERTIES = new Set(['name', 'adcode', 'city', 'province'])

function simplifyGeoJson(geojson) {
  const features = (geojson.features ?? []).map((feature) => {
    const properties = Object.fromEntries(
      Object.entries(feature.properties ?? {}).filter(([key]) => KEEP_PROPERTIES.has(key))
    )
    return { type: 'Feature', properties, geometry: { ...feature.geometry, coordinates: simplifyCoordinates(feature.geometry.coordinates) } }
  })
  return { type: 'FeatureCollection', features }
}

const kb = (bytes) => `${(bytes / 1024).toFixed(0)} KB`
const targets = [`${geoDir}/china.json`, `${geoDir}/city-point.json`]
const rows = []

/**
 * 城市点位文件不是 GeoJSON，是"城市名 → {lng,lat,province,full}"的字典。
 * 大屏只用 lng/lat/province 三个字段做地名兜底解析，full 与键重复，纯冗余，直接去掉；
 * 坐标 4 位小数（约 11 m）对地图打点足够。
 */
function slimCityPoints(payload) {
  const roundPoint = (entry) => ({
    lng: round(entry.lng),
    lat: round(entry.lat),
    province: entry.province
  })
  const slimMap = (map) =>
    Object.fromEntries(Object.entries(map).map(([key, entry]) => [key, roundPoint(entry)]))
  return {
    provinceCenters: Object.fromEntries(
      Object.entries(payload.provinceCenters ?? {}).map(([key, point]) => [key, [round(point[0]), round(point[1])]])
    ),
    cities: slimMap(payload.cities ?? {}),
    areas: slimMap(payload.areas ?? {})
  }
}

for (const file of targets) {
  let original
  try {
    original = readFileSync(file, 'utf8')
  } catch {
    console.log(`跳过（文件不存在）：${file}`)
    continue
  }
  const parsed = JSON.parse(original)
  const simplified = JSON.stringify(
    Array.isArray(parsed?.features) ? simplifyGeoJson(parsed) : slimCityPoints(parsed)
  )
  const before = statSync(file).size
  const after = Buffer.byteLength(simplified, 'utf8')
  rows.push({ file: basename(file), before, after, ratio: after / before })
  if (write) {
    const out = join(geoDir, `${basename(file, extname(file))}.slim.json`)
    writeFileSync(out, simplified, 'utf8')
    console.log(`已写出 ${out}`)
  }
}

console.log(`抽稀容差 ${tolerance} 度（约 ${(tolerance * 111).toFixed(1)} km），坐标保留 ${precision} 位小数`)
for (const row of rows) {
  console.log(`${row.file.padEnd(20, ' ')} ${kb(row.before)} → ${kb(row.after)}（${((1 - row.ratio) * 100).toFixed(0)}% 省下）`)
}
const totalBefore = rows.reduce((acc, row) => acc + row.before, 0)
const totalAfter = rows.reduce((acc, row) => acc + row.after, 0)
console.log(`合计 ${kb(totalBefore)} → ${kb(totalAfter)}`)
if (!write) {
  console.log('（试算模式，没有写文件；确认后加 --write）')
}
