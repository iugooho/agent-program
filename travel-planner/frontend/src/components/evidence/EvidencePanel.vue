<script setup lang="ts">
import { computed } from 'vue'

import type { EvidenceItemResponse } from '@/api/schema'

const props = defineProps<{
  items: EvidenceItemResponse[]
  /** 标题右侧的补充说明，例如"共 5 条" */
  hint?: string
}>()

/** 已过期的证据单独标出来：需求要求提示信息有效期，过期数据不能当成实时事实。 */
function isExpired(item: EvidenceItemResponse): boolean {
  if (!item.expiresAt) {
    return false
  }
  const expiresAt = Date.parse(item.expiresAt)
  return Number.isFinite(expiresAt) && expiresAt < Date.now()
}

/** 把 UTC 时间戳渲染成本地可读时间。 */
function formatTime(value?: string): string {
  if (!value) {
    return '未知'
  }
  const time = Date.parse(value)
  if (!Number.isFinite(time)) {
    return '未知'
  }
  return new Date(time).toLocaleString('zh-CN', { hour12: false })
}

const visibleItems = computed(() => props.items ?? [])
</script>

<template>
  <section v-if="visibleItems.length" class="evidence">
    <header class="evidence-head">
      <h3>信息来源</h3>
      <span v-if="hint" class="evidence-hint">{{ hint }}</span>
    </header>
    <ul class="evidence-list">
      <li
        v-for="item in visibleItems"
        :key="item.id"
        class="evidence-item"
        :class="{ expired: isExpired(item) }"
      >
        <div class="evidence-line">
          <span class="evidence-source">{{ item.sourceName || '未标注来源' }}</span>
          <span v-if="item.degraded" class="badge badge-warn">降级数据</span>
          <span v-if="isExpired(item)" class="badge badge-expired">已过期</span>
        </div>
        <div class="evidence-line evidence-meta">
          <span>取数时间 {{ formatTime(item.queryTime) }}</span>
          <span v-if="item.expiresAt">有效期至 {{ formatTime(item.expiresAt) }}</span>
          <a v-if="item.sourceUrl" :href="item.sourceUrl" target="_blank" rel="noreferrer">
            查看来源
          </a>
        </div>
        <p v-if="item.disclaimer" class="evidence-disclaimer">{{ item.disclaimer }}</p>
      </li>
    </ul>
  </section>
</template>

<style scoped>
.evidence {
  border: 1px solid var(--color-border, #e2e8f0);
  border-radius: 10px;
  padding: 12px 16px;
  background: var(--color-surface, #ffffff);
}

.evidence-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 8px;
}

.evidence-head h3 {
  font-size: 14px;
  font-weight: 600;
  margin: 0;
}

.evidence-hint {
  font-size: 12px;
  color: var(--color-muted, #64748b);
}

.evidence-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 10px;
}

.evidence-item {
  border-left: 3px solid var(--color-accent, #2563eb);
  padding-left: 10px;
}

.evidence-item.expired {
  border-left-color: #f59e0b;
}

.evidence-line {
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
  font-size: 13px;
}

.evidence-source {
  font-weight: 600;
}

.evidence-meta {
  color: var(--color-muted, #64748b);
  font-size: 12px;
}

.evidence-disclaimer {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--color-muted, #64748b);
}

.badge {
  font-size: 11px;
  padding: 1px 6px;
  border-radius: 999px;
  line-height: 1.4;
}

.badge-warn {
  background: #fef3c7;
  color: #92400e;
}

.badge-expired {
  background: #fee2e2;
  color: #991b1b;
}
</style>
