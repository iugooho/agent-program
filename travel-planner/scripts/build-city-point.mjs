/**
 * 生成前端地图用的城市坐标资源：frontend/public/geo/city-point.json
 *
 * 数据源：https://github.com/88250/city-geo 的 data.json（省 / 市 / 区县三级 + 百度经纬度）。
 * 百度坐标是 BD-09，ECharts 用的中国地图是 WGS84 附近，所以这里做了 BD09 → GCJ02 → WGS84 两步转换，
 * 否则点会整体往东北偏几百米到一公里，放到大比例尺地图上一眼就能看出来。
 *
 * 用法：node scripts/build-city-point.mjs
 */
import { writeFile } from 'node:fs/promises'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const OUT = path.join(__dirname, '..', 'frontend', 'public', 'geo', 'city-point.json')
const SOURCE = 'https://cdn.jsdelivr.net/gh/88250/city-geo@master/data.json'

const X_PI = (Math.PI * 3000.0) / 180.0

function bd09ToGcj02(lng, lat) {
  const x = lng - 0.0065
  const y = lat - 0.006
  const z = Math.sqrt(x * x + y * y) - 0.00002 * Math.sin(y * X_PI)
  const theta = Math.atan2(y, x) - 0.000003 * Math.cos(x * X_PI)
  return [z * Math.cos(theta), z * Math.sin(theta)]
}

const A = 6378245.0
const EE = 0.00669342162296594323

function outOfChina(lng, lat) {
  return lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271
}

function transformLat(x, y) {
  let ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x))
  ret += ((20.0 * Math.sin(6.0 * x * Math.PI) + 20.0 * Math.sin(2.0 * x * Math.PI)) * 2.0) / 3.0
  ret += ((20.0 * Math.sin(y * Math.PI) + 40.0 * Math.sin((y / 3.0) * Math.PI)) * 2.0) / 3.0
  ret += ((160.0 * Math.sin((y / 12.0) * Math.PI) + 320 * Math.sin((y * Math.PI) / 30.0)) * 2.0) / 3.0
  return ret
}

function transformLng(x, y) {
  let ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x))
  ret += ((20.0 * Math.sin(6.0 * x * Math.PI) + 20.0 * Math.sin(2.0 * x * Math.PI)) * 2.0) / 3.0
  ret += ((20.0 * Math.sin(x * Math.PI) + 40.0 * Math.sin((x / 3.0) * Math.PI)) * 2.0) / 3.0
  ret += ((150.0 * Math.sin((x / 12.0) * Math.PI) + 300.0 * Math.sin((x / 30.0) * Math.PI)) * 2.0) / 3.0
  return ret
}

function gcj02ToWgs84(lng, lat) {
  if (outOfChina(lng, lat)) return [lng, lat]
  let dLat = transformLat(lng - 105.0, lat - 35.0)
  let dLng = transformLng(lng - 105.0, lat - 35.0)
  const radLat = (lat / 180.0) * Math.PI
  let magic = Math.sin(radLat)
  magic = 1 - EE * magic * magic
  const sqrtMagic = Math.sqrt(magic)
  dLat = (dLat * 180.0) / (((A * (1 - EE)) / (magic * sqrtMagic)) * Math.PI)
  dLng = (dLng * 180.0) / ((A / sqrtMagic) * Math.cos(radLat) * Math.PI)
  return [lng * 2 - (lng + dLng), lat * 2 - (lat + dLat)]
}

function toWgs84(lng, lat) {
  const [gLng, gLat] = bd09ToGcj02(lng, lat)
  const [wLng, wLat] = gcj02ToWgs84(gLng, gLat)
  return [Math.round(wLng * 1e4) / 1e4, Math.round(wLat * 1e4) / 1e4]
}

/** 去掉行政级别后缀，得到榜单里常见的简称。 */
function shortName(name) {
  if (!name) return ''
  let s = name.strip ? name.strip() : name
  s = s.replace(/(特别行政区|维吾尔自治区|壮族自治区|回族自治区|自治区|自治州|自治县|自治旗|地区|林区|新区|盟|市|县|区|旗)$/u, '')
  // 自治州去掉后缀后还带着民族名（「甘孜藏族」「湘西土家族苗族」），榜单里用户只会写「甘孜」「湘西」
  s = s.replace(/(蒙古族|藏族|朝鲜族|土家族|苗族|彝族|白族|壮族|回族|侗族|瑶族|羌族|傣族|哈尼族|布依族|傈僳族|拉祜族|景颇族|哈萨克族|柯尔克孜族|水族|仡佬族|黎族|畲族|满族|锡伯族|达斡尔族)+$/u, '')
  return s
}

const SKIP = new Set(['市辖区', '县', '省直辖县级行政区划', '自治区直辖县级行政区划'])

const res = await fetch(SOURCE)
if (!res.ok) throw new Error(`数据源不可用：${res.status}`)
const rows = await res.json()

const provinceCenters = {}
const cities = {}
const areas = {}
// 行政区里重名的很多（牡丹江有「西安区」、辽宁有「朝阳市」），重名只在「区县表」里剔除；
// 之前两个桶共用一个 set，结果牡丹江的西安区把省会「西安」也一起删掉了
const ambiguousCities = new Set()
const ambiguousAreas = new Set()

for (const row of rows) {
  if (!row.lng || !row.lat || row.country !== '中国') continue
  const lng = Number(row.lng)
  const lat = Number(row.lat)
  if (!Number.isFinite(lng) || !Number.isFinite(lat)) continue
  const [wLng, wLat] = toWgs84(lng, lat)
  const provinceFull = row.province || ''
  const cityFull = row.city || ''
  const areaFull = row.area || ''

  if (!provinceFull) continue
  if (!provinceCenters[provinceFull]) provinceCenters[provinceFull] = [wLng, wLat]
  if (!cityFull || SKIP.has(cityFull)) continue

  const put = (bucket, key, entry, ambiguousSet) => {
    if (!key) return
    const current = bucket[key]
    if (!current) {
      bucket[key] = entry
      return
    }
    // 同名出现在多个省：标记歧义，区县表里会整条剔除，城市表保留第一个（城市优先）
    if (current.province !== entry.province) {
      ambiguousSet.add(key)
    }
  }

  const base = { lng: wLng, lat: wLat, province: provinceFull, full: cityFull }
  put(cities, shortName(cityFull), base, ambiguousCities)
  put(cities, cityFull, base, ambiguousCities)
  if (areaFull && !SKIP.has(areaFull)) {
    const areaEntry = { lng: wLng, lat: wLat, province: provinceFull, full: areaFull, city: shortName(cityFull) }
    put(areas, areaFull, areaEntry, ambiguousAreas)
    put(areas, shortName(areaFull), areaEntry, ambiguousAreas)
  }
}

// 区县的同名（「朝阳」「西安」这种）从区县表删掉，避免画到别的省份；
// 城市表不删——省级/地级市重名极少，删了会让「西安」「朝阳」这类热门目的地直接落空
for (const name of ambiguousAreas) {
  delete areas[name]
}

// 数据集里没有港澳台的城市中心点（只有省级面），这几个热门目的地手补
const MANUAL = {
  香港: { lng: 114.1694, lat: 22.3193, province: '香港特别行政区', full: '香港特别行政区' },
  澳门: { lng: 113.5439, lat: 22.1987, province: '澳门特别行政区', full: '澳门特别行政区' },
  台北: { lng: 121.5654, lat: 25.033, province: '台湾省', full: '台北市' },
  高雄: { lng: 120.3014, lat: 22.6273, province: '台湾省', full: '高雄市' },
  台中: { lng: 120.6736, lat: 24.1477, province: '台湾省', full: '台中市' }
}
for (const [name, entry] of Object.entries(MANUAL)) {
  if (!cities[name]) cities[name] = entry
}

const payload = {
  source: SOURCE,
  generatedAt: new Date().toISOString().slice(0, 10),
  note: 'BD-09 → GCJ-02 → WGS-84；键是城市/区县简称，province 是省级全名，用于省份兜底着色',
  provinceCenters,
  cities,
  areas
}

await writeFile(OUT, JSON.stringify(payload), 'utf8')
const size = (await import('node:fs')).statSync(OUT).size
console.log(`写出 ${OUT}`)
console.log(`城市 ${Object.keys(payload.cities).length} 条 / 区县 ${Object.keys(payload.areas).length} 条 / 省级 ${Object.keys(payload.provinceCenters).length} 条 / 城市重名保留 ${ambiguousCities.size} 个 / 区县重名剔除 ${ambiguousAreas.size} 个 / ${Math.round(size / 1024)} KB`)
