<script setup lang="ts">
/**
 * 知识库 · 节点 / 关系表格。
 *
 * 一张表只管一种对象（节点或关系），由外层页签决定 kind。
 * 增删改都落库后通知父组件：父组件拿这个机会重拉画布，保证图和表永远一致。
 */

import { computed, onMounted, ref, watch } from 'vue'

import {
  deleteEdge,
  deleteNode,
  fetchEdges,
  fetchNodes,
  type KgEdge,
  type KgEdgePayload,
  type KgNode,
  type KgNodePayload
} from '@/api/knowledge'
import KnowledgeEditDialog from '@/components/knowledge/KnowledgeEditDialog.vue'

const props = defineProps<{
  kind: 'node' | 'edge'
  types: string[]
  relations: string[]
  /** 当前画布上的节点，给关系表单当起点/终点候选 */
  nodes: { nodeKey: string; name: string }[]
  /** 是否有图谱写权限；false 时只读 */
  canWrite?: boolean
}>()

const emit = defineEmits<{ changed: []; notify: [message: string] }>()

const SIZE = 15

const loading = ref(false)
const errorText = ref('')
const keyword = ref('')
const typeFilter = ref('')
const page = ref(1)
const total = ref(0)

const nodeRows = ref<KgNode[]>([])
const edgeRows = ref<KgEdge[]>([])

/** 有值就是弹窗打开：initial 为 null 表示新建，否则是修改。 */
const dialog = ref<{ initial: KgNode | KgEdge | null } | null>(null)

const pageCount = computed(() => Math.max(1, Math.ceil(total.value / SIZE)))

function nameOf(key: string): string {
  return props.nodes.find((item) => item.nodeKey === key)?.name ?? key
}

async function load(): Promise<void> {
  loading.value = true
  errorText.value = ''
  try {
    if (props.kind === 'node') {
      const data = await fetchNodes({
        q: keyword.value.trim(),
        type: typeFilter.value,
        page: page.value,
        size: SIZE
      })
      nodeRows.value = data.items
      total.value = data.total
      return
    }
    const data = await fetchEdges({
      nodeKey: keyword.value.trim(),
      page: page.value,
      size: SIZE
    })
    edgeRows.value = data.items
    total.value = data.total
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '列表加载失败'
  } finally {
    loading.value = false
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

async function removeNode(node: KgNode): Promise<void> {
  if (!window.confirm(`删除节点「${node.name}」？挂在它身上的关系会一起删掉，且不可恢复。`)) {
    return
  }
  try {
    await deleteNode(node.nodeKey)
    emit('notify', `已删除节点「${node.name}」`)
    await load()
    emit('changed')
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '节点删除失败'
  }
}

async function removeEdge(edge: KgEdge): Promise<void> {
  if (!window.confirm(`删除关系 ${edge.edgeKey}？`)) {
    return
  }
  try {
    await deleteEdge(edge.edgeKey)
    emit('notify', '已删除关系')
    await load()
    emit('changed')
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '关系删除失败'
  }
}

async function onSaved(message: string): Promise<void> {
  dialog.value = null
  emit('notify', message)
  await load()
  emit('changed')
}

watch(
  () => props.kind,
  () => {
    keyword.value = ''
    typeFilter.value = ''
    page.value = 1
    nodeRows.value = []
    edgeRows.value = []
    total.value = 0
    void load()
  }
)

onMounted(() => {
  void load()
})
</script>

<template>
  <div class="stack">
    <div class="filters">
      <input
        v-model="keyword"
        type="search"
        :placeholder="kind === 'node' ? '名称 / 节点键' : '按节点键过滤，如 poi:B0FFFZH0RQ'"
        @keyup.enter="search"
      />
      <select v-if="kind === 'node'" v-model="typeFilter" @change="search">
        <option value="">全部类型</option>
        <option v-for="item in types" :key="item" :value="item">{{ item }}</option>
      </select>
      <button type="button" @click="search">查询</button>
      <button v-if="canWrite" type="button" class="ghost" @click="dialog = { initial: null }">
        {{ kind === 'node' ? '＋ 新增节点' : '＋ 新增关系' }}
      </button>
      <span v-if="loading" class="hint">加载中…</span>
    </div>

    <p v-if="errorText" class="alert">{{ errorText }}</p>

    <table v-if="kind === 'node'" class="table">
      <thead>
        <tr>
          <th>名称</th>
          <th>键</th>
          <th>类型</th>
          <th>城市</th>
          <th>度</th>
          <th>来源</th>
          <th>操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="node in nodeRows" :key="node.nodeKey">
          <td>
            <strong>{{ node.name }}</strong>
          </td>
          <td>
            <code>{{ node.nodeKey }}</code>
          </td>
          <td>{{ node.type }}</td>
          <td>{{ node.city || node.province || '—' }}</td>
          <td>{{ node.degree }}</td>
          <td>{{ node.source }}</td>
          <td class="ops">
            <button v-if="canWrite" type="button" class="link" @click="dialog = { initial: node }">
              编辑
            </button>
            <button v-if="canWrite" type="button" class="link danger" @click="removeNode(node)">
              删除
            </button>
          </td>
        </tr>
      </tbody>
    </table>

    <table v-else class="table">
      <thead>
        <tr>
          <th>边键</th>
          <th>起点</th>
          <th>终点</th>
          <th>关系</th>
          <th>权重</th>
          <th>距离</th>
          <th>操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="edge in edgeRows" :key="edge.edgeKey">
          <td>
            <code>{{ edge.edgeKey }}</code>
          </td>
          <td>{{ nameOf(edge.sourceKey) }}</td>
          <td>{{ nameOf(edge.targetKey) }}</td>
          <td>{{ edge.relation }}</td>
          <td>{{ edge.weight ?? '—' }}</td>
          <td>{{ edge.km !== null ? `${edge.km} km` : '—' }}</td>
          <td class="ops">
            <button v-if="canWrite" type="button" class="link" @click="dialog = { initial: edge }">
              编辑
            </button>
            <button v-if="canWrite" type="button" class="link danger" @click="removeEdge(edge)">
              删除
            </button>
          </td>
        </tr>
      </tbody>
    </table>

    <p v-if="!loading && total === 0" class="hint">
      {{ kind === 'node' ? '没有匹配的节点。' : '没有匹配的关系。' }}
    </p>

    <div class="pager">
      <span>
        共 {{ total }} {{ kind === 'node' ? '个节点' : '条关系' }}，第 {{ page }} /
        {{ pageCount }} 页
      </span>
      <div>
        <button type="button" :disabled="page <= 1" @click="turn(-1)">上一页</button>
        <button type="button" :disabled="page >= pageCount" @click="turn(1)">下一页</button>
      </div>
    </div>

    <KnowledgeEditDialog
      v-if="dialog"
      :kind="kind"
      :types="types"
      :relations="relations"
      :nodes="nodes"
      :initial="dialog.initial"
      @close="dialog = null"
      @saved="onSaved"
    />
  </div>
</template>

<style scoped>
.stack {
  display: grid;
  gap: 12px;
}

.filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}

.filters input,
.filters select {
  padding: 8px 12px;
  border: 1px solid #dbe3ef;
  background: #fff;
  color: #0f172a;
  font-size: 13px;
}

.filters input {
  min-width: 260px;
}

button {
  padding: 8px 16px;
  border: 1px solid #1d4ed8;
  background: #1d4ed8;
  color: #fff;
  font-size: 13px;
  cursor: pointer;
}

button:disabled {
  border-color: #cbd5e1;
  background: #eef2f7;
  color: #94a3b8;
  cursor: not-allowed;
}

.ghost {
  border-color: #dbe3ef;
  background: #fff;
  color: #334155;
}

.table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
  background: #fff;
}

.table th,
.table td {
  padding: 9px 10px;
  border-bottom: 1px solid #eef2f7;
  text-align: left;
  color: #334155;
}

.table th {
  background: #f8fafc;
  color: #64748b;
  font-size: 12px;
  font-weight: 600;
}

.ops {
  display: flex;
  gap: 10px;
}

.link {
  padding: 0;
  border: 0;
  background: transparent;
  color: #1d4ed8;
  font-size: 13px;
}

.link.danger {
  color: #b91c1c;
}

code {
  padding: 1px 5px;
  background: #f1f5f9;
  color: #334155;
  font-size: 11px;
}

.alert {
  margin: 0;
  padding: 10px 14px;
  border: 1px solid #f2b8b5;
  background: #fff5f5;
  color: #b91c1c;
  font-size: 13px;
}

.hint {
  color: #94a3b8;
  font-size: 13px;
}

.pager {
  display: flex;
  align-items: center;
  justify-content: space-between;
  color: #94a3b8;
  font-size: 12px;
}

.pager div {
  display: flex;
  gap: 8px;
}
</style>
