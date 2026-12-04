<script setup lang="ts">
import { computed } from 'vue'

import { renderMarkdown } from '@/utils/markdown'

/**
 * 把 agent 回复按 Markdown 渲染。
 *
 * 之前气泡里是 `{{ content }}` 插值，模型写的 `**结论：**` 会原样把星号吐到界面上；
 * 这里统一走 `renderMarkdown`（先转义再解析，返回的是自造标签组成的 HTML）。
 */
const props = defineProps<{ content: string }>()

const html = computed(() => renderMarkdown(props.content))
</script>

<template>
  <div class="md" v-html="html" />
</template>

<style scoped>
.md {
  font-size: 14px;
  line-height: 1.7;
  color: inherit;
  word-break: break-word;
}

.md :deep(p) {
  margin: 0 0 8px;
}

.md :deep(p:last-child),
.md :deep(ul:last-child),
.md :deep(ol:last-child) {
  margin-bottom: 0;
}

.md :deep(strong) {
  font-weight: 700;
  color: inherit;
}

.md :deep(em) {
  font-style: italic;
}

.md :deep(h3),
.md :deep(h4),
.md :deep(h5),
.md :deep(h6) {
  margin: 12px 0 6px;
  font-size: 14px;
  font-weight: 700;
  color: inherit;
}

.md :deep(h3:first-child),
.md :deep(h4:first-child),
.md :deep(h5:first-child),
.md :deep(h6:first-child) {
  margin-top: 0;
}

.md :deep(ul),
.md :deep(ol) {
  margin: 0 0 8px;
  padding-left: 20px;
}

.md :deep(li) {
  margin: 2px 0;
}

.md :deep(li + li) {
  margin-top: 3px;
}

.md :deep(code) {
  padding: 1px 5px;
  border-radius: 5px;
  background: #f1f5f9;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 13px;
}

.md :deep(pre) {
  margin: 0 0 8px;
  padding: 10px 12px;
  overflow-x: auto;
  border-radius: 10px;
  background: #0f172a;
  color: #e2e8f0;
}

.md :deep(pre code) {
  padding: 0;
  background: transparent;
  color: inherit;
}

.md :deep(blockquote) {
  margin: 0 0 8px;
  padding: 6px 12px;
  border-left: 3px solid #cbd5e1;
  color: #475569;
}

.md :deep(a) {
  color: #2563eb;
  text-decoration: none;
}

.md :deep(a:hover) {
  text-decoration: underline;
}

.md :deep(hr) {
  margin: 12px 0;
  border: 0;
  border-top: 1px solid #e2e8f0;
}

.md :deep(.md-table) {
  margin: 0 0 8px;
  overflow-x: auto;
}

.md :deep(table) {
  border-collapse: collapse;
  font-size: 13px;
}

.md :deep(th),
.md :deep(td) {
  padding: 5px 10px;
  border: 1px solid #e2e8f0;
  text-align: left;
}

.md :deep(th) {
  background: #f8fafc;
  font-weight: 600;
}
</style>
