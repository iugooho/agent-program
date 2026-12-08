<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'

import {
  correctTerm,
  fetchCategoryFacets,
  fetchCities,
  fetchSearchStatus,
  fetchSuggestions,
  searchPoi,
  type CategoryFacets,
  type CityFacet,
  type EntityCategory,
  type SearchMode
} from '@/api/search'
import type { SearchHit, Suggestion } from '@/api/schema'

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
const size = 10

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

/** 当前 Tab。默认落在景点，和原来的行为一致。 */
const activeTab = ref<TabKey>('attraction')
/** 各类别条目数，来自 /search/facets，用于 Tab 上的角标。 */
const facets = ref<CategoryFacets>({})
const activeTabMeta = computed(() => tabs.find((tab) => tab.key === activeTab.value) ?? tabs[0])

let debounceTimer: ReturnType<typeof setTimeout> | null = null
let suggestSeq = 0

const currentPlaceholder = computed(() =>
  mode.value === 'semantic'
    ? '描述你想找的地方，例如「适合带孩子爬山」「安静看水」'
    : activeTabMeta.value.placeholder
)

const hasMore = computed(() => hits.value.length < total.value)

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

/**
 * 带着景点去行程规划页。
 *
 * <p>拼一句自然语言需求丢给 PlannerView（它通过 query 参数接收），
 * 用户在搜索页选的城市与景点会预先写进这句话，到规划页就是「已填好、待发送」的状态。</p>
 */
function planTrip(hit: SearchHit): void {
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
    // 翻页是追加，首屏/切换条件才是替换
    hits.value = targetPage > 1 ? [...hits.value, ...(result.hits ?? [])] : result.hits ?? []
    total.value = result.total ?? 0
    page.value = result.page ?? targetPage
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

function loadMore(): void {
  if (hasMore.value && !searching.value) {
    void runSearch(page.value + 1)
  }
}

watch(keyword, () => {
  scheduleSuggest()
})

onBeforeUnmount(() => {
  if (debounceTimer) {
    clearTimeout(debounceTimer)
  }
})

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
        <li v-for="hit in hits" :key="`${hit.category ?? 'poi'}-${hit.id}`" class="card">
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
          <p class="summary">
            <template v-for="(segment, index) in highlightOf(hit)" :key="index">
              <mark v-if="segment.marked">{{ segment.text }}</mark>
              <span v-else>{{ segment.text }}</span>
            </template>
          </p>
          <div class="card-foot">
            <span class="meta">
              <span v-if="hit.rating" class="rating">★ {{ hit.rating.toFixed(1) }}</span>
              <span v-if="hit.price" class="price">¥{{ Math.round(hit.price) }}{{ priceUnit(hit) }}</span>
              <span v-if="hit.sourceName" class="source">来源：{{ hit.sourceName }}</span>
            </span>
            <button type="button" class="go-plan" @click="planTrip(hit)">去这里</button>
          </div>
        </li>
      </ul>

      <p v-else-if="emptyHint" class="empty">{{ emptyHint }}</p>

      <button v-if="hasMore" type="button" class="more" :disabled="searching" @click="loadMore">
        加载更多
      </button>
    </template>
  </section>
</template>

<style scoped>
.search-page {
  display: grid;
  gap: 18px;
  max-width: 1000px;
  margin: 0 auto;
  padding: 8px 0 40px;
}

.hero h1 {
  margin: 4px 0 8px;
  font-size: clamp(24px, 3.5vw, 34px);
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
  gap: 14px;
  padding: 20px;
  border: 1px solid #dbe3ef;
  border-radius: 16px;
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
  align-items: flex-end;
  gap: 14px;
}

.mode-switch {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 14px;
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
  display: grid;
  gap: 6px;
  color: #475569;
  font-size: 13px;
}

.filters input {
  padding: 9px 12px;
  border: 1px solid #cbd5e1;
  border-radius: 10px;
  font: inherit;
}

.filters select {
  min-width: 160px;
  padding: 9px 12px;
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

button.more {
  justify-self: center;
  padding: 10px 24px;
  border: 1px solid #cbd5e1;
  border-radius: 12px;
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
  gap: 16px;
  color: #64748b;
  font-size: 13px;
}

.cards {
  display: grid;
  gap: 14px;
  margin: 0;
  padding: 0;
  list-style: none;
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

.card {
  padding: 18px 20px;
  border: 1px solid #dbe3ef;
  border-radius: 16px;
  background: #ffffff;
  box-shadow: 0 10px 30px rgb(15 23 42 / 5%);
}

.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.card-head h2 {
  margin: 0;
  font-size: 17px;
}

.city {
  padding: 3px 10px;
  border-radius: 999px;
  background: #f1f5f9;
  color: #475569;
  font-size: 12px;
}

.summary {
  margin: 8px 0 0;
  color: #334155;
  line-height: 1.6;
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
  gap: 14px;
  margin-top: 12px;
  color: #94a3b8;
  font-size: 12px;
}

.card-foot .meta {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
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
  padding: 6px 16px;
  border: 1px solid #2563eb;
  border-radius: 999px;
  background: #2563eb;
  color: #ffffff;
  font-size: 13px;
  font-weight: 600;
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
</style>
