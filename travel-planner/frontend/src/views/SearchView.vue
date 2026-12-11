<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { useRouter } from 'vue-router'

import {
  correctTerm,
  fetchCategoryFacets,
  fetchCities,
  fetchPoiDetail,
  fetchSearchStatus,
  fetchSuggestions,
  searchPoi,
  type CategoryFacets,
  type CityFacet,
  type EntityCategory,
  type PoiDetail,
  type SearchMode
} from '@/api/search'
import type { SearchHit, Suggestion } from '@/api/schema'
import {
  enterDwell,
  leaveDwell,
  trackClick,
  trackFavorite,
  trackLike,
  trackSearch,
  trackShare,
  type TrackTarget
} from '@/telemetry/track'
import { isFavorite, toggleFavorite } from '@/utils/favorites'

/** 页面上的三个 Tab。`all` 不是真实类别，只是「三类混排」的入口。 */
type TabKey = EntityCategory | 'all'

const tabs: Array<{ key: TabKey; label: string; placeholder: string; unit: string }> = [
  { key: 'attraction', label: '景点', placeholder: '试试「西湖」「xixi」「xh」', unit: '个景点' },
  { key: 'restaurant', label: '餐厅', placeholder: '试试「火锅」「川菜」「小吃」', unit: '家餐厅' },
  { key: 'hotel', label: '酒店', placeholder: '试试「民宿」「商务酒店」「西湖」', unit: '家酒店' },
  { key: 'all', label: '全部', placeholder: '三类一起搜，试试「西湖」', unit: '条结果' }
]

/** 类别角标文案。 */
const CATEGORY_LABEL: Record<string, string> = {
  attraction: '景点',
  restaurant: '餐厅',
  hotel: '酒店'
}

/** 封面上的类别符号。库里没有图片字段，用符号 + 渐变做统一封面。 */
const CATEGORY_ICON: Record<string, string> = {
  attraction: '⛰',
  restaurant: '🍜',
  hotel: '🏨'
}

/** 封面渐变的基准色相：景点蓝、餐厅橙、酒店青，各自在小范围内随名称偏移。 */
const CATEGORY_HUE: Record<string, number> = {
  attraction: 212,
  restaurant: 22,
  hotel: 174
}

const router = useRouter()

const keyword = ref('')
const city = ref('')
const cityOptions = ref<CityFacet[]>([])
const cityLoading = ref(false)
const tagDraft = ref('')
const tags = ref<string[]>([])
const minPrice = ref('')
const maxPrice = ref('')

const hits = ref<SearchHit[]>([])
const total = ref(0)
const page = ref(1)
/** 每页条数：四列布局下 12 条正好三整行，不留空位。 */
const size = 12

const searching = ref(false)
const errorMessage = ref('')
/** 是否已经发起过至少一次检索；没检索过就不渲染「没有找到匹配结果」这类空状态。 */
const hasSearched = ref(false)

const statusAvailable = ref<boolean | null>(null)
/** 后端是否支持语义检索（向量 kNN）；不支持时开关不渲染。 */
const semanticAvailable = ref(false)
/** 当前检索模式：关键词 / 智能（语义）。 */
const mode = ref<SearchMode>('keyword')
const correction = ref<{ suggestion: string; corrected: boolean } | null>(null)

const suggestions = ref<Suggestion[]>([])
const suggestOpen = ref(false)
const suggestActive = ref(-1)

/** 详情抽屉：用户点开某张卡片时才拉完整介绍。 */
const detailOpen = ref(false)
const detailLoading = ref(false)
const detailError = ref('')
const detail = ref<PoiDetail | null>(null)
/** 当前打开的卡片，抽屉顶部封面要靠它取色和标题。 */
const detailHit = ref<SearchHit | null>(null)

/** 当前 Tab。默认落在景点，和原来的行为一致。 */
const activeTab = ref<TabKey>('attraction')
/** 各类别条目数，来自 /search/facets，用于 Tab 上的角标。 */
const facets = ref<CategoryFacets>({})
const activeTabMeta = computed(() => tabs.find((tab) => tab.key === activeTab.value) ?? tabs[0])

/* ---------------- 画像采集点 ---------------- */

/**
 * 检索结果类别 → 画像对象类型。
 *
 * <p>后端按 target_type 分开聚合兴趣，景点/餐厅/酒店必须落到不同类型上，
 * 否则画像里「西湖」和「外婆家」会混成同一条泛泛的兴趣。</p>
 */
const TARGET_TYPE: Record<string, string> = {
  attraction: 'ATTRACTION',
  restaurant: 'RESTAURANT',
  hotel: 'HOTEL'
}

/** 把一条检索结果转成埋点对象。 */
function poiTarget(hit: SearchHit): TrackTarget {
  const category = hit.category ?? 'attraction'
  return {
    targetType: TARGET_TYPE[category] ?? 'ATTRACTION',
    targetId: String(hit.id ?? ''),
    targetName: hit.title ?? ''
  }
}

/** 「想去」是轻量表态，不落库，记住本次会话的按钮状态就够。 */
const likedIds = ref<Set<number>>(new Set())
/** 刚分享过的条目，用于给一个「链接已复制」的即时反馈。 */
const sharedId = ref<number | null>(null)

/** 卡片和抽屉都要问「这条收了没」，id 类型不统一，统一在这里转一次。 */
function isFav(hit: SearchHit): boolean {
  return isFavorite(Number(hit.id))
}

/** 采集点：收藏。收藏是画像里权重最高的主动行为，切换时只上报「新增」那一次。 */
function toggleFavoriteOf(hit: SearchHit): void {
  if (typeof hit.id !== 'number') {
    return
  }
  const added = toggleFavorite({
    id: hit.id,
    title: hit.title ?? '',
    category: hit.category ?? 'attraction',
    city: hit.city ?? undefined,
    imageUrl: hit.imageUrl ?? undefined
  })
  if (added) {
    trackFavorite(poiTarget(hit))
  }
}

/** 采集点：点赞（想去）。同一条只记一次，避免连点把得分刷上去。 */
function markLike(hit: SearchHit): void {
  if (typeof hit.id !== 'number' || likedIds.value.has(hit.id)) {
    return
  }
  const next = new Set(likedIds.value)
  next.add(hit.id)
  likedIds.value = next
  trackLike(poiTarget(hit))
}

/** 点击「想去」：记录兴趣后进入新的规划对话，并自动发送「我想去xx」。 */
function wantToVisit(hit: SearchHit): void {
  markLike(hit)
  const place = hit.title?.trim() || hit.city?.trim() || '这个景点'
  closeDetail()
  void router.push({
    name: 'planner',
    query: {
      prompt: `我想去${place}`,
      autoSend: '1'
    }
  })
}

/** 采集点：分享。复制链接失败也照常上报，分享动作本身已经发生。 */
async function sharePoi(hit: SearchHit): Promise<void> {
  if (typeof hit.id !== 'number') {
    return
  }
  const link = `${window.location.origin}/search?poi=${hit.id}`
  try {
    await navigator.clipboard?.writeText(link)
  } catch {
    // 非安全上下文没有剪贴板权限，不阻断埋点
  }
  sharedId.value = hit.id
  window.setTimeout(() => {
    if (sharedId.value === hit.id) {
      sharedId.value = null
    }
  }, 2_000)
  trackShare(poiTarget(hit))
}

let debounceTimer: ReturnType<typeof setTimeout> | null = null
let suggestSeq = 0

const currentPlaceholder = computed(() =>
  mode.value === 'semantic'
    ? '描述你想找的地方，例如「适合带孩子爬山」「安静看水」'
    : activeTabMeta.value.placeholder
)

/** 总页数，至少 1 页，避免「第 1 / 0 页」这种显示。 */
const totalPages = computed(() => Math.max(1, Math.ceil(total.value / size)))

/**
 * 页码条要显示的数字。
 *
 * <p>2071 条 = 208 页，全铺出来会把页面撑爆，所以只给当前页前后各 2 页，
 * 首尾页常驻，中间用省略号，最多 7 个格子。</p>
 */
const pageNumbers = computed<Array<number | 'gap'>>(() => {
  const last = totalPages.value
  const current = page.value
  if (last <= 7) {
    return Array.from({ length: last }, (_, i) => i + 1)
  }
  const start = Math.max(2, current - 2)
  const end = Math.min(last - 1, current + 2)
  const items: Array<number | 'gap'> = [1]
  if (start > 2) {
    items.push('gap')
  }
  for (let i = start; i <= end; i += 1) {
    items.push(i)
  }
  if (end < last - 1) {
    items.push('gap')
  }
  items.push(last)
  return items
})

/** 跳页，越界直接忽略，避免发出 page=0 这种请求。 */
function goPage(target: number): void {
  if (searching.value || target < 1 || target > totalPages.value || target === page.value) {
    return
  }
  void runSearch(target)
}

/** Tab 上显示的数量：全部 = 三类之和。 */
function tabCount(key: TabKey): number | null {
  const data = facets.value
  if (key === 'all') {
    const sum = (data.attraction ?? 0) + (data.restaurant ?? 0) + (data.hotel ?? 0)
    return sum > 0 ? sum : null
  }
  return data[key] ?? null
}

const emptyHint = computed(() => {
  if (searching.value || errorMessage.value) {
    return ''
  }
  // 还没发起过任何检索时，页面上不显示空状态，只留筛选区
  if (!hasSearched.value) {
    return ''
  }
  if (total.value === 0) {
    if (!keyword.value.trim()) {
      return `没有符合条件的${activeTabMeta.value.label}，试试放宽筛选条件`
    }
    // 语义模式识别不到就直接说识别不到，别暗示「这个景点不存在」
    if (mode.value === 'semantic') {
      return '智能搜索没找到相关内容，换个说法或切回关键词检索试试'
    }
    return '没有找到匹配结果'
  }
  return ''
})

/** 标题行：命中在名称里就高亮名称，否则退回纯标题。 */
function titleOf(hit: SearchHit): Array<{ text: string; marked: boolean }> {
  const raw = (hit.highlights ?? {}).name?.[0]
  return parseHighlight(raw ?? hit.title ?? '')
}

/** 副标题行：优先用后端给的 summary 高亮，没有就退回原文。 */
function highlightOf(hit: SearchHit): Array<{ text: string; marked: boolean }> {
  const fragments = hit.highlights ?? {}
  const raw = fragments.summary?.[0] ?? hit.summary ?? ''
  return parseHighlight(raw)
}

/**
 * 去掉地名重复的副标题。
 *
 * <p>知识图谱里很多行 description 就是「大理大理市」这种 city + 行政区名的拼接，
 * 卡片上紧挨着城市角标再显示一遍纯属噪音，等于没写。这里从前往后剥掉重复的城市名，
 * 剥完只剩「市 / 区 / 县」这类后缀（或什么都不剩）时整行不展示。</p>
 */
function summaryText(hit: SearchHit): string {
  const raw = (hit.summary ?? '').trim()
  if (!raw) {
    return ''
  }
  const city = (hit.city ?? '').trim()
  let rest = raw
  if (city) {
    // 最多剥三轮，防止异常数据把正常摘要吃掉
    for (let i = 0; i < 3 && rest.length > city.length; i += 1) {
      if (!rest.startsWith(city)) {
        break
      }
      rest = rest.slice(city.length)
    }
  }
  // 剥完只剩行政区后缀，说明原文就是地名堆叠，没必要显示
  if (/^[市省区县镇州盟旗]{0,2}$/.test(rest)) {
    return ''
  }
  return raw
}

/** 副标题的高亮片段；地名重复被判定为无意义时返回空数组。 */
function summaryOf(hit: SearchHit): Array<{ text: string; marked: boolean }> {
  return summaryText(hit) ? highlightOf(hit) : []
}

function parseHighlight(raw: string): Array<{ text: string; marked: boolean }> {
  const segments: Array<{ text: string; marked: boolean }> = []
  const pattern = /<em>(.*?)<\/em>/gi
  let cursor = 0
  let match: RegExpExecArray | null
  while ((match = pattern.exec(raw)) !== null) {
    if (match.index > cursor) {
      segments.push({ text: raw.slice(cursor, match.index), marked: false })
    }
    segments.push({ text: match[1], marked: true })
    cursor = match.index + match[0].length
  }
  if (cursor < raw.length) {
    segments.push({ text: raw.slice(cursor), marked: false })
  }
  return segments
}

async function loadStatus(): Promise<void> {
  try {
    const status = await fetchSearchStatus()
    statusAvailable.value = status.available === true
    const semantic = (status as { semanticAvailable?: boolean }).semanticAvailable
    semanticAvailable.value = semantic === true
    if (!semanticAvailable.value) {
      mode.value = 'keyword'
    }
  } catch {
    statusAvailable.value = false
    semanticAvailable.value = false
  }
}

/**
 * 切换检索模式。
 *
 * <p>用户已经搜过一次就立刻用新模式重搜——否则切了模式页面毫无变化，
 * 会让人以为开关没生效。没搜过则只改占位提示。</p>
 */
function switchMode(next: SearchMode): void {
  if (mode.value === next) {
    return
  }
  mode.value = next
  correction.value = null
  if (hasSearched.value) {
    void runSearch(1)
  }
}

/** 城市下拉的数据来自景区库本身，库里没有的城市不出现，避免选了却查不到。 */
async function loadCities(): Promise<void> {
  cityLoading.value = true
  try {
    cityOptions.value = await fetchCities(120)
  } catch {
    cityOptions.value = []
  } finally {
    cityLoading.value = false
  }
}

/** 卡片上的「去这里」：直接进入新的规划对话，并自动发送想去的地点。 */
function goHere(hit: SearchHit): void {
  trackClick({
    targetType: 'ITINERARY',
    targetId: String(hit.id ?? ''),
    targetName: hit.title ?? ''
  })
  const place = hit.title?.trim() || hit.city?.trim() || '这个景点'
  void router.push({
    name: 'planner',
    query: {
      prompt: `我想去${place}`,
      autoSend: '1'
    }
  })
}

/**
 * 带着景点去行程规划页。
 *
 * <p>拼一句自然语言需求丢给 PlannerView（它通过 query 参数接收），
 * 用户在搜索页选的城市与景点会预先写进这句话，到规划页就是「已填好、待发送」的状态。</p>
 */
function planTrip(hit: SearchHit): void {
  // 采集点：去规划 = 从「看」走到「走」。这是转化意图，单独记到行程对象上
  trackClick({
    targetType: 'ITINERARY',
    targetId: String(hit.id ?? ''),
    targetName: hit.title ?? ''
  })
  const destination = hit.city?.trim() || city.value.trim()
  const spot = hit.title?.trim() ?? ''
  const parts: string[] = []
  if (destination && spot) {
    parts.push(`去${destination}玩，重点想去${spot}`)
  } else if (spot) {
    parts.push(`想去${spot}`)
  } else if (destination) {
    parts.push(`去${destination}玩`)
  }
  parts.push('帮我排 3 天行程')
  void router.push({ name: 'planner', query: { prompt: parts.join('，') } })
}

function scheduleSuggest(): void {
  if (debounceTimer) {
    clearTimeout(debounceTimer)
  }
  const q = keyword.value.trim()
  if (!q) {
    suggestions.value = []
    suggestOpen.value = false
    return
  }
  debounceTimer = setTimeout(() => {
    void runSuggest(q)
  }, 220)
}

async function runSuggest(q: string): Promise<void> {
  const seq = ++suggestSeq
  try {
    const list = await fetchSuggestions(q, 8)
    if (seq !== suggestSeq) {
      return
    }
    suggestions.value = list
    suggestOpen.value = list.length > 0
    suggestActive.value = -1
  } catch {
    if (seq === suggestSeq) {
      suggestions.value = []
      suggestOpen.value = false
    }
  }
}

function pickSuggestion(item: Suggestion): void {
  keyword.value = item.text ?? ''
  suggestOpen.value = false
  suggestActive.value = -1
  void runSearch(1)
}

function moveSuggest(step: number): void {
  if (!suggestOpen.value || suggestions.value.length === 0) {
    return
  }
  const count = suggestions.value.length
  suggestActive.value = (suggestActive.value + step + count) % count
}

function onEnter(): void {
  if (suggestOpen.value && suggestActive.value >= 0) {
    pickSuggestion(suggestions.value[suggestActive.value])
    return
  }
  suggestOpen.value = false
  void runSearch(1)
}

function addTag(): void {
  const value = tagDraft.value.trim()
  if (!value || tags.value.includes(value)) {
    tagDraft.value = ''
    return
  }
  tags.value = [...tags.value, value]
  tagDraft.value = ''
}

function removeTag(tag: string): void {
  tags.value = tags.value.filter((item) => item !== tag)
}

function onTagKeydown(event: KeyboardEvent): void {
  if (event.key === 'Enter' || event.key === ',') {
    event.preventDefault()
    addTag()
  } else if (event.key === 'Backspace' && !tagDraft.value && tags.value.length > 0) {
    tags.value = tags.value.slice(0, -1)
  }
}

function buildPayload(targetPage: number) {
  const payload: {
    keyword?: string
    city?: string
    tags?: string[]
    minPrice?: number
    maxPrice?: number
    page: number
    size: number
    mode?: SearchMode
    category?: EntityCategory
  } = { page: targetPage, size }
  // 「全部」Tab 不传 category，交给后端三类混排
  if (activeTab.value !== 'all') {
    payload.category = activeTab.value
  }
  const trimmed = keyword.value.trim()
  if (trimmed) {
    payload.keyword = trimmed
  }
  if (city.value.trim()) {
    payload.city = city.value.trim()
  }
  if (tags.value.length > 0) {
    payload.tags = [...tags.value]
  }
  const min = Number.parseFloat(minPrice.value)
  if (Number.isFinite(min)) {
    payload.minPrice = min
  }
  const max = Number.parseFloat(maxPrice.value)
  if (Number.isFinite(max)) {
    payload.maxPrice = max
  }
  // 只有用户真的切到智能模式才传 semantic，关键词模式保持后端默认行为
  if (mode.value === 'semantic' && semanticAvailable.value) {
    payload.mode = 'semantic'
  }
  return payload
}

async function runSearch(targetPage = 1): Promise<void> {
  suggestOpen.value = false
  searching.value = true
  errorMessage.value = ''
  correction.value = null
  hasSearched.value = true
  try {
    const payload = buildPayload(targetPage)
    const result = await searchPoi(payload)
    // 页码分页：每次都是一整页替换，不做追加
    hits.value = result.hits ?? []
    total.value = result.total ?? 0
    page.value = result.page ?? targetPage
    // 采集点：检索词。只在第一页且有关键词时记，翻页不重复记同一次搜索
    const trimmed = keyword.value.trim()
    if (targetPage === 1 && trimmed) {
      trackSearch(trimmed)
    }
    if (total.value === 0 && keyword.value.trim()) {
      await detectCorrection(keyword.value.trim())
    }
  } catch (error: unknown) {
    errorMessage.value = error instanceof Error ? error.message : '检索失败'
    hits.value = []
    total.value = 0
  } finally {
    searching.value = false
  }
}

/** 切换 Tab：清空结果并按新类别重新浏览（关键词保留，用户可能想跨类搜同一个词）。 */
function switchTab(key: TabKey): void {
  if (activeTab.value === key) {
    return
  }
  // 采集点：切类别 = 品类偏好。看景点还是找吃的，是旅游画像里最基础的分叉
  const label = tabs.find((tab) => tab.key === key)?.label ?? key
  trackClick({ targetType: 'PAGE', targetId: `search:tab:${key}`, targetName: label })
  activeTab.value = key
  hits.value = []
  total.value = 0
  void runSearch(1)
}

async function loadFacets(): Promise<void> {
  facets.value = await fetchCategoryFacets(city.value.trim() || undefined)
}

/** 换城市后，类别数量与结果都要跟着变。 */
function onCityChange(): void {
  void loadFacets()
  void runSearch(1)
}

/** 零结果时检查是否拼错，给出「你是不是要找」提示。 */
async function detectCorrection(term: string): Promise<void> {
  try {
    const result = await correctTerm(term)
    if (result.corrected && result.suggestion && result.suggestion !== term) {
      correction.value = { suggestion: result.suggestion, corrected: true }
    }
  } catch {
    correction.value = null
  }
}

function applyCorrection(): void {
  if (!correction.value) {
    return
  }
  keyword.value = correction.value.suggestion
  void runSearch(1)
}

/** 价格单位跟着类别走，否则「西湖 ¥80」看不出是门票还是房价。 */
function priceUnit(hit: SearchHit): string {
  if (hit.category === 'hotel') {
    return '/晚'
  }
  if (hit.category === 'restaurant') {
    return '/人'
  }
  return ' 起'
}

/**
 * 名称 → 稳定色相偏移。
 *
 * <p>让同类别的卡片封面颜色有细微差别，避免一整屏都是同一块蓝色；
 * 同名条目每次刷新颜色一致（纯函数，不用随机数）。</p>
 */
function hueOf(hit: SearchHit): number {
  const base = CATEGORY_HUE[hit.category ?? 'attraction'] ?? 212
  let seed = 0
  const text = hit.title ?? ''
  for (let i = 0; i < text.length; i += 1) {
    seed = (seed * 31 + text.charCodeAt(i)) % 360
  }
  return base + (seed % 36) - 18
}

/** 封面渐变，写成 CSS 变量交给样式消费。 */
function coverStyle(hit: SearchHit): Record<string, string> {
  const hue = hueOf(hit)
  return {
    '--cover-from': `hsl(${(hue + 360) % 360} 62% 58%)`,
    '--cover-to': `hsl(${(hue + 34) % 360} 58% 38%)`
  }
}

/** 封面上的大字：取名称第一个字，没有名称时用类别符号兜底。 */
function glyphOf(hit: SearchHit): string {
  const title = (hit.title ?? '').trim()
  return title ? title.slice(0, 1) : CATEGORY_ICON[hit.category ?? 'attraction'] ?? '·'
}

/** 图片加载失败/超时的条目，记下来退回渐变封面，避免整屏破图。 */
const brokenImages = ref<Set<string>>(new Set())

function coverImageOf(hit: SearchHit): string {
  const url = (hit.imageUrl ?? '').trim()
  if (!url || brokenImages.value.has(url)) {
    return ''
  }
  return url
}

function onCoverError(url: string): void {
  const next = new Set(brokenImages.value)
  next.add(url)
  brokenImages.value = next
}

/** 打开详情抽屉：先用列表已有的字段把壳渲染出来，再用接口返回的完整数据覆盖。 */
async function openDetail(hit: SearchHit): Promise<void> {
  // 采集点：点击进详情。这是「有点兴趣」的分界线，权重 1
  trackClick(poiTarget(hit))
  // 采集点：停留计时开始。关抽屉、切到另一个对象或关页面时结算
  enterDwell(poiTarget(hit))
  detailHit.value = hit
  detail.value = null
  detailError.value = ''
  detailOpen.value = true
  detailLoading.value = true
  try {
    const id = hit.id
    if (typeof id !== 'number') {
      throw new Error('这条结果缺少编号，无法加载详情')
    }
    detail.value = await fetchPoiDetail(id)
  } catch (error: unknown) {
    detailError.value = error instanceof Error ? error.message : '详情加载失败'
  } finally {
    detailLoading.value = false
  }
}

function closeDetail(): void {
  // 采集点：停留结算。看完就关，这次停留的分钟数会折成兴趣得分
  leaveDwell()
  detailOpen.value = false
  detailHit.value = null
  detail.value = null
  detailError.value = ''
}

let previousBodyOverflow = ''

watch(detailOpen, (open) => {
  if (!open) {
    document.body.style.overflow = previousBodyOverflow
    return
  }

  previousBodyOverflow = document.body.style.overflow
  document.body.style.overflow = 'hidden'
})

/** 详细介绍按换行分段，避免一整段文字糊在抽屉里。 */
function detailParagraphs(): string[] {
  const text = detail.value?.detail || detail.value?.summary || ''
  return text
    .split(/\n+/)
    .map((line) => line.trim())
    .filter((line) => line.length > 0)
}

/** 抽屉里的坐标展示，保留 4 位小数够用且不冗长。 */
function coordText(): string {
  const lat = detail.value?.latitude
  const lng = detail.value?.longitude
  if (typeof lat !== 'number' || typeof lng !== 'number') {
    return ''
  }
  return `${lat.toFixed(4)}, ${lng.toFixed(4)}`
}

function onDetailKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape' && detailOpen.value) {
    closeDetail()
  }
}

/** 换页后回到结果区顶部，否则用户会停在页面底部看不到新内容。 */
async function goPageAndScroll(target: number): Promise<void> {
  goPage(target)
  await nextTick()
  document.querySelector('.result-head')?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

watch(keyword, () => {
  scheduleSuggest()
})

onBeforeUnmount(() => {
  if (debounceTimer) {
    clearTimeout(debounceTimer)
  }
  window.removeEventListener('keydown', onDetailKeydown)
  document.body.style.overflow = previousBodyOverflow
})

// 支持 Esc 关闭详情弹窗
window.addEventListener('keydown', onDetailKeydown)

void loadStatus()
void loadCities()
void loadFacets()
// 进页面先按当前 Tab 浏览一批，空页面没有意义
void runSearch(1)
</script>

<template>
  <section class="search-page">
    <header class="hero">
      <p class="eyebrow">FULL-TEXT SEARCH</p>
      <h1>景点 · 餐厅 · 酒店检索</h1>
      <p v-if="statusAvailable === false" class="status-off">
        检索后端当前不可用，页面会返回空结果；请确认 Elasticsearch 与 travel_poi 索引已就绪。
      </p>
    </header>

    <nav class="tabs" role="tablist" aria-label="实体类型">
      <button
        v-for="tab in tabs"
        :key="tab.key"
        type="button"
        role="tab"
        class="tab"
        :class="{ active: activeTab === tab.key }"
        :aria-selected="activeTab === tab.key"
        @click="switchTab(tab.key)"
      >
        {{ tab.label }}
        <span v-if="tabCount(tab.key) !== null" class="tab-count">{{ tabCount(tab.key) }}</span>
      </button>
    </nav>

    <div class="panel">
      <div class="search-box">
        <div class="keyword-wrap">
          <input
            v-model="keyword"
            :placeholder="currentPlaceholder"
            autocomplete="off"
            @keydown.enter.prevent="onEnter"
            @keydown.down.prevent="moveSuggest(1)"
            @keydown.up.prevent="moveSuggest(-1)"
            @keydown.esc="suggestOpen = false"
            @blur="suggestOpen = false"
          />
          <ul v-if="suggestOpen" class="suggest">
            <li
              v-for="(item, index) in suggestions"
              :key="`${item.text}-${index}`"
              :class="{ active: suggestActive === index }"
              @mousedown.prevent="pickSuggestion(item)"
            >
              <span class="suggest-text">{{ item.text }}</span>
              <span v-if="item.city" class="suggest-city">{{ item.city }}</span>
            </li>
          </ul>
        </div>
        <button class="primary" type="button" :disabled="searching" @click="runSearch(1)">
          {{ searching ? '检索中…' : '检索' }}
        </button>
      </div>

      <div v-if="semanticAvailable" class="mode-switch" role="group" aria-label="检索模式">
        <button
          type="button"
          class="mode-btn"
          :class="{ active: mode === 'keyword' }"
          @click="switchMode('keyword')"
        >
          关键词
        </button>
        <button
          type="button"
          class="mode-btn"
          :class="{ active: mode === 'semantic' }"
          @click="switchMode('semantic')"
        >
          智能搜索
        </button>
        <span class="mode-hint">
          {{
            mode === 'semantic'
              ? '按意思找，能搜到景区名里没有的说法（如「爬山」）'
              : '按字面匹配，支持中文分词、拼音与错别字纠正'
          }}
        </span>
      </div>

      <div class="filters">
        <label>
          城市
          <select v-model="city" :disabled="cityLoading" @change="onCityChange">
            <option value="">全部城市</option>
            <option v-for="item in cityOptions" :key="item.city" :value="item.city">
              {{ item.city }}（{{ item.count }}）
            </option>
          </select>
        </label>
        <label>
          标签
          <span class="tag-input">
            <span v-for="tag in tags" :key="tag" class="tag-chip">
              {{ tag }}
              <button type="button" class="tag-remove" @click="removeTag(tag)">×</button>
            </span>
            <input
              v-model="tagDraft"
              placeholder="回车添加"
              @keydown="onTagKeydown"
              @blur="addTag"
            />
          </span>
        </label>
        <label class="price">
          价格
          <span class="price-range">
            <input v-model="minPrice" inputmode="decimal" placeholder="最低" />
            <span>—</span>
            <input v-model="maxPrice" inputmode="decimal" placeholder="最高" />
          </span>
        </label>
        <button type="button" class="ghost" :disabled="searching" @click="runSearch(1)">
          应用筛选
        </button>
      </div>
    </div>

    <p v-if="errorMessage" class="error">{{ errorMessage }}</p>

    <div v-if="correction" class="correction">
      没有找到「{{ keyword }}」，你是不是要找
      <button type="button" class="link" @click="applyCorrection">
        {{ correction.suggestion }}
      </button>
      ？
    </div>

    <template v-if="hasSearched">
      <div class="result-head">
        <span>共 {{ total }} 条</span>
        <span v-if="hits.length > 0">当前显示 {{ hits.length }} 条</span>
      </div>

      <ul v-if="hits.length > 0" class="cards">
        <li
          v-for="hit in hits"
          :key="`${hit.category ?? 'poi'}-${hit.id}`"
          class="card"
          :class="`card-${hit.category ?? 'poi'}`"
          role="button"
          tabindex="0"
          @click="openDetail(hit)"
          @keydown.enter.prevent="openDetail(hit)"
        >
          <div class="cover" :style="coverStyle(hit)">
            <img
              v-if="coverImageOf(hit)"
              class="cover-img"
              :src="coverImageOf(hit)"
              :alt="hit.title ?? ''"
              loading="lazy"
              referrerpolicy="no-referrer"
              @error="onCoverError(coverImageOf(hit))"
            />
            <span v-else class="cover-icon">{{ CATEGORY_ICON[hit.category ?? 'attraction'] }}</span>
            <span v-if="!coverImageOf(hit)" class="cover-glyph">{{ glyphOf(hit) }}</span>
            <button
              type="button"
              class="fav-btn"
              :class="{ on: isFav(hit) }"
              :aria-label="isFav(hit) ? '取消收藏' : '收藏'"
              :title="isFav(hit) ? '取消收藏' : '收藏'"
              @click.stop="toggleFavoriteOf(hit)"
              @keydown.enter.stop
            >
              {{ isFav(hit) ? '♥' : '♡' }}
            </button>
          </div>
          <div class="card-head">
            <h2>
              <span v-if="hit.category && activeTab === 'all'" class="badge">
                {{ CATEGORY_LABEL[hit.category] ?? hit.category }}
              </span>
              <template v-for="(segment, index) in titleOf(hit)" :key="index">
                <mark v-if="segment.marked">{{ segment.text }}</mark>
                <span v-else>{{ segment.text }}</span>
              </template>
            </h2>
            <span v-if="hit.city" class="city">{{ hit.city }}</span>
          </div>
          <p v-if="summaryText(hit)" class="summary">
            <template v-for="(segment, index) in summaryOf(hit)" :key="index">
              <mark v-if="segment.marked">{{ segment.text }}</mark>
              <span v-else>{{ segment.text }}</span>
            </template>
          </p>
          <div class="card-foot">
            <span class="meta">
              <span v-if="hit.rating" class="rating">★ {{ hit.rating.toFixed(1) }}</span>
              <span v-if="hit.price" class="price">¥{{ Math.round(hit.price) }}{{ priceUnit(hit) }}</span>
              <span v-if="!hit.rating && !hit.price && hit.sourceName" class="source">
                {{ hit.sourceName }}
              </span>
            </span>
            <button
              type="button"
              class="go-plan"
              @click.stop="goHere(hit)"
              @keydown.enter.stop
            >
              去这里
            </button>
          </div>
        </li>
      </ul>

      <p v-else-if="emptyHint" class="empty">{{ emptyHint }}</p>

      <nav v-if="totalPages > 1" class="pager" aria-label="分页">
        <button
          type="button"
          class="pager-btn"
          :disabled="page <= 1 || searching"
          @click="goPageAndScroll(page - 1)"
        >
          上一页
        </button>
        <template v-for="(item, index) in pageNumbers" :key="`${item}-${index}`">
          <span v-if="item === 'gap'" class="pager-gap">…</span>
          <button
            v-else
            type="button"
            class="pager-btn"
            :class="{ active: item === page }"
            :disabled="searching"
            @click="goPageAndScroll(item)"
          >
            {{ item }}
          </button>
        </template>
        <button
          type="button"
          class="pager-btn"
          :disabled="page >= totalPages || searching"
          @click="goPageAndScroll(page + 1)"
        >
          下一页
        </button>
        <span class="pager-info">第 {{ page }} / {{ totalPages }} 页</span>
      </nav>
    </template>

    <!-- 详情弹窗：传送到 body，避免页面容器的 transform/filter 改变 fixed 定位基准 -->
    <Teleport to="body">
      <div v-if="detailOpen" class="drawer-mask" @click.self="closeDetail">
        <aside class="drawer" role="dialog" aria-modal="true" aria-label="详情">
        <header
          class="drawer-cover"
          :style="detailHit ? coverStyle(detailHit) : undefined"
        >
          <img
            v-if="detail?.imageUrl"
            class="cover-img"
            :src="detail.imageUrl"
            :alt="detail?.name ?? ''"
            referrerpolicy="no-referrer"
          />
          <span v-else class="cover-icon">{{ CATEGORY_ICON[detailHit?.category ?? 'attraction'] }}</span>
          <span v-if="!detail?.imageUrl" class="drawer-glyph">
            {{ detailHit ? glyphOf(detailHit) : '·' }}
          </span>
          <button type="button" class="drawer-close" aria-label="关闭" @click="closeDetail">
            ×
          </button>
        </header>

        <div class="drawer-body">
          <div class="drawer-title">
            <h2>{{ detail?.name || detailHit?.title }}</h2>
            <span v-if="detail?.category" class="badge">
              {{ CATEGORY_LABEL[detail.category] ?? detail.category }}
            </span>
          </div>
          <p class="drawer-sub">
            <span v-if="detail?.city">{{ detail.city }}</span>
            <span v-if="detail?.district">{{ detail.district }}</span>
            <span v-if="detail?.address && detail.address !== `${detail.city ?? ''}${detail.district ?? ''}`">
              {{ detail.address }}
            </span>
          </p>

          <div class="drawer-stats">
            <div v-if="detail?.rating" class="stat">
              <span class="stat-label">评分</span>
              <span class="stat-value rating">★ {{ detail.rating.toFixed(1) }}</span>
            </div>
            <div v-if="detail?.price" class="stat">
              <span class="stat-label">参考价</span>
              <span class="stat-value price">
                ¥{{ Math.round(detail.price) }}/{{ detail.priceUnit ?? '起' }}
              </span>
            </div>
            <div v-if="coordText()" class="stat">
              <span class="stat-label">坐标</span>
              <span class="stat-value mono">{{ coordText() }}</span>
            </div>
          </div>

          <div v-if="detail?.tags && detail.tags.length > 0" class="drawer-tags">
            <span v-for="tag in detail.tags" :key="tag" class="drawer-tag">{{ tag }}</span>
          </div>

          <p v-if="detailLoading" class="drawer-hint">正在加载介绍…</p>
          <p v-else-if="detailError" class="drawer-hint error">{{ detailError }}</p>
          <div v-else class="drawer-text">
            <p v-for="(para, index) in detailParagraphs()" :key="index">{{ para }}</p>
          </div>

          <p v-if="detail?.sourceName" class="drawer-source">资料来源：{{ detail.sourceName }}</p>
        </div>

        <footer class="drawer-foot">
          <div v-if="detailHit" class="drawer-actions">
            <button
              type="button"
              class="action-btn"
              :class="{ on: likedIds.has(Number(detailHit.id)) }"
              @click="wantToVisit(detailHit)"
            >
              {{ likedIds.has(Number(detailHit.id)) ? '已想去' : '想去' }}
            </button>
            <button
              type="button"
              class="action-btn"
              :class="{ on: isFav(detailHit) }"
              @click="toggleFavoriteOf(detailHit)"
            >
              {{ isFav(detailHit) ? '已收藏' : '收藏' }}
            </button>
            <button type="button" class="action-btn" @click="sharePoi(detailHit)">
              {{ sharedId === Number(detailHit.id) ? '已复制' : '分享' }}
            </button>
          </div>
          <button
            v-if="detailHit"
            type="button"
            class="go-plan"
            @click="planTrip(detailHit)"
          >
            用这个安排行程
          </button>
        </footer>
        </aside>
      </div>
    </Teleport>
  </section>
</template>

<style scoped>
.search-page {
  display: grid;
  gap: 14px;
  max-width: 1680px;
  margin: 0 auto;
  padding: 4px 0 8px;
  box-sizing: border-box;
}

.hero h1 {
  margin: 2px 0 6px;
  font-size: clamp(24px, 2.6vw, 32px);
  line-height: 1.2;
}

.eyebrow {
  margin: 0;
  color: #2563eb;
  font-size: 12px;
  font-weight: 800;
  letter-spacing: 0.12em;
}

.intro {
  margin: 0;
  color: #64748b;
}

.status-off {
  margin: 10px 0 0;
  padding: 10px 14px;
  border-radius: 10px;
  background: #fef2f2;
  color: #b91c1c;
  font-size: 13px;
}

.panel {
  display: grid;
  gap: 12px;
  padding: 16px 18px;
  border: 1px solid #dbe3ef;
  border-radius: 18px;
  background: #ffffff;
  box-shadow: 0 14px 40px rgb(15 23 42 / 6%);
}

.search-box {
  display: flex;
  gap: 12px;
}

.keyword-wrap {
  position: relative;
  flex: 1;
}

.keyword-wrap > input {
  width: 100%;
  box-sizing: border-box;
  padding: 12px 14px;
  border: 1px solid #cbd5e1;
  border-radius: 12px;
  font: inherit;
}

.suggest {
  position: absolute;
  z-index: 20;
  top: calc(100% + 6px);
  left: 0;
  right: 0;
  margin: 0;
  padding: 6px;
  border: 1px solid #dbe3ef;
  border-radius: 12px;
  background: #ffffff;
  box-shadow: 0 18px 40px rgb(15 23 42 / 12%);
  list-style: none;
}

.suggest li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 9px 12px;
  border-radius: 8px;
  cursor: pointer;
}

.suggest li.active,
.suggest li:hover {
  background: #eff6ff;
}

.suggest-text {
  font-weight: 600;
}

.suggest-city {
  color: #94a3b8;
  font-size: 12px;
}

.filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px 16px;
}

.mode-switch {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 2px;
}

.mode-btn {
  padding: 7px 16px;
  border: 1px solid #cbd5e1;
  border-radius: 999px;
  background: #fff;
  color: #475569;
  font: inherit;
  font-size: 13px;
  cursor: pointer;
  transition:
    background 0.15s,
    border-color 0.15s,
    color 0.15s;
}

.mode-btn:hover {
  border-color: #94a3b8;
  color: #1e293b;
}

.mode-btn.active {
  border-color: #2563eb;
  background: #2563eb;
  color: #fff;
  font-weight: 600;
}

.mode-hint {
  color: #94a3b8;
  font-size: 12px;
}

.filters label {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  color: #475569;
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
}

.filters input {
  padding: 8px 11px;
  border: 1px solid #cbd5e1;
  border-radius: 10px;
  font: inherit;
}

.filters select {
  min-width: 142px;
  padding: 8px 11px;
  border: 1px solid #cbd5e1;
  border-radius: 10px;
  background: #ffffff;
  font: inherit;
  cursor: pointer;
}

.tag-input {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-width: 200px;
  padding: 6px 8px;
  border: 1px solid #cbd5e1;
  border-radius: 10px;
}

.tag-input input {
  flex: 1;
  min-width: 80px;
  padding: 2px 0;
  border: none;
  outline: none;
}

.tag-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 8px;
  border-radius: 999px;
  background: #eff6ff;
  color: #1d4ed8;
  font-size: 12px;
  font-weight: 600;
}

.tag-remove {
  border: none;
  background: none;
  color: #1d4ed8;
  cursor: pointer;
  font-size: 14px;
  line-height: 1;
}

.price-range {
  display: flex;
  align-items: center;
  gap: 6px;
}

.price-range input {
  width: 88px;
}

button {
  font: inherit;
  cursor: pointer;
}

button.primary {
  padding: 12px 24px;
  border: 1px solid #2563eb;
  border-radius: 12px;
  background: #2563eb;
  color: #ffffff;
}

button.ghost {
  padding: 9px 18px;
  border: 1px solid #cbd5e1;
  border-radius: 10px;
  background: #ffffff;
}

button:disabled {
  cursor: not-allowed;
  opacity: 0.6;
}

.error {
  margin: 0;
  color: #b91c1c;
}

.correction {
  padding: 12px 16px;
  border: 1px solid #fde68a;
  border-radius: 12px;
  background: #fffbeb;
  color: #92400e;
}

button.link {
  border: none;
  background: none;
  padding: 0;
  color: #b45309;
  font-weight: 700;
  text-decoration: underline;
}

.result-head {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 8px 4px 0;
  color: #64748b;
  font-size: 13px;
  /* 翻页后 scrollIntoView 落点，留一点上边距，别贴着视口顶 */
  scroll-margin-top: 16px;
}

/* 页码条：居中，两端对齐留白 */
.pager {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: center;
  gap: 6px;
  width: fit-content;
  max-width: 100%;
  margin: 24px auto 0;
  padding: 10px 14px;
  border: 1px solid rgba(255, 255, 255, 0.86);
  border-radius: 18px;
  background: rgba(255, 255, 255, 0.84);
  box-shadow: 0 18px 46px rgba(15, 23, 42, 0.14);
  backdrop-filter: blur(18px) saturate(1.2);
  -webkit-backdrop-filter: blur(18px) saturate(1.2);
}

.pager-btn {
  min-width: 34px;
  height: 34px;
  padding: 0 10px;
  border: 1px solid rgba(203, 213, 225, 0.9);
  background: rgba(255, 255, 255, 0.86);
  border-radius: 9px;
  background: #ffffff;
  color: #475569;
  font-size: 13px;
  line-height: 1;
  transition:
    border-color 0.15s ease,
    color 0.15s ease,
    background-color 0.15s ease;
}

.pager-btn:hover:not(:disabled) {
  border-color: #2563eb;
  color: #1d4ed8;
}

.pager-btn.active {
  border-color: #2563eb;
  background: #2563eb;
  color: #ffffff;
  font-weight: 650;
}

.pager-btn:disabled {
  cursor: not-allowed;
  opacity: 0.45;
}

.pager-gap {
  padding: 0 2px;
  color: #94a3b8;
}

.pager-info {
  margin-left: 8px;
  color: #94a3b8;
  font-size: 12px;
}

/* 四列卡片墙；窄屏逐级退到 3 / 2 / 1 列 */
.cards {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 16px;
  margin: 0;
  padding: 0;
  list-style: none;
}

@media (max-width: 1200px) {
  .cards {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

@media (max-width: 900px) {
  .cards {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 620px) {
  .cards {
    grid-template-columns: minmax(0, 1fr);
  }
}

/* 三类 Tab：下方细线 + 激活态实心，和卡片风格保持一致 */
.tabs {
  display: flex;
  gap: 6px;
  padding: 5px;
  border: 1px solid #e2e8f0;
  border-radius: 14px;
  background: #f8fafc;
}

.tab {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 9px 18px;
  border: none;
  border-radius: 10px;
  background: transparent;
  color: #475569;
  font-size: 14px;
  font-weight: 500;
  cursor: pointer;
  transition: background-color 0.15s ease, color 0.15s ease, box-shadow 0.15s ease;
}

.tab:hover {
  color: #0f172a;
  background: #eef2f8;
}

.tab.active {
  background: #ffffff;
  color: #0f172a;
  box-shadow: 0 2px 10px rgb(15 23 42 / 8%);
}

.tab-count {
  padding: 1px 7px;
  border-radius: 999px;
  background: #e2e8f0;
  color: #64748b;
  font-size: 11px;
  font-weight: 500;
}

.tab.active .tab-count {
  background: #dbeafe;
  color: #1d4ed8;
}

/* 混排结果里的类别角标 */
.badge {
  display: inline-block;
  margin-right: 8px;
  padding: 2px 8px;
  border-radius: 6px;
  background: #eff6ff;
  color: #2563eb;
  font-size: 11px;
  font-weight: 600;
  vertical-align: middle;
}

/* 卡片：整张可点，顶部固定高封面，正文两行截断，底部贴底 */
.card {
  display: flex;
  flex-direction: column;
  padding: 0 0 12px;
  border: 1px solid #e2e8f0;
  border-radius: 12px;
  background: #ffffff;
  overflow: hidden;
  cursor: pointer;
  transition:
    border-color 0.15s ease,
    box-shadow 0.15s ease,
    transform 0.15s ease;
}

.card:hover {
  border-color: #c7d5ea;
  box-shadow: 0 10px 24px rgb(15 23 42 / 10%);
  transform: translateY(-2px);
}

.card:focus-visible {
  outline: 2px solid #2563eb;
  outline-offset: 2px;
}

/* 封面：库里没有图片字段，用「类别色 + 名称首字」生成稳定且互不相同的封面 */
.cover {
  position: relative;
  height: clamp(132px, 11vw, 176px);
  background-image: linear-gradient(135deg, var(--cover-from), var(--cover-to));
  overflow: hidden;
}

/* 斜向高光，让纯色渐变不至于太平 */
.cover::after {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(115deg, rgb(255 255 255 / 22%) 0%, transparent 45%, rgb(0 0 0 / 10%) 100%);
}

/* 实景图铺满封面；失败时组件会卸载它，退回下面的渐变 + 首字 */
.cover-img {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

.drawer-cover .cover-img {
  object-fit: cover;
  object-position: center;
  background: rgb(15 23 42 / 8%);
}

.cover-icon {
  position: absolute;
  z-index: 1;
  top: 8px;
  left: 10px;
  font-size: 14px;
  opacity: 0.9;
  filter: drop-shadow(0 1px 2px rgb(0 0 0 / 25%));
}

.cover-glyph {
  position: absolute;
  z-index: 1;
  right: 10px;
  bottom: -6px;
  color: rgb(255 255 255 / 26%);
  font-size: 56px;
  font-weight: 700;
  line-height: 1;
  letter-spacing: -2px;
  user-select: none;
}

.card-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
  padding: 12px 14px 0;
}

.card-head h2 {
  margin: 0;
  font-size: 15px;
  font-weight: 700;
  line-height: 1.4;
  /* 长景点名最多两行，不许把卡片撑高 */
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.city {
  flex-shrink: 0;
  padding: 1px 8px;
  border-radius: 999px;
  background: #f1f5f9;
  color: #475569;
  font-size: 11px;
  line-height: 1.7;
}

.summary {
  margin: 7px 14px 0;
  color: #64748b;
  font-size: 12.5px;
  line-height: 1.55;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

mark {
  padding: 0 2px;
  border-radius: 3px;
  background: #fef08a;
  color: inherit;
}

.card-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  /* 卡片等高时按钮统一贴底 */
  margin-top: auto;
  padding: 12px 14px 0;
  color: #94a3b8;
  font-size: 12px;
}

.card-foot .meta {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  min-height: 18px;
}

.card-foot .source {
  color: #a8b3c2;
  font-size: 11px;
}

.card-foot .rating {
  color: #f59e0b;
  font-weight: 600;
}

.card-foot .price {
  color: #0f766e;
  font-weight: 600;
}

.card-foot .go-plan {
  margin-left: auto;
}

/* 主操作放在最右，把「看一眼」和「去安排」分开 */
.go-plan {
  margin-left: auto;
  padding: 5px 14px;
  border: 1px solid #2563eb;
  border-radius: 999px;
  background: #2563eb;
  color: #ffffff;
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
}

.go-plan:hover {
  background: #1d4ed8;
  border-color: #1d4ed8;
}

.empty {
  padding: 32px;
  border: 1px dashed #cbd5e1;
  border-radius: 16px;
  color: #64748b;
  text-align: center;
}

/* ---------- 详情抽屉 ---------- */

.drawer-mask {
  position: fixed;
  inset: 0;
  z-index: 60;
  display: flex;
  align-items: safe center;
  justify-content: safe center;
  padding: 28px;
  overflow-y: auto;
  overscroll-behavior: contain;
  background: rgb(15 23 42 / 42%);
  backdrop-filter: blur(4px);
  animation: mask-in 0.18s ease;
}

.drawer {
  position: fixed;
  top: 50%;
  left: 50%;
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(280px, 340px);
  grid-template-rows: auto auto;
  width: min(880px, calc(100vw - 56px));
  max-height: min(86vh, 920px);
  max-height: min(calc(100dvh - 56px), 920px);
  margin: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  border-radius: 22px;
  background: #ffffff;
  box-shadow: 0 32px 90px rgb(15 23 42 / 28%);
  transform: translate(-50%, -50%);
  animation: drawer-in 0.22s cubic-bezier(0.22, 1, 0.36, 1);
  scrollbar-width: thin;
  scrollbar-color: rgba(148, 163, 184, 0.65) transparent;
}

.drawer::-webkit-scrollbar {
  width: 8px;
}

.drawer::-webkit-scrollbar-thumb {
  border-radius: 999px;
  background: rgba(148, 163, 184, 0.55);
}

.drawer-cover {
  position: sticky;
  top: 0;
  align-self: start;
  grid-column: 2;
  grid-row: 1 / span 2;
  min-height: 460px;
  height: min(86vh, 920px);
  max-height: 100%;
  border-radius: 0 22px 22px 0;
  background-image: linear-gradient(135deg, var(--cover-from), var(--cover-to));
}

.drawer-cover::after {
  content: '';
  position: absolute;
  inset: 0;
  background:
    linear-gradient(180deg, rgb(15 23 42 / 10%) 0%, transparent 34%, rgb(15 23 42 / 18%) 100%),
    linear-gradient(115deg, rgb(255 255 255 / 18%) 0%, transparent 52%, rgb(0 0 0 / 10%) 100%);
}

.drawer-glyph {
  position: absolute;
  z-index: 1;
  right: 22px;
  bottom: -14px;
  color: rgb(255 255 255 / 24%);
  font-size: 96px;
  font-weight: 700;
  line-height: 1;
  user-select: none;
}

.drawer-close {
  position: absolute;
  z-index: 2;
  top: 12px;
  right: 12px;
  width: 32px;
  height: 32px;
  border: none;
  border-radius: 50%;
  background: rgb(15 23 42 / 35%);
  color: #ffffff;
  font-size: 20px;
  line-height: 1;
}

.drawer-close:hover {
  background: rgb(15 23 42 / 55%);
}

.drawer-body {
  grid-column: 1;
  grid-row: 1;
  min-height: 0;
  overflow: visible;
  padding: 24px 26px 24px;
}

.drawer-title {
  display: flex;
  align-items: center;
  gap: 10px;
}

.drawer-title h2 {
  margin: 0;
  font-size: 20px;
  line-height: 1.35;
}

.drawer-sub {
  margin: 6px 0 0;
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  color: #64748b;
  font-size: 13px;
}

.drawer-stats {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 16px;
}

.stat {
  display: grid;
  gap: 2px;
  padding: 8px 14px;
  border-radius: 10px;
  background: #f8fafc;
}

.stat-label {
  color: #94a3b8;
  font-size: 11px;
}

.stat-value {
  color: #0f172a;
  font-size: 16px;
  font-weight: 650;
}

.stat-value.rating {
  color: #f59e0b;
}

.stat-value.price {
  color: #0f766e;
}

.stat-value.mono {
  font-size: 13px;
  font-weight: 500;
  font-variant-numeric: tabular-nums;
}

.drawer-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 14px;
}

.drawer-tag {
  padding: 3px 10px;
  border-radius: 999px;
  background: #eff6ff;
  color: #1d4ed8;
  font-size: 12px;
}

.drawer-text {
  margin-top: 18px;
  padding-top: 16px;
  border-top: 1px solid #eef2f7;
}

.drawer-text p {
  margin: 0 0 12px;
  color: #334155;
  font-size: 14px;
  line-height: 1.75;
  text-align: justify;
}

.drawer-hint {
  margin: 20px 0 0;
  color: #94a3b8;
  font-size: 13px;
}

.drawer-hint.error {
  color: #b91c1c;
}

.drawer-source {
  margin: 18px 0 0;
  color: #a8b3c2;
  font-size: 12px;
}

.drawer-foot {
  position: sticky;
  bottom: 0;
  z-index: 4;
  grid-column: 1;
  grid-row: 2;
  display: flex;
  flex-shrink: 0;
  align-items: center;
  justify-content: flex-end;
  gap: 10px;
  padding: 14px 26px;
  border-top: 1px solid #eef2f7;
  background: rgba(255, 255, 255, 0.96);
  backdrop-filter: blur(12px);
  -webkit-backdrop-filter: blur(12px);
}

/* 收藏 / 想去 / 分享：三个采集点的入口，靠左排，和「安排行程」分开 */
.drawer-actions {
  display: flex;
  gap: 8px;
  margin-right: auto;
}

.action-btn {
  padding: 7px 14px;
  border: 1px solid #dbe3ef;
  border-radius: 8px;
  background: #f8fafc;
  color: #475569;
  font-size: 13px;
  cursor: pointer;
  transition:
    border-color 0.15s ease,
    color 0.15s ease,
    background 0.15s ease;
}

.action-btn:hover {
  border-color: #93c5fd;
  color: #1d4ed8;
}

/* 已表态：按钮变实心蓝，用户一眼能看出这条点过了 */
.action-btn.on {
  border-color: #2563eb;
  background: #2563eb;
  color: #ffffff;
}

/* 卡片右上角的收藏心：半透明黑底保证压在任何实景图上都看得清 */
.fav-btn {
  position: absolute;
  top: 8px;
  right: 8px;
  z-index: 2;
  width: 28px;
  height: 28px;
  padding: 0;
  border: none;
  border-radius: 50%;
  background: rgb(15 23 42 / 45%);
  color: #ffffff;
  font-size: 15px;
  line-height: 1;
  cursor: pointer;
  backdrop-filter: blur(4px);
  transition:
    background 0.15s ease,
    transform 0.15s ease;
}

.fav-btn:hover {
  background: rgb(15 23 42 / 70%);
  transform: scale(1.08);
}

.fav-btn.on {
  background: rgb(225 29 72 / 88%);
}

@keyframes mask-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}

@media (max-width: 640px) {
  .drawer-mask {
    padding: 0;
  }

  .drawer {
    top: 0;
    left: 0;
    grid-template-columns: minmax(0, 1fr);
    grid-template-rows: auto auto auto;
    width: 100vw;
    max-height: 100vh;
    max-height: 100dvh;
    height: 100vh;
    height: 100dvh;
    border-radius: 0;
    transform: none;
    animation: none;
  }

  .drawer-cover {
    position: static;
    grid-column: 1;
    grid-row: 1;
    min-height: 0;
    height: 190px;
    border-radius: 0;
  }

  .drawer-body {
    grid-column: 1;
    grid-row: 2;
    padding: 18px 18px 22px;
  }

  .drawer-foot {
    grid-column: 1;
    grid-row: 3;
  }

  .drawer-foot {
    flex-wrap: wrap;
    padding: 12px 18px;
  }

  .drawer-actions {
    width: 100%;
    margin-right: 0;
  }
}

@keyframes drawer-in {
  from {
    transform: translate(-50%, calc(-50% + 18px)) scale(0.98);
    opacity: 0;
  }
  to {
    transform: translate(-50%, -50%) scale(1);
    opacity: 1;
  }
}
</style>
