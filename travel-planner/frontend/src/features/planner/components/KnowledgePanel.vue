<script setup lang="ts">
/**
 * 规划台右侧的"知识库"面板：命中节点 → 子图 → 点开看详情。
 *
 * 数据分两层：
 * 1. 子图（/v1/knowledge/focus）：命中节点 + 一跳邻居，画出来，命中的点发光；
 * 2. 详情（/v1/knowledge/node）：点某个节点时才拉，包含完整描述和邻居关系。
 *
 * 子图请求做了 200ms 防抖：一次 research 里多个城市会连着回传命中，
 * 每次都拉一次子图等于把同一个查询打十几遍。
 */

import { computed, onBeforeUnmount, ref, watch } from 'vue'

import { fetchInsightFocus, fetchNodeDetail } from '@/api/knowledge'
import type { KgEdge, KgGraph, KgNode, KgNodeDetail } from '@/api/knowledge'
import KnowledgeGraph from '@/components/knowledge/KnowledgeGraph.vue'
import { colorOf } from '@/features/knowledge/colors'

/** 一条知识库命中：由 tool.result 的 knowledge 载荷整理而来。 */
export interface PlannerKnowledgeHit {
  key: string
  name: string
  type: string
  city: string
  summary: string
  /** 第几次调用查到的，用来标明"什么时候查的" */
  via: string
}

const props = defineProps<{
  hits: PlannerKnowledgeHit[]
  calls: number
  available: boolean | null
}>()

/** 面板只在窄屏被藏起来，这里对外暴露高度由父级控制。 */
const graphHeight = '210px'

const nodes = ref<KgNode[]>([])
const edges = ref<KgEdge[]>([])
const graphLoading = ref(false)
const graphError = ref('')

const selectedKey = ref('')
const detail = ref<KgNodeDetail | null>(null)
const detailLoading = ref(false)
const detailError = ref('')

const hitKeys = computed(() => props.hits.map((hit) => hit.key).filter(Boolean))
const hitKeySet = computed(() => new Set(hitKeys.value))

let timer: number | null = null
let requestSeq = 0

/** 命中变了就重拉子图；只有节点键存在时才拉，纯名称命中画不出来。 */
function scheduleGraph(): void {
  if (timer !== null) window.clearTimeout(timer)
  if (hitKeys.value.length === 0) {
    nodes.value = []
    edges.value = []
    return
  }
  timer = window.setTimeout(() => void loadGraph(), 200)
}

/** 子图边太密（20 个节点能带出两三百条边），小图里会糊成一团，这里先瘦身。 */
function thinEdges(input: KgEdge[], seeds: Set<string>, cap = 150): KgEdge[] {
  const usable = input.filter((edge) => edge.sourceKey && edge.targetKey)
  // 挂在命中节点上的边优先：那才是"这次用到的关系"
  const seedEdges = usable.filter((edge) => seeds.has(edge.sourceKey) || seeds.has(edge.targetKey))
  const rest = usable.filter((edge) => !seeds.has(edge.sourceKey) && !seeds.has(edge.targetKey))
  return [...seedEdges, ...rest].slice(0, cap)
}

async function loadGraph(): Promise<void> {
  const seq = ++requestSeq
  graphLoading.value = true
  graphError.value = ''
  try {
    // 种子上限 10：一城 12 条命中已经把右栏塞满了，再多的邻居也看不清
    const graph: KgGraph = await fetchInsightFocus(hitKeys.value.slice(0, 10), 140)
    if (seq !== requestSeq) return
    nodes.value = graph.nodes
    edges.value = thinEdges(graph.edges, new Set(hitKeys.value))
  } catch (error) {
    if (seq !== requestSeq) return
    graphError.value = error instanceof Error ? error.message : '子图加载失败'
    nodes.value = []
    edges.value = []
  } finally {
    if (seq === requestSeq) graphLoading.value = false
  }
}

async function openDetail(key: string): Promise<void> {
  if (!key) return
  selectedKey.value = key
  detailLoading.value = true
  detailError.value = ''
  detail.value = null
  try {
    detail.value = await fetchNodeDetail(key, 16)
  } catch (error) {
    detailError.value = error instanceof Error ? error.message : '详情加载失败'
  } finally {
    detailLoading.value = false
  }
}

function closeDetail(): void {
  selectedKey.value = ''
  detail.value = null
  detailError.value = ''
}

function pickFromGraph(node: KgNode): void {
  void openDetail(node.nodeKey)
}

function relationText(relation: string, km: number | null, weight: number | null): string {
  const bits: string[] = [relation || '相关']
  if (km != null) bits.push(`${km.toFixed(2)} km`)
  if (weight != null && weight > 0) bits.push(`${Math.round(weight)} 分钟`)
  return bits.join(' · ')
}

watch(() => props.hits, scheduleGraph, { deep: true, immediate: true })
watch(
  () => props.hits.length,
  (length) => {
    // 新的一轮开始（清空）时收起详情，别让上一轮的节点信息挂着
    if (length === 0) closeDetail()
  }
)

onBeforeUnmount(() => {
  if (timer !== null) window.clearTimeout(timer)
})
</script>

<template>
  <section class="kg-panel" data-testid="planner-knowledge">
    <header class="kg-panel__head">
      <span>知识库</span>
      <span v-if="calls" class="kg-panel__count">{{ hits.length }} 个节点 · 调了 {{ calls }} 次</span>
    </header>

    <p v-if="available === false" class="kg-panel__empty">
      这轮没查到东西：知识库未启用或暂时不可用，Agent 会用地图实时检索替代。
    </p>
    <p v-else-if="hits.length === 0" class="kg-panel__empty">
      等 Agent 查知识库。它一旦调用，命中的景点、餐饮、住宿会在这里铺成一张小图，亮起来的就是这次用到的。
    </p>

    <template v-else>
      <div class="kg-panel__graph">
        <KnowledgeGraph
          v-if="nodes.length > 0"
          :nodes="nodes"
          :edges="edges"
          :lit-nodes="hitKeys"
          :selected-key="selectedKey"
          :height="graphHeight"
          @node-click="pickFromGraph"
          @blank="closeDetail"
        />
        <p v-else class="kg-panel__hint">{{ graphError || (graphLoading ? '子图加载中…' : '暂无可画的节点') }}</p>
        <p v-if="graphError && nodes.length > 0" class="kg-panel__warn">{{ graphError }}</p>
      </div>

      <!-- 详情优先：点开一个节点时盖住列表，看完返回 -->
      <div v-if="selectedKey" class="kg-detail">
        <button type="button" class="kg-detail__back" @click="closeDetail">← 返回列表</button>

        <p v-if="detailLoading" class="kg-panel__hint">详情加载中…</p>
        <p v-else-if="detailError" class="kg-panel__warn">{{ detailError }}</p>

        <template v-else-if="detail">
          <h3 class="kg-detail__name">
            <span class="kg-detail__dot" :style="{ background: colorOf(detail.node.type) }" />
            {{ detail.node.name }}
          </h3>
          <p class="kg-detail__meta">
            <span :style="{ color: colorOf(detail.node.type) }">{{ detail.node.type || '未归类' }}</span>
            <span v-if="detail.node.city">· {{ detail.node.city }}</span>
            <span>· 度 {{ detail.node.degree }}</span>
          </p>
          <p v-if="detail.node.description" class="kg-detail__desc">{{ detail.node.description }}</p>

          <h4 class="kg-detail__sub">关联 {{ detail.neighbours.length }} 个</h4>
          <ul class="kg-detail__list">
            <li v-for="item in detail.neighbours" :key="item.edgeKey + item.nodeKey">
              <button type="button" class="kg-detail__rel" @click="openDetail(item.nodeKey)">
                <span class="kg-detail__rel-name">
                  <span class="kg-detail__dot" :style="{ background: colorOf(item.type) }" />
                  {{ item.name }}
                </span>
                <span class="kg-detail__rel-tag">{{ relationText(item.relation, item.km, item.weight) }}</span>
                <span v-if="item.edgeDescription" class="kg-detail__rel-desc">{{ item.edgeDescription }}</span>
              </button>
            </li>
          </ul>
        </template>
      </div>

      <ul v-else class="kg-list">
        <li v-for="hit in hits" :key="hit.key || `${hit.name}-${hit.type}`">
          <button type="button" class="kg-item" @click="openDetail(hit.key)">
            <p class="kg-name">
              <span class="kg-dot" :style="{ background: colorOf(hit.type) }" />
              {{ hit.name }}
              <span v-if="hitKeySet.has(hit.key)" class="kg-name__graph">图上已亮</span>
            </p>
            <p class="kg-meta">
              <span class="kg-type" :style="{ color: colorOf(hit.type) }">{{ hit.type || '未归类' }}</span>
              <span v-if="hit.city">· {{ hit.city }}</span>
              <span class="kg-via">· {{ hit.via }}</span>
            </p>
            <p v-if="hit.summary" class="kg-summary">{{ hit.summary }}</p>
          </button>
        </li>
      </ul>
    </template>
  </section>
</template>

<style scoped>
.kg-panel {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px;
  border: 1px solid #e5e7eb;
  border-radius: 16px;
  background: #fff;
  overflow: hidden;
}

.kg-panel__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  color: #111827;
  font-size: 13px;
  font-weight: 700;
}

.kg-panel__count {
  color: #6b7280;
  font-size: 11px;
  font-weight: 500;
}

.kg-panel__empty,
.kg-panel__hint,
.kg-panel__warn {
  margin: 0;
  color: #6b7280;
  font-size: 12px;
  line-height: 1.6;
}

.kg-panel__warn {
  color: #dc2626;
}

.kg-panel__graph {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.kg-list,
.kg-detail__list {
  flex: 1;
  margin: 0;
  padding: 0;
  list-style: none;
  overflow-y: auto;
}

.kg-list {
  max-height: 42vh;
}

.kg-item {
  display: block;
  width: 100%;
  padding: 8px 9px;
  border: 1px solid transparent;
  border-radius: 10px;
  background: #f9fafb;
  text-align: left;
  cursor: pointer;
}

.kg-item:hover {
  border-color: #c7d2fe;
  background: #f5f7ff;
}

.kg-name {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  color: #111827;
  font-size: 13px;
  font-weight: 600;
}

.kg-name__graph {
  padding: 0 5px;
  border-radius: 999px;
  background: #fef3c7;
  color: #b45309;
  font-size: 10px;
  font-weight: 500;
}

.kg-dot {
  flex: none;
  width: 7px;
  height: 7px;
  border-radius: 50%;
}

.kg-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin: 3px 0 0;
  color: #6b7280;
  font-size: 11px;
}

.kg-summary {
  display: -webkit-box;
  margin: 5px 0 0;
  color: #4b5563;
  font-size: 11px;
  line-height: 1.55;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 3;
  overflow: hidden;
}

.kg-detail {
  display: flex;
  flex-direction: column;
  gap: 8px;
  overflow-y: auto;
  max-height: 46vh;
}

.kg-detail__back {
  align-self: flex-start;
  padding: 2px 8px;
  border: 1px solid #e5e7eb;
  border-radius: 999px;
  background: #fff;
  color: #4b5563;
  font-size: 11px;
  cursor: pointer;
}

.kg-detail__name {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  color: #111827;
  font-size: 14px;
}

.kg-detail__dot {
  flex: none;
  width: 8px;
  height: 8px;
  border-radius: 50%;
}

.kg-detail__meta {
  margin: 0;
  color: #6b7280;
  font-size: 11px;
}

.kg-detail__desc {
  margin: 0;
  color: #374151;
  font-size: 12px;
  line-height: 1.65;
  white-space: pre-wrap;
}

.kg-detail__sub {
  margin: 4px 0 0;
  color: #111827;
  font-size: 12px;
}

.kg-detail__rel {
  display: flex;
  flex-direction: column;
  gap: 2px;
  width: 100%;
  padding: 7px 8px;
  border: 1px solid #eef2f7;
  border-radius: 9px;
  background: #f9fafb;
  text-align: left;
  cursor: pointer;
}

.kg-detail__rel:hover {
  border-color: #c7d2fe;
}

.kg-detail__rel-name {
  display: flex;
  align-items: center;
  gap: 5px;
  color: #111827;
  font-size: 12px;
  font-weight: 600;
}

.kg-detail__rel-tag {
  color: #2563eb;
  font-size: 11px;
}

.kg-detail__rel-desc {
  color: #6b7280;
  font-size: 10px;
  line-height: 1.5;
}
</style>
