<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import { http } from '@/api/http'
import { describeError } from '@/features/planner/api'

/** 后端 /api/v1/admin/prompts 返回的一条：当前生效的话术版本。 */
interface PromptConfig {
  configKey: string
  styleTag: string
  version: number
  content: string
  auditLog: string
  updateBy: string
  updateTime: string | null
}

/** 后端 /api/v1/admin/product-lines 返回的一条线路。 */
interface ProductLine {
  id: number
  code: string
  title: string
  origin: string
  cities: string
  days: number
  price: number | string
  highlights: string
  status: 'draft' | 'online' | 'offline' | string
  auditLog: string
  updateBy: string
  updateTime: string | null
}

const tab = ref<'prompt' | 'line'>('prompt')

// ---------- 话术配置 ----------
const prompts = ref<PromptConfig[]>([])
const promptLoading = ref(false)
const promptError = ref('')
const promptHint = ref('')
const promptSaving = ref(false)
const activeKey = ref('')
const draft = ref({ configKey: '', styleTag: 'default', content: '', auditLog: '', operator: '' })

const activePrompt = computed(() => prompts.value.find((row) => row.configKey === activeKey.value))

/**
 * 哪些键真的被代码读。
 * 后台能发布任意键，但不代表发布就生效——不标出来，运营会以为改了 writer 就有用。
 */
const CONSUMERS: Record<string, { wired: boolean; note: string }> = {
  'qa.system': { wired: true, note: '闲聊与问答的人设语气，发布后按缓存周期生效' },
  'writer.system': { wired: false, note: '成稿摘要目前由内置结构化模板拼装，这个键先留作预留位' }
}

function consumerOf(key: string): { wired: boolean; note: string } {
  return CONSUMERS[key] ?? { wired: false, note: '暂时没有代码读这个键，发布后不会影响任何输出' }
}

async function loadPrompts() {
  promptLoading.value = true
  promptError.value = ''
  try {
    const response = await http.get<{ data: PromptConfig[] }>('/v1/admin/prompts')
    prompts.value = response.data.data ?? []
    if (!activeKey.value && prompts.value.length > 0) {
      selectPrompt(prompts.value[0])
    }
  } catch (exception) {
    // 一个键都没配过是正常状态（404 也走这里），提示按"还没有配置"处理
    prompts.value = []
    promptError.value = describeError(exception)
  } finally {
    promptLoading.value = false
  }
}

function selectPrompt(row: PromptConfig) {
  activeKey.value = row.configKey
  draft.value = {
    configKey: row.configKey,
    styleTag: row.styleTag || 'default',
    content: row.content || '',
    auditLog: '',
    operator: ''
  }
  promptHint.value = ''
}

/** 新建一个键：列表里没有的也能直接发布，避免配置一个键要改前端。 */
function startNewKey() {
  activeKey.value = ''
  draft.value = { configKey: '', styleTag: 'default', content: '', auditLog: '', operator: '' }
  promptHint.value = ''
}

async function publishPrompt() {
  if (!draft.value.configKey.trim()) {
    promptHint.value = '先填话术键，例如 writer.system'
    return
  }
  if (!draft.value.content.trim()) {
    promptHint.value = '内容不能为空'
    return
  }
  promptSaving.value = true
  promptHint.value = ''
  try {
    await http.put(`/v1/admin/prompts/${encodeURIComponent(draft.value.configKey.trim())}`, {
      styleTag: draft.value.styleTag.trim() || 'default',
      content: draft.value.content,
      auditLog: draft.value.auditLog,
      operator: draft.value.operator || '后台'
    })
    promptHint.value = '已发布为新版本，旧版自动停用但保留可查'
    activeKey.value = draft.value.configKey.trim()
    await loadPrompts()
  } catch (exception) {
    promptHint.value = `发布失败：${describeError(exception)}`
  } finally {
    promptSaving.value = false
  }
}

// ---------- 线路库 ----------
const lines = ref<ProductLine[]>([])
const lineLoading = ref(false)
const lineError = ref('')
const lineHint = ref('')
const lineSaving = ref(false)
const statusFilter = ref<'' | 'draft' | 'online' | 'offline'>('')
const form = ref({
  code: '',
  title: '',
  origin: '',
  cities: '',
  days: 3,
  price: 0,
  highlights: '',
  auditLog: '',
  operator: ''
})

async function loadLines() {
  lineLoading.value = true
  lineError.value = ''
  try {
    const response = await http.get<{ data: ProductLine[] }>('/v1/admin/product-lines', {
      params: statusFilter.value ? { status: statusFilter.value } : {}
    })
    lines.value = response.data.data ?? []
  } catch (exception) {
    lines.value = []
    lineError.value = describeError(exception)
  } finally {
    lineLoading.value = false
  }
}

async function createLine() {
  if (!form.value.code.trim() || !form.value.title.trim()) {
    lineHint.value = '编码和名称都要填'
    return
  }
  lineSaving.value = true
  lineHint.value = ''
  try {
    await http.post('/v1/admin/product-lines', {
      code: form.value.code.trim(),
      title: form.value.title.trim(),
      origin: form.value.origin.trim(),
      cities: form.value.cities.trim(),
      days: Number(form.value.days) || 1,
      price: Number(form.value.price) || 0,
      highlights: form.value.highlights.trim(),
      auditLog: form.value.auditLog,
      operator: form.value.operator || '后台'
    })
    lineHint.value = '已建成草稿，检查无误再上架'
    form.value = {
      code: '',
      title: '',
      origin: '',
      cities: '',
      days: 3,
      price: 0,
      highlights: '',
      auditLog: '',
      operator: form.value.operator
    }
    await loadLines()
  } catch (exception) {
    lineHint.value = `新建失败：${describeError(exception)}`
  } finally {
    lineSaving.value = false
  }
}

async function toggleStatus(row: ProductLine) {
  const target = row.status === 'online' ? 'offline' : 'online'
  lineSaving.value = true
  lineError.value = ''
  try {
    await http.put(`/v1/admin/product-lines/${row.id}/status`, {
      status: target,
      operator: form.value.operator || '后台',
      auditLog: target === 'online' ? '后台点击上架' : '后台点击下架'
    })
    await loadLines()
  } catch (exception) {
    // 上架校验不通过时后端会给出具体缺哪项，原样展示
    lineError.value = describeError(exception)
  } finally {
    lineSaving.value = false
  }
}

const STATUS_LABEL: Record<string, string> = {
  draft: '草稿',
  online: '已上架',
  offline: '已下架'
}

function statusText(value: string): string {
  return STATUS_LABEL[value] ?? value
}

onMounted(async () => {
  await Promise.all([loadPrompts(), loadLines()])
})
</script>

<template>
  <section class="admin">
    <header class="admin-head">
      <div>
        <p class="eyebrow">ADMIN</p>
        <h1>运营配置</h1>
        <p class="admin-sub">
          话术按"键 + 风格"存版本，发布即新版、旧版留痕；线路库管的是"卖什么"，行程仍由智能体现算。
        </p>
      </div>
      <div class="tabs">
        <button type="button" :class="{ on: tab === 'prompt' }" @click="tab = 'prompt'">
          话术风格
        </button>
        <button type="button" :class="{ on: tab === 'line' }" @click="tab = 'line'">线路库</button>
      </div>
    </header>

    <!-- 话术配置 -->
    <div v-if="tab === 'prompt'" class="split">
      <aside class="panel list">
        <div class="panel-head">
          <h2>已配置的键</h2>
          <button type="button" class="ghost" @click="startNewKey">新建</button>
        </div>
        <p v-if="promptLoading" class="muted">加载中…</p>
        <p v-else-if="prompts.length === 0" class="muted">还没有配置过任何话术键，点"新建"开始。</p>
        <ul v-else>
          <li
            v-for="row in prompts"
            :key="row.configKey + row.styleTag"
            :class="{ on: row.configKey === activeKey }"
            @click="selectPrompt(row)"
          >
            <span class="key">{{ row.configKey }}</span>
            <span class="meta">{{ row.styleTag }} · v{{ row.version }}</span>
            <span class="tag" :class="consumerOf(row.configKey).wired ? 'ok' : 'idle'">
              {{ consumerOf(row.configKey).wired ? '已接入' : '未接入' }}
            </span>
          </li>
        </ul>
        <p v-if="promptError && prompts.length === 0" class="muted">{{ promptError }}</p>
      </aside>

      <section class="panel editor">
        <h2>编辑与发布</h2>
        <div class="grid2">
          <label>
            话术键
            <input v-model="draft.configKey" placeholder="writer.system" />
          </label>
          <label>
            风格标签
            <input v-model="draft.styleTag" placeholder="default / family / food" />
          </label>
        </div>
        <label>
          内容
          <textarea v-model="draft.content" rows="12" placeholder="把话术正文写在这里" />
        </label>
        <div class="grid2">
          <label>
            变更说明
            <input v-model="draft.auditLog" placeholder="为什么改，给下一个人看" />
          </label>
          <label>
            操作人
            <input v-model="draft.operator" placeholder="留空记作后台" />
          </label>
        </div>
        <div class="actions">
          <button type="button" class="primary" :disabled="promptSaving" @click="publishPrompt">
            {{ promptSaving ? '发布中…' : '发布新版本' }}
          </button>
          <span v-if="promptHint" class="hint">{{ promptHint }}</span>
        </div>
        <p v-if="activePrompt" class="muted">
          当前生效 v{{ activePrompt.version }}，上次由 {{ activePrompt.updateBy || '未知' }} 修改于
          {{ activePrompt.updateTime || '—' }}。
        </p>
        <p
          v-if="draft.configKey"
          class="note"
          :class="{ warn: !consumerOf(draft.configKey).wired }"
        >
          {{ consumerOf(draft.configKey).note }}
        </p>
      </section>
    </div>

    <!-- 线路库 -->
    <div v-else class="stack">
      <section class="panel">
        <div class="panel-head">
          <h2>新建线路</h2>
          <span v-if="lineHint" class="hint">{{ lineHint }}</span>
        </div>
        <div class="grid3">
          <label>编码 <input v-model="form.code" placeholder="cd-cq-gy-4d" /></label>
          <label>名称 <input v-model="form.title" placeholder="成都出发 重庆贵阳 4 日" /></label>
          <label>出发地 <input v-model="form.origin" placeholder="成都" /></label>
          <label>途径城市 <input v-model="form.cities" placeholder="重庆,贵阳" /></label>
          <label>天数 <input v-model.number="form.days" type="number" min="1" /></label>
          <label>起步价（每人） <input v-model.number="form.price" type="number" min="0" /></label>
        </div>
        <label>
          卖点
          <input v-model="form.highlights" placeholder="两座山城，一段高铁，四天不赶" />
        </label>
        <div class="actions">
          <button type="button" class="primary" :disabled="lineSaving" @click="createLine">
            {{ lineSaving ? '保存中…' : '建成草稿' }}
          </button>
          <span class="muted">新建一律是草稿；上架前会校验名称、城市、天数、价格。</span>
        </div>
      </section>

      <section class="panel">
        <div class="panel-head">
          <h2>线路列表</h2>
          <select v-model="statusFilter" @change="loadLines">
            <option value="">全部状态</option>
            <option value="draft">草稿</option>
            <option value="online">已上架</option>
            <option value="offline">已下架</option>
          </select>
        </div>
        <p v-if="lineError" class="error">{{ lineError }}</p>
        <p v-if="lineLoading" class="muted">加载中…</p>
        <p v-else-if="lines.length === 0" class="muted">这个状态下还没有线路。</p>
        <table v-else class="lines">
          <thead>
            <tr>
              <th>编码</th>
              <th>名称</th>
              <th>城市</th>
              <th>天数</th>
              <th>起步价</th>
              <th>状态</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in lines" :key="row.id">
              <td class="mono">{{ row.code }}</td>
              <td>{{ row.title }}</td>
              <td>{{ row.cities }}</td>
              <td>{{ row.days }}</td>
              <td>¥{{ Math.round(Number(row.price) || 0) }}</td>
              <td>
                <span class="badge" :class="row.status">{{ statusText(row.status) }}</span>
              </td>
              <td>
                <button
                  type="button"
                  class="ghost"
                  :disabled="lineSaving"
                  @click="toggleStatus(row)"
                >
                  {{ row.status === 'online' ? '下架' : '上架' }}
                </button>
              </td>
            </tr>
          </tbody>
        </table>
        <p class="muted">
          上架只改状态，不复制数据：同一编码始终一条线路，用户看到的报价和后台在改的是同一条。
        </p>
      </section>
    </div>
  </section>
</template>

<style scoped>
.admin {
  display: grid;
  gap: 18px;
}

.admin-head {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  align-items: flex-end;
  justify-content: space-between;
}

.eyebrow {
  margin: 0 0 6px;
  color: #2563eb;
  font-size: 12px;
  letter-spacing: 0.08em;
}

h1 {
  margin: 0;
  font-size: 22px;
  color: #111827;
}

.admin-sub {
  margin: 6px 0 0;
  max-width: 620px;
  color: #6b7280;
  font-size: 13px;
  line-height: 1.6;
}

.tabs {
  display: flex;
  gap: 8px;
}

.tabs button {
  padding: 7px 14px;
  border: 1px solid #d1d5db;
  border-radius: 8px;
  background: #fff;
  color: #374151;
  font-size: 13px;
  cursor: pointer;
}

.tabs button.on {
  border-color: #2563eb;
  background: #eff6ff;
  color: #1d4ed8;
}

.split {
  display: grid;
  grid-template-columns: minmax(220px, 280px) minmax(0, 1fr);
  gap: 12px;
}

.stack {
  display: grid;
  gap: 12px;
}

.panel {
  padding: 14px 16px;
  border: 1px solid #e5e7eb;
  border-radius: 10px;
  background: #fff;
}

.panel h2 {
  margin: 0 0 10px;
  font-size: 14px;
  color: #111827;
}

.panel-head {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}

.panel-head h2 {
  margin: 0;
}

.list ul {
  display: grid;
  gap: 4px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.list li {
  position: relative;
  display: grid;
  gap: 2px;
  padding: 8px 68px 8px 10px;
  border: 1px solid transparent;
  border-radius: 8px;
  cursor: pointer;
}

.list li:hover {
  background: #f9fafb;
}

.list li.on {
  border-color: #bfdbfe;
  background: #f5f9ff;
}

.key {
  color: #111827;
  font-size: 13px;
  font-variant-numeric: tabular-nums;
}

.meta {
  color: #6b7280;
  font-size: 12px;
}

.tag {
  position: absolute;
  top: 9px;
  right: 10px;
  padding: 1px 6px;
  border-radius: 999px;
  font-size: 11px;
  line-height: 18px;
}

.tag.ok {
  background: #ecfdf5;
  color: #047857;
}

.tag.idle {
  background: #f3f4f6;
  color: #6b7280;
}

.note {
  margin: 0;
  color: #4b5563;
  font-size: 12px;
  line-height: 1.6;
}

.note.warn {
  color: #b45309;
}

.editor {
  display: grid;
  gap: 10px;
}

label {
  display: grid;
  gap: 4px;
  color: #374151;
  font-size: 12px;
}

input,
textarea,
select {
  padding: 7px 9px;
  border: 1px solid #d1d5db;
  border-radius: 8px;
  color: #111827;
  font-size: 13px;
  font-family: inherit;
}

textarea {
  resize: vertical;
  line-height: 1.6;
}

.grid2 {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
  gap: 10px;
}

.grid3 {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(170px, 1fr));
  gap: 10px;
  margin-bottom: 10px;
}

.actions {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  align-items: center;
}

.primary {
  padding: 8px 16px;
  border: 0;
  border-radius: 8px;
  background: #2563eb;
  color: #fff;
  font-size: 13px;
  cursor: pointer;
}

.primary:disabled,
.ghost:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.ghost {
  padding: 5px 12px;
  border: 1px solid #d1d5db;
  border-radius: 8px;
  background: #fff;
  color: #374151;
  font-size: 12px;
  cursor: pointer;
}

.hint {
  color: #1d4ed8;
  font-size: 12px;
}

.muted {
  margin: 0;
  color: #6b7280;
  font-size: 12px;
  line-height: 1.6;
}

.error {
  margin: 0 0 8px;
  padding: 8px 10px;
  border: 1px solid #fecaca;
  border-radius: 8px;
  background: #fef2f2;
  color: #b91c1c;
  font-size: 12px;
}

.lines {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}

.lines th,
.lines td {
  padding: 8px 6px;
  border-bottom: 1px solid #f1f5f9;
  text-align: left;
  color: #374151;
}

.lines th {
  color: #6b7280;
  font-weight: 500;
  font-size: 12px;
}

.mono {
  font-variant-numeric: tabular-nums;
  color: #111827;
}

.badge {
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11px;
}

.badge.draft {
  background: #f3f4f6;
  color: #6b7280;
}

.badge.online {
  background: #dcfce7;
  color: #15803d;
}

.badge.offline {
  background: #fef3c7;
  color: #b45309;
}
</style>
