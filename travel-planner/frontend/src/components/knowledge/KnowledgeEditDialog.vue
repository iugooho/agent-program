<script setup lang="ts">
/**
 * 知识图谱 · 节点 / 关系的编辑弹窗（新增与修改共用）。
 *
 * 不传 initial 就是新建：节点的键留空时后端自动生成 `ent:名称`，边由后端按 `起点|终点` 生成边键。
 * 传了 initial 就是修改：键锁定不可改，保存走 PUT。
 *
 * 边的两端不一定在当前画布上（画布按度数截断，新建节点度数为 0 就看不见），
 * 所以给一个按名称远程查节点的入口，查到的结果并进下拉候选。
 */

import { computed, ref } from 'vue'

import {
  createEdge,
  createNode,
  fetchNodes,
  updateEdge,
  updateNode,
  type KgEdge,
  type KgEdgePayload,
  type KgNode,
  type KgNodePayload
} from '@/api/knowledge'

const props = defineProps<{
  kind: 'node' | 'edge'
  /** 类型候选，来自当前图的类型分布 */
  types: string[]
  /** 关系候选，来自当前图里出现过的关系 */
  relations: string[]
  /** 当前图上的节点，作为边的起点/终点候选 */
  nodes: { nodeKey: string; name: string }[]
  /** 已经选中某个节点时，作为新关系的起点预填 */
  presetSource?: string
  /** 传了就是修改，不传是新建 */
  initial?: KgNode | KgEdge | null
}>()

const emit = defineEmits<{ close: []; saved: [message: string, nodeKey?: string] }>()

const busy = ref(false)
const errorText = ref('')

const initialNode = computed<KgNode | null>(() =>
  props.kind === 'node' ? ((props.initial as KgNode | null) ?? null) : null
)
const initialEdge = computed<KgEdge | null>(() =>
  props.kind === 'edge' ? ((props.initial as KgEdge | null) ?? null) : null
)
const isEdit = computed(() => Boolean(props.initial))

// 节点表单
const name = ref(initialNode.value?.name ?? '')
const nodeKey = ref(initialNode.value?.nodeKey ?? '')
const type = ref(initialNode.value?.type ?? props.types[0] ?? '地点')
const province = ref(initialNode.value?.province ?? '')
const city = ref(initialNode.value?.city ?? '')
const district = ref(initialNode.value?.district ?? '')
const lat = ref<number | null>(initialNode.value?.lat ?? null)
const lng = ref<number | null>(initialNode.value?.lng ?? null)
const aliasText = ref((initialNode.value?.aliases ?? []).join('、'))
const description = ref(initialNode.value?.description ?? '')

// 边表单
const sourceKey = ref(initialEdge.value?.sourceKey ?? props.presetSource ?? '')
const targetKey = ref(initialEdge.value?.targetKey ?? '')
const relation = ref(initialEdge.value?.relation ?? props.relations[0] ?? 'RELATED')
const weight = ref<number | null>(initialEdge.value?.weight ?? 1)
const km = ref<number | null>(initialEdge.value?.km ?? null)
const edgeDescription = ref(initialEdge.value?.description ?? '')

const title = computed(() => {
  if (props.kind === 'node') {
    return isEdit.value ? '编辑节点' : '新增节点'
  }
  return isEdit.value ? '编辑关系' : '新增关系'
})

const lookupText = ref('')
const lookupRows = ref<{ nodeKey: string; name: string }[]>([])
const lookupBusy = ref(false)
const lookupHint = ref('')

const candidates = computed(() => {
  const map = new Map<string, string>()
  props.nodes.forEach((item) => map.set(item.nodeKey, item.name))
  lookupRows.value.forEach((item) => map.set(item.nodeKey, item.name))
  // 修改边时，两端可能都不在当前画布上，先把它们补进候选，免得下拉显示空
  if (initialEdge.value) {
    map.set(
      initialEdge.value.sourceKey,
      map.get(initialEdge.value.sourceKey) ?? initialEdge.value.sourceKey
    )
    map.set(
      initialEdge.value.targetKey,
      map.get(initialEdge.value.targetKey) ?? initialEdge.value.targetKey
    )
  }
  return [...map.entries()].map(([nodeKey, name]) => ({ nodeKey, name }))
})

async function lookup(): Promise<void> {
  const kw = lookupText.value.trim()
  if (!kw) {
    return
  }
  lookupBusy.value = true
  lookupHint.value = ''
  try {
    const page = await fetchNodes({ q: kw, page: 1, size: 20 })
    lookupRows.value = page.items.map((item) => ({ nodeKey: item.nodeKey, name: item.name }))
    lookupHint.value =
      page.items.length === 0
        ? `库里没有名称含「${kw}」的节点`
        : `找到 ${page.items.length} 个，已并进下面的下拉`
  } catch (error: unknown) {
    lookupHint.value = error instanceof Error ? error.message : '查询失败'
  } finally {
    lookupBusy.value = false
  }
}

function optionalNumber(value: number | null): number | null {
  return value === null || Number.isNaN(value) ? null : value
}

function optionalText(value: string): string | null {
  const trimmed = value.trim()
  return trimmed ? trimmed : null
}

async function save(): Promise<void> {
  errorText.value = ''
  busy.value = true
  try {
    if (props.kind === 'node') {
      if (!name.value.trim()) {
        throw new Error('节点名称必填')
      }
      const payload: KgNodePayload = {
        nodeKey: nodeKey.value.trim(),
        name: name.value.trim(),
        type: type.value.trim() || '地点',
        province: optionalText(province.value),
        city: optionalText(city.value),
        district: optionalText(district.value),
        lat: optionalNumber(lat.value),
        lng: optionalNumber(lng.value),
        description: description.value.trim(),
        aliases: aliasText.value
          .split(/[、,，]/)
          .map((item) => item.trim())
          .filter(Boolean),
        source: 'manual'
      }
      if (initialNode.value) {
        const updated = await updateNode(initialNode.value.nodeKey, payload)
        emit('saved', `已保存节点「${updated.name}」`, updated.nodeKey)
        return
      }
      const created = await createNode(payload)
      emit('saved', `已新增节点「${created.name}」（${created.nodeKey}）`, created.nodeKey)
      return
    }

    if (!sourceKey.value || !targetKey.value) {
      throw new Error('起点和终点都要选')
    }
    if (sourceKey.value === targetKey.value) {
      throw new Error('起点和终点不能是同一个节点')
    }
    const payload: KgEdgePayload = {
      edgeKey: initialEdge.value?.edgeKey ?? `${sourceKey.value}|${targetKey.value}`,
      sourceKey: sourceKey.value,
      targetKey: targetKey.value,
      relation: relation.value.trim() || 'RELATED',
      weight: optionalNumber(weight.value),
      km: optionalNumber(km.value),
      description: edgeDescription.value.trim(),
      source: 'manual'
    }
    if (initialEdge.value) {
      await updateEdge(initialEdge.value.edgeKey, payload)
      emit('saved', `已保存关系 ${initialEdge.value.edgeKey}`)
      return
    }
    await createEdge(payload)
    emit('saved', `已新增关系 ${payload.edgeKey}`)
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '保存失败'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="modal" @click.self="emit('close')">
    <form class="dialog" @submit.prevent="save">
      <h3>{{ title }}</h3>

      <template v-if="kind === 'node'">
        <label>
          <span>名称 *</span>
          <input v-model="name" placeholder="如 沙溪古镇" autofocus />
        </label>
        <div class="grid2">
          <label>
            <span>类型</span>
            <input v-model="type" list="kg-dialog-types" placeholder="景点 / 城市 / 餐饮" />
            <datalist id="kg-dialog-types">
              <option v-for="item in types" :key="item" :value="item" />
            </datalist>
          </label>
          <label>
            <span>节点键{{ isEdit ? '（不可改）' : '（留空自动 ent:名称）' }}</span>
            <input v-model="nodeKey" :disabled="isEdit" placeholder="poi:xxx" />
          </label>
        </div>
        <div class="grid2">
          <label><span>省份</span><input v-model="province" placeholder="云南省" /></label>
          <label><span>城市</span><input v-model="city" placeholder="大理" /></label>
          <label><span>片区</span><input v-model="district" placeholder="剑川县" /></label>
          <label><span>别名（、或逗号分隔）</span><input v-model="aliasText" /></label>
          <label><span>纬度</span><input v-model.number="lat" type="number" step="0.0001" /></label>
          <label><span>经度</span><input v-model.number="lng" type="number" step="0.0001" /></label>
        </div>
        <label>
          <span>描述</span>
          <textarea
            v-model="description"
            rows="3"
            placeholder="一句话说明这个地点是什么、为什么值得去"
          />
        </label>
      </template>

      <template v-else>
        <div class="lookup">
          <label>
            <span>找不到节点？按名称查一下</span>
            <input
              v-model="lookupText"
              placeholder="如 沙溪古镇 / 洱海"
              @keyup.enter.prevent="lookup"
            />
          </label>
          <button type="button" class="ghost" :disabled="lookupBusy" @click="lookup">
            {{ lookupBusy ? '查询中…' : '查找' }}
          </button>
        </div>
        <p v-if="lookupHint" class="tip">{{ lookupHint }}</p>

        <label>
          <span>起点 *</span>
          <select v-model="sourceKey" :disabled="isEdit">
            <option value="">选择起点</option>
            <option v-for="item in candidates" :key="item.nodeKey" :value="item.nodeKey">
              {{ item.name }} · {{ item.nodeKey }}
            </option>
          </select>
        </label>
        <label>
          <span>终点 *</span>
          <select v-model="targetKey" :disabled="isEdit">
            <option value="">选择终点</option>
            <option v-for="item in candidates" :key="item.nodeKey" :value="item.nodeKey">
              {{ item.name }} · {{ item.nodeKey }}
            </option>
          </select>
        </label>
        <div class="grid2">
          <label>
            <span>关系</span>
            <input v-model="relation" list="kg-dialog-relations" placeholder="NEAR / RELATED" />
            <datalist id="kg-dialog-relations">
              <option v-for="item in relations" :key="item" :value="item" />
            </datalist>
          </label>
          <label><span>权重</span><input v-model.number="weight" type="number" step="0.1" /></label>
          <label><span>距离 km</span><input v-model.number="km" type="number" step="0.1" /></label>
        </div>
        <label>
          <span>说明</span>
          <textarea
            v-model="edgeDescription"
            rows="2"
            placeholder="可选，如 相距 18 公里，车程 30 分钟"
          />
        </label>
        <p v-if="!isEdit" class="tip">
          边键由后端按「起点|终点」生成；同一条边已存在时会提示，直接去选中它改权重即可。
        </p>
      </template>

      <p v-if="errorText" class="alert">{{ errorText }}</p>

      <div class="row end">
        <button type="button" class="ghost" @click="emit('close')">取消</button>
        <button type="submit" :disabled="busy">{{ busy ? '保存中…' : '保存' }}</button>
      </div>
    </form>
  </div>
</template>

<style scoped>
.modal {
  position: fixed;
  inset: 0;
  z-index: 60;
  display: grid;
  place-items: center;
  background: rgba(15, 23, 42, 0.35);
}

.dialog {
  display: grid;
  gap: 10px;
  width: min(580px, 92vw);
  max-height: 88vh;
  overflow: auto;
  padding: 20px;
  border-radius: 12px;
  background: #fff;
  box-shadow: 0 20px 50px rgba(15, 23, 42, 0.18);
}

h3 {
  margin: 0 0 4px;
  color: #0f172a;
  font-size: 16px;
}

label {
  display: grid;
  gap: 5px;
  color: #64748b;
  font-size: 12px;
}

input,
select,
textarea {
  padding: 8px 10px;
  border: 1px solid #dbe3ef;
  background: #fff;
  color: #0f172a;
  font-size: 13px;
  font-family: inherit;
}

input:disabled,
select:disabled {
  background: #f1f5f9;
  color: #94a3b8;
}

.grid2 {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}

.lookup {
  display: grid;
  grid-template-columns: 1fr auto;
  gap: 8px;
  align-items: end;
}

.tip {
  margin: 0;
  color: #94a3b8;
  font-size: 12px;
  line-height: 1.6;
}

.alert {
  margin: 0;
  padding: 9px 12px;
  border: 1px solid #f2b8b5;
  background: #fff5f5;
  color: #b91c1c;
  font-size: 12px;
}

.row {
  display: flex;
  gap: 8px;
}

.row.end {
  justify-content: flex-end;
  margin-top: 6px;
}

button {
  padding: 8px 18px;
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

@media (max-width: 640px) {
  .grid2 {
    grid-template-columns: 1fr;
  }
}
</style>
