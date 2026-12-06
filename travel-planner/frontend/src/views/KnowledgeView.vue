<script setup lang="ts">
/**
 * 知识库 · 知识图谱。
 *
 * 三个页签：图谱视图（按类型上色、按度数定大小，点节点看详情与邻居）、节点表、关系表。
 * 增删改都在本页完成，改完立刻重拉图，保证图和表看到的是同一份数据。
 */

import { computed, onMounted, ref } from 'vue'
import { useAuthStore } from '@/stores/auth'

import {
  deleteEdge,
  deleteNode,
  fetchFocus,
  fetchGraph,
  fetchNodes,
  type KgEdge,
  type KgGraph,
  type KgNode
} from '@/api/knowledge'
import KnowledgeEditDialog from '@/components/knowledge/KnowledgeEditDialog.vue'
import KnowledgeGraph from '@/components/knowledge/KnowledgeGraph.vue'
import KnowledgeTable from '@/components/knowledge/KnowledgeTable.vue'
import { colorOf } from '@/features/knowledge/colors'

/** 上限选择：'all' 表示全部，其余为按度降序的截断条数。 */
const LIMITS: { label: string; value: number | 'all' }[] = [
  { label: '1000', value: 1000 },
  { label: '全部', value: 'all' },
  { label: '800', value: 800 },
  { label: '400', value: 400 },
  { label: '200', value: 200 }
]

const graph = ref<KgGraph>({ nodes: [], edges: [], totalNodes: 0, totalEdges: 0, types: {} })
const auth = useAuthStore()
/** 图谱写权限：没这个权限时只保留查看，新增/编辑/删除入口全部隐藏。 */
const canWrite = computed(() => auth.can('knowledge.node.write'))
const loading = ref(false)
const errorText = ref('')
const notice = ref('')

const keyword = ref('')
const limit = ref<number | 'all'>(1000)

const selected = ref<KgNode | null>(null)
const selectedEdge = ref<KgEdge | null>(null)

const nodeMap = computed(() => {
  const map = new Map<string, KgNode>()
  graph.value.nodes.forEach((node) => map.set(node.nodeKey, node))
  return map
})

const neighbours = computed<{ edge: KgEdge; other: KgNode }[]>(() => {
  if (!selected.value) {
    return []
  }
  const key = selected.value.nodeKey
  return graph.value.edges
    .filter((edge) => edge.sourceKey === key || edge.targetKey === key)
    .map((edge) => {
      const otherKey = edge.sourceKey === key ? edge.targetKey : edge.sourceKey
      return { edge, other: nodeMap.value.get(otherKey) }
    })
    .filter((item): item is { edge: KgEdge; other: KgNode } => Boolean(item.other))
    .slice(0, 12)
})

const typeList = computed(() =>
  Object.entries(graph.value.types)
    .sort((a, b) => b[1] - a[1])
    .slice(0, 9)
)

const typeTotal = computed(
  () => Object.values(graph.value.types).reduce((sum, n) => sum + n, 0) || 1
)

/** 新增关系时下拉可选的节点（当前画面上的节点）。 */
const nodeOptions = computed(() =>
  graph.value.nodes.map((node) => ({ nodeKey: node.nodeKey, name: node.name }))
)

/** 关系候选：当前图里出现过的，按出现次数降序取前 8 个。 */
const relationOptions = computed(() => {
  const counter = new Map<string, number>()
  graph.value.edges.forEach((edge) => {
    counter.set(edge.relation, (counter.get(edge.relation) ?? 0) + 1)
  })
  return [...counter.entries()]
    .sort((a, b) => b[1] - a[1])
    .slice(0, 8)
    .map(([relation]) => relation)
})

/** 弹窗状态：null 关闭；kind 决定表单，initial 为 null 是新建、有值是修改。 */
const editDialog = ref<{ kind: 'node' | 'edge'; initial: KgNode | KgEdge | null } | null>(null)

/** 页面三个视图：图谱 / 节点表 / 关系表。 */
const tab = ref<'graph' | 'node' | 'edge'>('graph')

const TAB_HINTS: Record<typeof tab.value, string> = {
  graph: '点节点看详情与邻居，选中后可直接改或删',
  node: '节点表：按名称或类型筛，可新增、改名改类型、删除（删点会连带删边）',
  edge: '关系表：按节点键筛，可新增、改关系与权重、删除'
}

/** 节点表/关系表的提示，直接复用页面顶部那条 notice。 */
function onTableNotice(message: string): void {
  notice.value = message
}

/**
 * 保存成功：关弹窗、提示、刷新。
 * 新增节点度数还是 0，可能不在按度数截断的画布里，所以直接取它的一跳子图，
 * 让刚建的节点一定出现在画面中央，免得以为没生效。
 */
async function onSaved(message: string, nodeKey?: string): Promise<void> {
  const wasCreate = editDialog.value?.initial === null
  editDialog.value = null
  notice.value = message
  if (nodeKey && wasCreate) {
    try {
      applyGraph(await fetchFocus([nodeKey], 60))
    } catch {
      void loadGraph()
    }
    return
  }
  void loadGraph()
}

/** 删除当前选中的节点，连带删掉它身上的边。 */
async function removeSelectedNode(): Promise<void> {
  const node = selected.value
  if (!node) {
    return
  }
  if (!window.confirm(`删除节点「${node.name}」？挂在它身上的关系会一起删掉，且不可恢复。`)) {
    return
  }
  try {
    await deleteNode(node.nodeKey)
    notice.value = `已删除节点「${node.name}」`
    selected.value = null
    await loadGraph()
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '节点删除失败'
  }
}

/** 删除当前选中的关系。 */
async function removeSelectedEdge(): Promise<void> {
  const edge = selectedEdge.value
  if (!edge) {
    return
  }
  if (!window.confirm(`删除关系 ${edge.edgeKey}？`)) {
    return
  }
  try {
    await deleteEdge(edge.edgeKey)
    notice.value = '已删除关系'
    selectedEdge.value = null
    await loadGraph()
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '关系删除失败'
  }
}

async function loadGraph(): Promise<void> {
  loading.value = true
  errorText.value = ''
  const kw = keyword.value.trim()
  try {
    if (kw) {
      // 先按名称找到命中节点，再以它们为核心取一跳邻居。
      // 直接让后端按名称过滤只会留下命中点本身，搜"成都"就只剩一个孤零零的城市点，
      // 看不到它挂的省和辖区景区。
      const page = await fetchNodes({ q: kw, page: 1, size: 12 })
      const keys = page.items.map((node) => node.nodeKey)
      if (keys.length === 0) {
        applyGraph({ nodes: [], edges: [], totalNodes: 0, totalEdges: 0, types: {} })
        notice.value = `搜索「${kw}」没有命中节点`
        return
      }
      // 搜索是"核心点 + 一跳邻居"，邻居数不可控，这里不做上限，避免切掉邻居显得断链
      const data = await fetchFocus(keys)
      applyGraph(data)
      notice.value = `搜索「${kw}」命中 ${keys.length} 个核心节点，连同一跳邻居共 ${data.nodes.length} 个节点`
      return
    }
    const data = limit.value === 'all' ? await fetchGraph() : await fetchGraph(limit.value)
    applyGraph(data)
    notice.value =
      limit.value === 'all'
        ? `全量加载：${data.nodes.length} 个节点、${data.edges.length} 条边`
        : `按上限 ${limit.value} 截断：画布 ${data.nodes.length} 个节点（库内 ${data.totalNodes}）`
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '图谱加载失败'
  } finally {
    loading.value = false
  }
}

function applyGraph(data: KgGraph): void {
  graph.value = data
  selected.value = null
  selectedEdge.value = null
}

/** 搜索/展开邻居用：按 key 取核心 + 一跳邻居。 */
async function focusOn(keys: string[], caption: string, cap = 160): Promise<void> {
  loading.value = true
  errorText.value = ''
  try {
    const data = await fetchFocus(keys, cap)
    applyGraph(data)
    notice.value = `${caption}：核心 ${keys.length} 个，连同一跳邻居共 ${data.nodes.length} 个节点`
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '子图加载失败'
  } finally {
    loading.value = false
  }
}

function pick(node: KgNode): void {
  selected.value = node
  selectedEdge.value = null
}

function pickEdge(edge: KgEdge): void {
  selectedEdge.value = edge
  const node = nodeMap.value.get(edge.sourceKey)
  if (node) {
    selected.value = node
  }
}

function search(): void {
  void loadGraph()
}

function reset(): void {
  keyword.value = ''
  void loadGraph()
}

onMounted(() => {
  void loadGraph()
})
</script>

<template>
  <section class="kg">
    <header class="intro">
      <p class="eyebrow">KNOWLEDGE GRAPH</p>
      <h1>知识库图谱</h1>
      <p>
        库内共 <b>{{ graph.totalNodes || '—' }}</b> 个节点、<b>{{ graph.totalEdges || '—' }}</b>
        条边，覆盖全国 34 个省级行政区、393 个市、3249 个区县，以及各市热门景点。
        点节点看详情与邻居，节点和关系都能在这里直接增删改。
      </p>
      <p class="tip">
        说明：节点上限默认 1000，需要看整张图时选「全部」；超过 2000 个节点时按真实经纬度铺位，
        避免力导向布局把浏览器拖死。节点与关系改完立刻生效，规划时按最新图谱取数。
      </p>
    </header>

    <nav class="tabs">
      <button
        v-for="item in [
          { key: 'graph', label: '图谱视图' },
          { key: 'node', label: '节点' },
          { key: 'edge', label: '关系' }
        ] as const"
        :key="item.key"
        type="button"
        class="tab"
        :class="{ 'tab--on': tab === item.key }"
        @click="tab = item.key"
      >
        {{ item.label }}
      </button>
      <span class="tab-hint">{{ TAB_HINTS[tab] }}</span>
    </nav>

    <div v-if="tab === 'graph'" class="toolbar">
      <form class="search" @submit.prevent="search">
        <input v-model="keyword" type="search" placeholder="按名称搜索节点，如 洱海 / 大理古城" />
        <button type="submit" :disabled="loading">搜索</button>
        <button type="button" class="ghost" :disabled="loading" @click="reset">重置</button>
      </form>

      <button
        v-if="canWrite"
        type="button"
        :disabled="loading"
        @click="editDialog = { kind: 'node', initial: null }"
      >
        ＋ 新增节点
      </button>
      <button
        v-if="canWrite"
        type="button"
        class="ghost"
        :disabled="loading"
        @click="editDialog = { kind: 'edge', initial: null }"
      >
        ＋ 新增关系
      </button>

      <label class="field">
        <span>节点上限</span>
        <select v-model="limit" @change="search">
          <option v-for="item in LIMITS" :key="item.label" :value="item.value">
            {{ item.label }}
          </option>
        </select>
      </label>
    </div>

    <p v-if="tab === 'graph' && errorText" class="alert">{{ errorText }}</p>
    <p v-if="notice" class="notice">{{ notice }}</p>

    <div v-if="tab === 'graph'" class="stage">
      <div class="stage__canvas">
        <p v-if="loading" class="hint">正在加载图谱…</p>
        <KnowledgeGraph
          v-else
          :nodes="graph.nodes"
          :edges="graph.edges"
          :selected-key="selected?.nodeKey ?? ''"
          height="calc(100vh - 340px)"
          @node-click="pick"
          @edge-click="pickEdge"
          @blank="selectedEdge = null"
        />
      </div>

      <aside class="side">
        <section class="card">
          <h2>选中节点</h2>
          <p v-if="!selected" class="muted">点画布上的点看详情。</p>
          <template v-else>
            <h3>{{ selected.name }}</h3>
            <p class="meta">
              <span class="tag" :style="{ color: colorOf(selected.type) }">{{
                selected.type
              }}</span>
              <span>度 {{ selected.degree }}</span>
              <span v-if="selected.province">{{ selected.province }}</span>
              <span v-if="selected.city">{{ selected.city }}</span>
              <span v-if="selected.district">{{ selected.district }}</span>
            </p>
            <p v-if="selected.description" class="desc">{{ selected.description }}</p>
            <p v-if="selected.aliases.length" class="muted">
              别名：{{ selected.aliases.join('、') }}
            </p>
            <p class="key">
              key <code>{{ selected.nodeKey }}</code>
            </p>
            <div class="btn-row">
              <button
                type="button"
                class="ghost small"
                @click="focusOn([selected.nodeKey], '展开邻居')"
              >
                展开邻居
              </button>
              <template v-if="canWrite">
                <button
                  type="button"
                  class="ghost small"
                  @click="editDialog = { kind: 'node', initial: selected }"
                >
                  编辑节点
                </button>
                <button type="button" class="ghost small danger" @click="removeSelectedNode">
                  删除节点
                </button>
              </template>
            </div>

            <h4 v-if="neighbours.length">邻居</h4>
            <ul class="neigh">
              <li v-for="item in neighbours" :key="item.edge.edgeKey">
                <button type="button" @click="pick(item.other)">
                  {{ item.other.name }}
                </button>
                <span class="muted">{{ item.edge.relation }}</span>
              </li>
            </ul>
          </template>
        </section>

        <section v-if="selectedEdge" class="card">
          <h2>选中关系</h2>
          <p class="meta">
            <span class="tag">{{ selectedEdge.relation }}</span>
            <span v-if="selectedEdge.km !== null">{{ selectedEdge.km }} km</span>
            <span v-if="selectedEdge.weight !== null">权重 {{ selectedEdge.weight }}</span>
          </p>
          <p class="desc">
            {{ nodeMap.get(selectedEdge.sourceKey)?.name ?? selectedEdge.sourceKey }}
            →
            {{ nodeMap.get(selectedEdge.targetKey)?.name ?? selectedEdge.targetKey }}
          </p>
          <p v-if="selectedEdge.description" class="muted">{{ selectedEdge.description }}</p>
          <div class="btn-row">
            <template v-if="canWrite">
              <button
                type="button"
                class="ghost small"
                @click="editDialog = { kind: 'edge', initial: selectedEdge }"
              >
                编辑关系
              </button>
              <button type="button" class="ghost small danger" @click="removeSelectedEdge">
                删除关系
              </button>
            </template>
          </div>
        </section>

        <section class="card">
          <h2>类型分布</h2>
          <ul class="types">
            <li v-for="[type, count] in typeList" :key="type">
              <span class="swatch" :style="{ background: colorOf(type) }" />
              <span class="type-name">{{ type }}</span>
              <span class="bar">
                <i
                  :style="{
                    width: `${Math.round((count / typeTotal) * 100)}%`,
                    background: colorOf(type)
                  }"
                />
              </span>
              <span class="count">{{ count }}</span>
            </li>
          </ul>
        </section>
      </aside>
    </div>

    <KnowledgeTable
      v-if="tab !== 'graph'"
      :can-write="canWrite"
      :key="tab"
      :kind="tab === 'edge' ? 'edge' : 'node'"
      :types="Object.keys(graph.types)"
      :relations="relationOptions"
      :nodes="nodeOptions"
      @notify="onTableNotice"
      @changed="() => loadGraph()"
    />

    <KnowledgeEditDialog
      v-if="editDialog"
      :kind="editDialog.kind"
      :types="Object.keys(graph.types)"
      :relations="relationOptions"
      :nodes="nodeOptions"
      :preset-source="selected?.nodeKey ?? ''"
      :initial="editDialog.initial"
      @close="editDialog = null"
      @saved="onSaved"
    />
  </section>
</template>

<style scoped>
.kg {
  display: grid;
  gap: 14px;
  padding: 8px 0 40px;
}

.intro {
  max-width: 860px;
}

.eyebrow {
  margin: 0 0 8px;
  color: #1d4ed8;
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.14em;
}

h1 {
  margin: 0;
  color: #0f172a;
  font-size: 26px;
}

.intro > p:last-child {
  margin: 8px 0 0;
  color: #64748b;
  line-height: 1.75;
}

.tip {
  margin: 6px 0 0;
  color: #94a3b8;
  font-size: 12px;
}

.tabs {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.tab {
  padding: 8px 18px;
  border: 1px solid #dbe3ef;
  border-radius: 999px;
  background: #fff;
  color: #64748b;
  font-size: 13px;
  cursor: pointer;
}

.tab--on {
  border-color: #1d4ed8;
  background: #eff6ff;
  color: #1d4ed8;
  font-weight: 700;
}

.tab-hint {
  margin-left: 6px;
  color: #94a3b8;
  font-size: 12px;
}

.toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
}

.search {
  display: flex;
  gap: 8px;
}

.search input {
  min-width: 280px;
  padding: 9px 12px;
  border: 1px solid #dbe3ef;
  background: #fff;
  font-size: 14px;
}

.field {
  display: flex;
  align-items: center;
  gap: 6px;
  color: #64748b;
  font-size: 12px;
}

.field select {
  padding: 8px 10px;
  border: 1px solid #dbe3ef;
  background: #fff;
  color: #0f172a;
  font-size: 13px;
}

button {
  padding: 9px 16px;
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

.ghost.small {
  padding: 6px 12px;
  font-size: 12px;
}

.ghost.danger {
  border-color: #fca5a5;
  color: #b91c1c;
}

.btn-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 6px;
}

.alert {
  margin: 0;
  padding: 10px 14px;
  border: 1px solid #f2b8b5;
  background: #fff5f5;
  color: #b91c1c;
  font-size: 13px;
}

.notice {
  margin: 0;
  padding: 10px 14px;
  border: 1px solid #bfdbfe;
  background: #eff6ff;
  color: #1d4ed8;
  font-size: 13px;
}

.hint {
  color: #94a3b8;
  font-size: 13px;
}

.stage {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 320px;
  gap: 14px;
  align-items: start;
}

.side {
  display: grid;
  gap: 12px;
}

.card {
  padding: 14px 16px;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  background: #fff;
}

.card h2 {
  margin: 0 0 10px;
  color: #0f172a;
  font-size: 14px;
}

.card h3 {
  margin: 0 0 6px;
  color: #0f172a;
  font-size: 18px;
}

.card h4 {
  margin: 14px 0 8px;
  color: #475569;
  font-size: 12px;
}

.muted {
  margin: 0;
  color: #94a3b8;
  font-size: 12px;
  line-height: 1.7;
}

.meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin: 0 0 8px;
  color: #64748b;
  font-size: 12px;
}

.desc {
  margin: 0 0 8px;
  color: #475569;
  font-size: 13px;
  line-height: 1.7;
}

.key {
  margin: 8px 0;
  color: #94a3b8;
  font-size: 11px;
  word-break: break-all;
}

code {
  padding: 1px 5px;
  background: #f1f5f9;
  color: #334155;
  font-size: 11px;
}

.tag {
  padding: 1px 7px;
  border: 1px solid #e2e8f0;
  border-radius: 999px;
  color: #475569;
  font-size: 11px;
}

.neigh button {
  padding: 0;
  border: 0;
  background: transparent;
  color: #1d4ed8;
  font-size: 12px;
  cursor: pointer;
  text-align: left;
}

.swatch {
  width: 9px;
  height: 9px;
  border-radius: 50%;
  flex: none;
}

.neigh {
  display: grid;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.neigh li {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
}

.types {
  display: grid;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.types li {
  display: grid;
  grid-template-columns: 9px 62px 1fr 34px;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: #475569;
}

.bar {
  height: 6px;
  border-radius: 3px;
  background: #f1f5f9;
  overflow: hidden;
}

.bar i {
  display: block;
  height: 100%;
  border-radius: 3px;
}

.count {
  text-align: right;
  color: #94a3b8;
}

@media (max-width: 1100px) {
  .stage {
    grid-template-columns: 1fr;
  }
}
</style>
