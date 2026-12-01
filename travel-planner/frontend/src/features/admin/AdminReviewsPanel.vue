<script setup lang="ts">
/**
 * 审核管理面板：按状态 / 对象类型筛选，分页，通过或驳回待审记录，并能补录一条审核。
 *
 * 驳回必须填意见（后端限制 500 字），通过可以不填，避免运营点错时没有留痕。
 */

import { computed, onMounted, ref } from 'vue'

import {
  decideAdminReview,
  fetchAdminReviews,
  submitAdminReview,
  type AdminReview
} from '@/api/adminConsole'

import { minuteText } from './format'

const SIZE = 10

const reviews = ref<AdminReview[]>([])
const total = ref(0)
const page = ref(1)
const status = ref('PENDING')
const targetType = ref('')
const loading = ref(false)
const errorText = ref('')
const notice = ref('')
const busyId = ref<number | null>(null)

/** 正在填写意见的那条记录。 */
const deciding = ref<{ id: number; decision: 'APPROVED' | 'REJECTED' } | null>(null)
const comment = ref('')

const creating = ref(false)
const form = ref({ targetType: 'ITINERARY', targetId: '', title: '', summary: '' })
const submitting = ref(false)

const pageCount = computed(() => Math.max(1, Math.ceil(total.value / SIZE)))

function statusTone(value: string): string {
  return value.toLowerCase()
}

function statusLabel(value: string): string {
  if (value === 'PENDING') {
    return '待审核'
  }
  if (value === 'APPROVED') {
    return '已通过'
  }
  if (value === 'REJECTED') {
    return '已驳回'
  }
  return value
}

async function load(): Promise<void> {
  loading.value = true
  errorText.value = ''
  try {
    const result = await fetchAdminReviews({
      status: status.value,
      targetType: targetType.value.trim(),
      page: page.value,
      size: SIZE
    })
    reviews.value = result.items
    total.value = result.total
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '审核记录加载失败'
  } finally {
    loading.value = false
  }
}

function beginDecision(review: AdminReview, decision: 'APPROVED' | 'REJECTED'): void {
  deciding.value = { id: review.id, decision }
  comment.value = ''
  errorText.value = ''
}

function cancelDecision(): void {
  deciding.value = null
  comment.value = ''
}

async function confirmDecision(): Promise<void> {
  if (!deciding.value) {
    return
  }
  const { id, decision } = deciding.value
  if (decision === 'REJECTED' && comment.value.trim() === '') {
    errorText.value = '驳回需要填写审核意见，方便提交人知道改哪里。'
    return
  }
  busyId.value = id
  errorText.value = ''
  try {
    const updated = await decideAdminReview(id, decision, comment.value.trim())
    reviews.value = reviews.value.map((item) => (item.id === updated.id ? updated : item))
    notice.value = `#${updated.id}「${updated.title}」已${decision === 'APPROVED' ? '通过' : '驳回'}`
    deciding.value = null
    comment.value = ''
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '审核处理失败'
  } finally {
    busyId.value = null
  }
}

async function createReview(): Promise<void> {
  const payload = {
    targetType: form.value.targetType.trim(),
    targetId: form.value.targetId.trim(),
    title: form.value.title.trim(),
    summary: form.value.summary.trim()
  }
  if (!payload.targetId || !payload.title) {
    errorText.value = '对象主键和标题都要填。'
    return
  }
  submitting.value = true
  errorText.value = ''
  try {
    const created = await submitAdminReview(payload)
    notice.value = `已提交审核 #${created.id}`
    form.value = { targetType: payload.targetType, targetId: '', title: '', summary: '' }
    creating.value = false
    page.value = 1
    await load()
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '提交审核失败'
  } finally {
    submitting.value = false
  }
}

function search(): void {
  page.value = 1
  void load()
}

function turn(delta: number): void {
  const target = page.value + delta
  if (target < 1 || target > pageCount.value) {
    return
  }
  page.value = target
  void load()
}

onMounted(() => {
  void load()
})

defineExpose({ load })
</script>

<template>
  <div class="panel">
    <form class="filters" @submit.prevent="search">
      <label>
        <span>状态</span>
        <select v-model="status" @change="search">
          <option value="">全部</option>
          <option value="PENDING">待审核</option>
          <option value="APPROVED">已通过</option>
          <option value="REJECTED">已驳回</option>
        </select>
      </label>
      <label>
        <span>对象类型</span>
        <input v-model="targetType" type="search" placeholder="ITINERARY / PRODUCT_LINE" />
      </label>
      <button type="submit" :disabled="loading">查询</button>
      <button type="button" class="ghost" @click="creating = !creating">
        {{ creating ? '收起补录' : '补录一条审核' }}
      </button>
    </form>

    <form v-if="creating" class="create" @submit.prevent="createReview">
      <label>
        <span>对象类型</span>
        <input v-model="form.targetType" maxlength="50" required />
      </label>
      <label>
        <span>对象主键</span>
        <input v-model="form.targetId" maxlength="64" placeholder="如 1024" required />
      </label>
      <label class="wide">
        <span>标题</span>
        <input v-model="form.title" maxlength="200" placeholder="如 成都三日游方案" required />
      </label>
      <label class="wide">
        <span>摘要</span>
        <textarea v-model="form.summary" maxlength="1000" rows="2" />
      </label>
      <button type="submit" :disabled="submitting">
        {{ submitting ? '提交中…' : '提交审核' }}
      </button>
    </form>

    <p v-if="errorText" class="alert">
      <span class="alert__tag">失败</span>
      <span>{{ errorText }}</span>
    </p>
    <p v-if="notice" class="notice">{{ notice }}</p>

    <p v-if="loading" class="hint">正在加载审核记录…</p>
    <p v-else-if="reviews.length === 0" class="hint">当前筛选条件下没有审核记录。</p>

    <ul v-else class="list">
      <li v-for="review in reviews" :key="review.id" class="card">
        <div class="card__head">
          <div>
            <span class="badge" :class="`badge--${statusTone(review.status)}`">
              {{ statusLabel(review.status) }}
            </span>
            <strong class="card__title">#{{ review.id }} {{ review.title }}</strong>
          </div>
          <span class="card__time">{{ minuteText(review.submitTime) }}</span>
        </div>

        <p v-if="review.summary" class="card__summary">{{ review.summary }}</p>

        <div class="card__meta">
          <span>{{ review.targetType }} / {{ review.targetId }}</span>
          <span>提交人 {{ review.submitterName || '—' }}</span>
          <span v-if="review.reviewerName">
            审核人 {{ review.reviewerName }} · {{ minuteText(review.reviewTime) }}
          </span>
        </div>

        <p v-if="review.reviewComment" class="card__comment">意见：{{ review.reviewComment }}</p>

        <div v-if="review.status === 'PENDING'" class="card__actions">
          <template v-if="deciding?.id === review.id">
            <input
              v-model="comment"
              class="comment-input"
              :placeholder="
                deciding.decision === 'REJECTED' ? '驳回必须写清原因' : '审核意见（可空）'
              "
              maxlength="500"
            />
            <button type="button" :disabled="busyId === review.id" @click="confirmDecision">
              {{ busyId === review.id ? '提交中…' : '确认' }}
            </button>
            <button type="button" class="ghost" @click="cancelDecision">取消</button>
          </template>
          <template v-else>
            <button type="button" class="approve" @click="beginDecision(review, 'APPROVED')">
              通过
            </button>
            <button type="button" class="reject" @click="beginDecision(review, 'REJECTED')">
              驳回
            </button>
          </template>
        </div>
      </li>
    </ul>

    <div class="pager">
      <span>共 {{ total }} 条，第 {{ page }} / {{ pageCount }} 页</span>
      <div>
        <button type="button" :disabled="page <= 1 || loading" @click="turn(-1)">上一页</button>
        <button type="button" :disabled="page >= pageCount || loading" @click="turn(1)">
          下一页
        </button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.panel {
  display: grid;
  gap: 16px;
}

.filters,
.create {
  display: flex;
  flex-wrap: wrap;
  align-items: end;
  gap: 14px;
}

.filters label,
.create label {
  display: grid;
  gap: 6px;
  color: #64748b;
  font-size: 12px;
}

.filters input,
.filters select,
.create input,
.create textarea {
  min-width: 200px;
  padding: 9px 12px;
  border: 1px solid #dbe3ef;
  background: #fff;
  color: #0f172a;
  font-family: inherit;
  font-size: 14px;
}

.filters select {
  min-width: 120px;
}

.create {
  padding: 16px;
  border: 1px solid #dbe3ef;
  background: #f8fafc;
}

.create .wide {
  flex: 1 1 320px;
}

.create .wide input,
.create .wide textarea {
  min-width: 0;
  width: 100%;
}

button {
  padding: 9px 18px;
  border: 1px solid #1d4ed8;
  background: #1d4ed8;
  color: #fff;
  cursor: pointer;
}

button:disabled {
  cursor: wait;
  opacity: 0.6;
}

.ghost {
  border-color: #cbd5e1;
  background: #fff;
  color: #334155;
}

.alert {
  display: flex;
  gap: 10px;
  margin: 0;
  padding: 12px 16px;
  border: 1px solid #f2b8b5;
  background: #fff5f5;
  color: #b91c1c;
}

.alert__tag {
  font-weight: 700;
}

.notice {
  margin: 0;
  padding: 10px 16px;
  border: 1px solid #bfdbfe;
  background: #eff6ff;
  color: #1e40af;
}

.hint {
  margin: 0;
  padding: 28px 20px;
  border: 1px dashed #cbd5e1;
  background: #f8fafc;
  color: #64748b;
  text-align: center;
}

.list {
  display: grid;
  gap: 12px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.card {
  display: grid;
  gap: 10px;
  padding: 16px 18px;
  border: 1px solid #dbe3ef;
  background: #fff;
}

.card__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
}

.card__title {
  margin-left: 8px;
  color: #0f172a;
  font-size: 15px;
}

.card__time {
  color: #94a3b8;
  font-size: 12px;
}

.card__summary {
  margin: 0;
  color: #475569;
  line-height: 1.7;
}

.card__meta {
  display: flex;
  flex-wrap: wrap;
  gap: 18px;
  color: #64748b;
  font-size: 12px;
}

.card__comment {
  margin: 0;
  padding: 8px 12px;
  background: #f8fafc;
  color: #475569;
  font-size: 13px;
}

.card__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.comment-input {
  flex: 1 1 260px;
  min-width: 0;
  padding: 8px 12px;
  border: 1px solid #dbe3ef;
  font-size: 13px;
}

.approve {
  border-color: #15803d;
  background: #15803d;
}

.reject {
  border-color: #b91c1c;
  background: #b91c1c;
}

.badge {
  padding: 2px 8px;
  font-size: 12px;
}

.badge--pending {
  background: #fef3c7;
  color: #b45309;
}

.badge--approved {
  background: #dcfce7;
  color: #15803d;
}

.badge--rejected {
  background: #fee2e2;
  color: #b91c1c;
}

.pager {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  color: #64748b;
  font-size: 13px;
}

.pager div {
  display: flex;
  gap: 8px;
}

.pager button:disabled {
  border-color: #cbd5e1;
  background: #eef2f7;
  color: #94a3b8;
  cursor: not-allowed;
}
</style>
