<script setup lang="ts">
/**
 * 景点检索页。
 *
 * <p>hb1.0 把检索后端收敛成「全国 5A 级景区库」（MySQL 全文索引），
 * 前端这里恢复一个入口：关键词 / 城市 / 拼音联想，结果支持高亮与分页。</p>
 *
 * <p>高亮片段由后端用 {@code <em>} 包好，这里不做 v-html，而是先拆成
 * 纯文本片段再用 {{ }} 插值渲染，避免名称里带标签时出现 XSS。</p>
 */

import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'

import {
  correctTerm,
  fetchCities,
  fetchSearchStatus,
  fetchSuggestions,
  searchAttractions
} from '@/api/search'
import type { SearchPayload } from '@/api/search'
import type { CityFacet, SearchResult, SearchStatus, Suggestion } from '@/api/schema'
import { useAuthStore } from '@/stores/auth'

/** 每页条数。 */
const PAGE_SIZE = 12

const router = useRouter()
const auth = useAuthStore()

const keyword = ref('')
const city = ref('')
const page = ref(1)
/** 是否开启智能匹配（后端支持语义/意图扩展时才显示开关）。 */
const semantic = ref(false)
const semanticApplied = ref(false)

const total = ref(0)
const hits = ref<NonNullable<SearchResult['hits']>>([])
const loading = ref(false)
const errorText = ref('')
const correctedFrom = ref('')
const correctedTo = ref('')
const suggestionTerm = ref('')
const status = ref<SearchStatus>({})
const cities = ref<CityFacet[]>([])

const suggestions = ref<Suggestion[]>([])
const suggestOpen = ref(false)
const activeIndex = ref(-1)

let suggestTimer: ReturnType<typeof setTimeout> | null = null
let suggestSeq = 0

const totalPages = computed(() => Math.max(1, Math.ceil(total.value / PAGE_SIZE)))
const canPlan = computed(() => auth.canAccessModule('trip'))

const statusUnavailable = computed(() => status.value.available === false)
const semanticAvailable = computed(() => status.value.semanticAvailable === true)

/** 结果里是否出现命中高亮（没有关键词时后端不生成）。 */
function highlightOf(hit: NonNullable<SearchResult['hits']>[number], field: 'name' | 'summary') {
  return hit.highlights?.[field]?.[0]
}

/**
 * 把后端带 {@code <em>} 的片段拆成安全片段。
 *
 * @param raw 后端高亮串
 * @returns 片段数组；mark=true 表示加亮
 */
function parts(raw?: string): { text: string; mark: boolean }[] {
  if (!raw) {
    return []
  }
  const out: { text: string; mark: boolean }[] = []
  const re = /<em>(.*?)<\/em>/gs
  let last = 0
  let m: RegExpExecArray | null
  while ((m = re.exec(raw)) !== null) {
    if (m.index > last) {
      out.push({ text: raw.slice(last, m.index), mark: false })
    }
    out.push({ text: m[1], mark: true })
    last = re.lastIndex
  }
  if (last < raw.length) {
    out.push({ text: raw.slice(last), mark: false })
  }
  return out.length > 0 ? out : [{ text: raw, mark: false }]
}

/** 上一页返回的深分页游标，点「下一页」时带上（search_after）。 */
const nextCursor = ref('')

async function runSearch(nextPage = 1): Promise<void> {
  const forward = nextPage === page.value + 1 && nextCursor.value !== ''
  page.value = nextPage
  loading.value = true
  errorText.value = ''
  try {
    const payload: SearchPayload = {
      keyword: keyword.value.trim(),
      city: city.value || undefined,
      page: page.value,
      size: PAGE_SIZE
    }
    if (forward) {
      payload.cursor = nextCursor.value
    }
    if (semantic.value) {
      payload.mode = 'semantic'
    }
    const result = await searchAttractions(payload)
    semanticApplied.value = result.semantic === true
    nextCursor.value = result.nextCursor ?? ''
    hits.value = result.hits ?? []
    total.value = result.total ?? hits.value.length
    correctedFrom.value = result.corrected ? (result.correctedFrom ?? '') : ''
    correctedTo.value = result.corrected ? (result.correctedTo ?? '') : ''
    if (result.corrected && result.correctedTo && result.correctedTo !== keyword.value.trim()) {
      keyword.value = result.correctedTo
    }
    suggestionTerm.value = ''
    if (total.value === 0 && keyword.value.trim()) {
      try {
        const correction = await correctTerm(keyword.value.trim())
        const suggestion = correction.suggestion ?? ''
        if (correction.corrected && suggestion && suggestion !== keyword.value.trim()) {
          suggestionTerm.value = suggestion
        }
      } catch {
        // 纠错只是锦上添花，失败就按无结果展示
      }
    }
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '景点检索失败'
    hits.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

function onSuggestInput(): void {
  if (suggestTimer) {
    clearTimeout(suggestTimer)
  }
  const q = keyword.value.trim()
  if (!q) {
    suggestions.value = []
    suggestOpen.value = false
    return
  }
  suggestTimer = setTimeout(async () => {
    const seq = ++suggestSeq
    try {
      const list = await fetchSuggestions(q, 8)
      if (seq === suggestSeq) {
        suggestions.value = list
        suggestOpen.value = list.length > 0
        activeIndex.value = -1
      }
    } catch {
      if (seq === suggestSeq) {
        suggestions.value = []
        suggestOpen.value = false
      }
    }
  }, 220)
}

function pickSuggestion(item: Suggestion): void {
  if (item.text) {
    keyword.value = item.text
  }
  if (item.city) {
    city.value = item.city
  }
  suggestOpen.value = false
  activeIndex.value = -1
  void runSearch(1)
}

function onInputKeydown(event: KeyboardEvent): void {
  if (!suggestOpen.value || suggestions.value.length === 0) {
    return
  }
  if (event.key === 'ArrowDown') {
    event.preventDefault()
    activeIndex.value = (activeIndex.value + 1) % suggestions.value.length
  } else if (event.key === 'ArrowUp') {
    event.preventDefault()
    activeIndex.value =
      (activeIndex.value - 1 + suggestions.value.length) % suggestions.value.length
  } else if (event.key === 'Enter' && activeIndex.value >= 0) {
    event.preventDefault()
    const item = suggestions.value[activeIndex.value]
    if (item) {
      pickSuggestion(item)
    }
  } else if (event.key === 'Escape') {
    suggestOpen.value = false
  }
}

function submit(): void {
  suggestOpen.value = false
  void runSearch(1)
}

function reset(): void {
  keyword.value = ''
  city.value = ''
  correctedFrom.value = ''
  correctedTo.value = ''
  suggestionTerm.value = ''
  void runSearch(1)
}

function applySuggestion(): void {
  if (!suggestionTerm.value) {
    return
  }
  keyword.value = suggestionTerm.value
  suggestionTerm.value = ''
  void runSearch(1)
}

function goPlan(item: NonNullable<SearchResult['hits']>[number]): void {
  const title = item.title ?? ''
  const where = item.city ? `${item.city}${title}` : title
  void router.push({
    path: '/planner',
    query: { prompt: `帮我规划${where}的行程`, autoSend: '1' }
  })
}

watch(city, () => {
  void runSearch(1)
})

onMounted(async () => {
  const tasks: Promise<void>[] = [runSearch(1)]
  tasks.push(
    fetchCities(40)
      .then((list) => {
        cities.value = list.filter((item) => Boolean(item.city))
      })
      .catch(() => {
        cities.value = []
      })
  )
  tasks.push(
    fetchSearchStatus()
      .then((value) => {
        status.value = value
      })
      .catch(() => {
        status.value = {}
      })
  )
  await Promise.all(tasks)
})

onBeforeUnmount(() => {
  if (suggestTimer) {
    clearTimeout(suggestTimer)
  }
})
</script>

<template>
  <section class="search-page">
    <header class="intro">
      <p class="eyebrow">DESTINATION SEARCH</p>
      <h1>景点检索</h1>
      <p>
        从全国 5A
        级景区库里找目的地：支持关键词、城市筛选与拼音首字母联想；打开「智能匹配」还能用「爬山」「带娃」这类口语说法找景点。
      </p>
    </header>

    <form class="search-bar" @submit.prevent="submit">
      <div class="kw-wrap">
        <input
          v-model="keyword"
          class="kw"
          type="text"
          placeholder="试试「西湖」「九寨」「xh」"
          autocomplete="off"
          aria-label="景点关键词"
          @input="onSuggestInput"
          @keydown="onInputKeydown"
          @blur="suggestOpen = false"
        />
        <ul v-if="suggestOpen" class="suggest" role="listbox">
          <li
            v-for="(item, index) in suggestions"
            :key="`${item.text}-${index}`"
            :class="['suggest-item', { active: index === activeIndex }]"
            role="option"
            :aria-selected="index === activeIndex"
            @mousedown.prevent="pickSuggestion(item)"
          >
            <span>{{ item.text }}</span>
            <small v-if="item.city">{{ item.city }}</small>
          </li>
        </ul>
      </div>

      <select v-model="city" class="city" aria-label="城市">
        <option value="">全部城市</option>
        <option v-for="item in cities" :key="item.city" :value="item.city">
          {{ item.city }}（{{ item.count ?? 0 }}）
        </option>
      </select>

      <label v-if="semanticAvailable" class="semantic" :class="{ on: semantic }">
        <input v-model="semantic" type="checkbox" @change="runSearch(1)" />
        <span>智能匹配</span>
      </label>

      <button class="btn primary" type="submit" :disabled="loading">
        {{ loading ? '检索中…' : '搜索' }}
      </button>
      <button class="btn" type="button" @click="reset">重置</button>
    </form>

    <p v-if="statusUnavailable" class="banner warn" role="status">检索通道当前不可用，稍后再试。</p>

    <p v-if="semantic && semanticApplied && total > 0" class="banner info" role="status">
      智能匹配已开启：关键词会编码成向量做语义召回（如「爬山」→ 山岳类景区），按相似度排序。
    </p>

    <p v-if="correctedFrom && correctedTo" class="banner info" role="status">
      已按「{{ correctedTo }}」检索（原词：{{ correctedFrom }}）
    </p>

    <p v-if="suggestionTerm" class="banner info" role="status">
      没有找到精确匹配，是不是要找
      <button class="inline-link" type="button" @click="applySuggestion">
        {{ suggestionTerm }}
      </button>
      ？
    </p>

    <p v-if="errorText" class="banner error" role="alert">{{ errorText }}</p>

    <div class="meta">
      <span>共 {{ total }} 个景点</span>
      <span v-if="loading" class="muted">加载中…</span>
      <span class="muted">第 {{ page }} / {{ totalPages }} 页</span>
    </div>

    <div v-if="loading && hits.length === 0" class="grid" aria-hidden="true">
      <div v-for="i in 6" :key="i" class="card skeleton"></div>
    </div>

    <div v-else-if="hits.length === 0" class="empty">
      <strong>没有找到匹配的景点</strong>
      <span>换个关键词，或清空城市筛选再试一次。</span>
    </div>

    <ul v-else class="grid">
      <li v-for="(hit, index) in hits" :key="hit.id ?? index" class="card">
        <div class="card-head">
          <h2 class="title">
            <template v-if="highlightOf(hit, 'name')">
              <template v-for="(seg, i) in parts(highlightOf(hit, 'name'))" :key="i">
                <mark v-if="seg.mark">{{ seg.text }}</mark>
                <template v-else>{{ seg.text }}</template>
              </template>
            </template>
            <template v-else>{{ hit.title }}</template>
          </h2>
          <span v-if="hit.city" class="pill">{{ hit.city }}</span>
        </div>
        <p class="summary">
          <template v-if="highlightOf(hit, 'summary')">
            <template v-for="(seg, i) in parts(highlightOf(hit, 'summary'))" :key="i">
              <mark v-if="seg.mark">{{ seg.text }}</mark>
              <template v-else>{{ seg.text }}</template>
            </template>
          </template>
          <template v-else>{{ hit.summary }}</template>
        </p>
        <div class="card-foot">
          <span class="source">{{ hit.sourceName ?? '全国5A级景区库' }}</span>
          <button v-if="canPlan" class="btn link" type="button" @click="goPlan(hit)">去规划</button>
        </div>
      </li>
    </ul>

    <nav v-if="total > PAGE_SIZE" class="pager" aria-label="分页">
      <button
        class="btn"
        type="button"
        :disabled="loading || page <= 1"
        @click="runSearch(page - 1)"
      >
        上一页
      </button>
      <span class="page-no">{{ page }} / {{ totalPages }}</span>
      <button
        class="btn"
        type="button"
        :disabled="loading || page >= totalPages"
        @click="runSearch(page + 1)"
      >
        下一页
      </button>
    </nav>
  </section>
</template>

<style scoped>
.search-page {
  display: grid;
  gap: 16px;
  padding: 8px 0 40px;
}

.intro {
  max-width: 860px;
}

.eyebrow {
  margin: 0 0 8px;
  color: var(--nv-gold, #1d4ed8);
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.14em;
}

h1 {
  margin: 0;
  color: var(--nv-ink, #0f172a);
  font-size: 26px;
}

.intro > p:last-child {
  margin: 8px 0 0;
  color: var(--nv-muted, #64748b);
  line-height: 1.75;
}

.search-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  align-items: center;
}

.kw-wrap {
  position: relative;
  flex: 1 1 320px;
  min-width: 240px;
}

.kw,
.city {
  width: 100%;
  height: 42px;
  padding: 0 14px;
  border: 1px solid var(--nv-line-strong, #dbe3ef);
  border-radius: 12px;
  background: var(--nv-field, #ffffff);
  color: var(--nv-ink, #0f172a);
  font-size: 14px;
  outline: none;
  transition: border-color 0.2s ease;
}

.city {
  width: auto;
  min-width: 180px;
}

.semantic {
  display: inline-flex;
  gap: 6px;
  align-items: center;
  height: 42px;
  padding: 0 14px;
  border: 1px solid var(--nv-line-strong, #dbe3ef);
  border-radius: 12px;
  background: var(--nv-field, #ffffff);
  color: var(--nv-muted, #64748b);
  font-size: 14px;
  cursor: pointer;
  user-select: none;
  transition: border-color 0.2s ease;
}

.semantic.on {
  border-color: var(--nv-gold, #1d4ed8);
  color: var(--nv-gold, #1d4ed8);
}

.semantic input {
  width: 14px;
  height: 14px;
  margin: 0;
  accent-color: var(--nv-gold, #1d4ed8);
}

.kw:focus,
.city:focus {
  border-color: var(--nv-gold, #1d4ed8);
}

.kw::placeholder,
.city::placeholder {
  color: var(--nv-faint, #94a3b8);
}

.suggest {
  position: absolute;
  top: 46px;
  left: 0;
  right: 0;
  z-index: 20;
  margin: 0;
  padding: 6px;
  list-style: none;
  border: 1px solid var(--nv-line-strong, #dbe3ef);
  border-radius: 12px;
  background: var(--nv-field, #ffffff);
  box-shadow: 0 12px 30px rgba(15, 23, 42, 0.12);
}

.suggest-item {
  display: flex;
  justify-content: space-between;
  gap: 10px;
  padding: 9px 12px;
  border-radius: 8px;
  color: var(--nv-ink, #0f172a);
  font-size: 14px;
  cursor: pointer;
}

.suggest-item.active,
.suggest-item:hover {
  background: var(--nv-line, #eff6ff);
}

.suggest-item small {
  color: var(--nv-faint, #94a3b8);
}

.btn {
  height: 42px;
  padding: 0 20px;
  border: 1px solid #dbe3ef;
  border-radius: 12px;
  background: #ffffff;
  color: #0f172a;
  font-size: 14px;
  cursor: pointer;
  transition: background 0.2s ease;
}

.btn:hover:not(:disabled) {
  background: #f1f5f9;
}

.btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.btn.primary {
  border-color: #1d4ed8;
  background: #1d4ed8;
  color: #ffffff;
}

.btn.primary:hover:not(:disabled) {
  background: #1e40af;
}

.btn.link {
  height: auto;
  padding: 4px 10px;
  border-color: transparent;
  background: transparent;
  color: var(--nv-gold, #1d4ed8);
  font-size: 13px;
}

.btn.link:hover:not(:disabled) {
  background: #eff6ff;
}

.inline-link {
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--nv-gold, #1d4ed8);
  font: inherit;
  font-weight: 600;
  text-decoration: underline;
  cursor: pointer;
}

.banner {
  margin: 0;
  padding: 10px 14px;
  border-radius: 12px;
  font-size: 13px;
}

.banner.warn {
  border: 1px solid var(--nv-line-strong, #fcd34d);
  background: var(--nv-panel-soft, #fffbeb);
  color: var(--nv-warning, #92400e) !important;
}

.banner.info {
  border: 1px solid var(--nv-line-strong, #bfdbfe);
  background: var(--nv-panel-soft, #eff6ff);
  color: var(--nv-teal, #1e40af) !important;
}

.banner.error {
  border: 1px solid var(--nv-line-strong, #fecaca);
  background: var(--nv-panel-soft, #fef2f2);
  color: var(--nv-danger, #b91c1c) !important;
}

.meta {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  color: var(--nv-muted, #334155);
  font-size: 13px;
}

.muted {
  color: var(--nv-faint, #94a3b8);
}

.grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(260px, 1fr));
  gap: 14px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 16px 18px;
  border: 1px solid #dbe3ef;
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.92);
  box-shadow: 0 8px 20px rgba(15, 23, 42, 0.05);
}

.card-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}

.title {
  margin: 0;
  color: var(--nv-ink, #0f172a);
  font-size: 16px;
  line-height: 1.5;
}

.pill {
  flex: none;
  padding: 2px 10px;
  border-radius: 999px;
  background: var(--nv-field, #f1f5f9);
  color: var(--nv-teal, #475569);
  font-size: 12px;
}

.summary {
  margin: 0;
  color: var(--nv-text, #64748b);
  font-size: 13px;
  line-height: 1.7;
}

.card-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-top: auto;
}

.source {
  color: var(--nv-faint, #94a3b8);
  font-size: 12px;
}

mark {
  padding: 0 2px;
  border-radius: 4px;
  background: #fef08a;
  color: #0f172a;
}

.empty {
  display: grid;
  gap: 6px;
  justify-items: center;
  padding: 46px 12px;
  border: 1px dashed #cbd5e1;
  border-radius: 16px;
  background: var(--nv-panel-soft, rgba(255, 255, 255, 0.6));
  color: var(--nv-muted, #64748b);
  text-align: center;
}

.empty strong {
  color: var(--nv-ink, #0f172a);
  font-size: 15px;
}

.skeleton {
  height: 118px;
  border-style: dashed;
  background: linear-gradient(90deg, #f1f5f9, #e2e8f0, #f1f5f9);
  background-size: 200% 100%;
  animation: shimmer 1.4s infinite linear;
}

@keyframes shimmer {
  to {
    background-position: -200% 0;
  }
}

.pager {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 14px;
  padding-top: 4px;
}

.page-no {
  color: var(--nv-muted, #475569);
  font-size: 13px;
}
</style>
