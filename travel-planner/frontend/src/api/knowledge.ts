import axios from 'axios'

import { http } from '@/api/http'

// 知识图谱的接口在 docs/openapi.json 里有完整定义，但 schema.ts 由 gen:api 生成，
// 这里沿用 adminConsole.ts 的写法手写类型，字段与后端契约保持一致。

/** 图上的一个节点。 */
export interface KgNode {
  nodeKey: string
  name: string
  type: string
  province: string | null
  city: string | null
  district: string | null
  lat: number | null
  lng: number | null
  degree: number
  description: string
  aliases: string[]
  source: string
}

/** 图上的一条边。 */
export interface KgEdge {
  edgeKey: string
  sourceKey: string
  targetKey: string
  relation: string
  weight: number | null
  km: number | null
  description: string
  source: string
}

/** 一次查询返回的整张图。totalNodes/totalEdges 是库里的全量，不是本次返回的条数。 */
export interface KgGraph {
  nodes: KgNode[]
  edges: KgEdge[]
  totalNodes: number
  totalEdges: number
  types: Record<string, number>
}

/** 分页结果。 */
export interface KgPage<T> {
  items: T[]
  total: number
  page: number
  size: number
}

/** 节点新增/修改的入参。 */
export interface KgNodePayload {
  nodeKey: string
  name: string
  type: string
  province?: string | null
  city?: string | null
  district?: string | null
  lat?: number | null
  lng?: number | null
  description?: string
  aliases?: string[]
  source?: string
}

/** 边新增/修改的入参。 */
export interface KgEdgePayload {
  edgeKey: string
  sourceKey: string
  targetKey: string
  relation: string
  weight?: number | null
  km?: number | null
  description?: string
  source?: string
}

/** 某次 run 点亮了什么。 */
export interface KgRunHits {
  runId: string
  nodeKeys: string[]
  edgeKeys: string[]
  agents: string[]
}

/** 有过命中记录的 run。 */
export interface KgRunSummary {
  runId: string
  nodes: number
  edges: number
  at: string
}

/** 图谱接口失败。 */
export class KnowledgeError extends Error {
  constructor(
    readonly status: number,
    message: string
  ) {
    super(message)
    this.name = 'KnowledgeError'
  }
}

/** 取一张可画的图；不传 limit 表示"全部"，后端不做截断。 */
export async function fetchGraph(limit?: number, q = ''): Promise<KgGraph> {
  return requestData<KgGraph>(
    http.get('/v1/admin/knowledge/graph', { params: { limit, q: q || undefined } }),
    '图谱加载失败'
  )
}

/** 按节点键取子图（含一跳邻居），回放时用；不传 limit 表示不截断。 */
export async function fetchFocus(keys: string[], limit?: number): Promise<KgGraph> {
  return requestData<KgGraph>(
    http.get('/v1/admin/knowledge/focus', { params: { keys: keys.join(','), limit } }),
    '子图加载失败'
  )
}

/** 规划台侧：单个节点 + 一跳邻居。 */
export interface KgNodeNeighbour {
  nodeKey: string
  name: string
  type: string
  city: string | null
  degree: number
  description: string
  edgeKey: string
  relation: string
  weight: number | null
  km: number | null
  edgeDescription: string
}

/** 规划台侧：节点详情载荷。 */
export interface KgNodeDetail {
  node: KgNode
  neighbours: KgNodeNeighbour[]
}

/** 规划台：按节点键取子图（普通登录用户可读，不走 admin）。 */
export async function fetchInsightFocus(keys: string[], limit = 120): Promise<KgGraph> {
  return requestData<KgGraph>(
    http.get('/v1/knowledge/focus', { params: { keys: keys.join(','), limit } }),
    '子图加载失败'
  )
}

/** 规划台：节点详情 + 邻居。 */
export async function fetchNodeDetail(key: string, limit = 20): Promise<KgNodeDetail> {
  return requestData<KgNodeDetail>(
    http.get('/v1/knowledge/node', { params: { key, limit } }),
    '节点详情加载失败'
  )
}

/** 节点分页。 */
export async function fetchNodes(
  query: { q?: string; type?: string; page?: number; size?: number } = {}
): Promise<KgPage<KgNode>> {
  return requestData<KgPage<KgNode>>(
    http.get('/v1/admin/knowledge/nodes', { params: clean(query) }),
    '节点列表加载失败'
  )
}

/** 边分页，可按节点键过滤。 */
export async function fetchEdges(
  query: { nodeKey?: string; page?: number; size?: number } = {}
): Promise<KgPage<KgEdge>> {
  return requestData<KgPage<KgEdge>>(
    http.get('/v1/admin/knowledge/edges', { params: clean(query) }),
    '边列表加载失败'
  )
}

/** 新建节点。 */
export async function createNode(payload: KgNodePayload): Promise<KgNode> {
  return requestData<KgNode>(http.post('/v1/admin/knowledge/nodes', payload), '节点新建失败')
}

/** 修改节点。 */
export async function updateNode(nodeKey: string, payload: KgNodePayload): Promise<KgNode> {
  return requestData<KgNode>(
    http.put(`/v1/admin/knowledge/nodes/${encodeURIComponent(nodeKey)}`, payload),
    '节点保存失败'
  )
}

/** 删除节点（后端会连带删掉挂在它身上的边）。 */
export async function deleteNode(nodeKey: string): Promise<void> {
  await requestData<null>(
    http.delete(`/v1/admin/knowledge/nodes/${encodeURIComponent(nodeKey)}`),
    '节点删除失败'
  )
}

/** 新建边。 */
export async function createEdge(payload: KgEdgePayload): Promise<KgEdge> {
  return requestData<KgEdge>(http.post('/v1/admin/knowledge/edges', payload), '边新建失败')
}

/** 修改边。 */
export async function updateEdge(edgeKey: string, payload: KgEdgePayload): Promise<KgEdge> {
  return requestData<KgEdge>(
    http.put(`/v1/admin/knowledge/edges/${encodeURIComponent(edgeKey)}`, payload),
    '边保存失败'
  )
}

/** 删除边。 */
export async function deleteEdge(edgeKey: string): Promise<void> {
  await requestData<null>(
    http.delete(`/v1/admin/knowledge/edges/${encodeURIComponent(edgeKey)}`),
    '边删除失败'
  )
}

/** 最近有命中的 run，供回放下拉。 */
export async function fetchRuns(limit = 20): Promise<KgRunSummary[]> {
  return requestData<KgRunSummary[]>(
    http.get('/v1/admin/knowledge/runs', { params: { limit } }),
    '命中记录加载失败'
  )
}

/** 某次 run 点亮的节点与边。 */
export async function fetchRunHits(runId: string): Promise<KgRunHits> {
  return requestData<KgRunHits>(
    http.get(`/v1/admin/knowledge/runs/${encodeURIComponent(runId)}/hits`),
    '命中详情加载失败'
  )
}

function clean(params: object): Record<string, unknown> {
  const result: Record<string, unknown> = {}
  Object.entries(params).forEach(([key, value]) => {
    if (value !== undefined && value !== null && value !== '') {
      result[key] = value
    }
  })
  return result
}

async function requestData<T>(
  request: Promise<{ status: number; data: { code: number; message?: string; data?: T } }>,
  fallback: string
): Promise<T> {
  try {
    const response = await request
    if (response.data.code !== 0) {
      throw new KnowledgeError(response.status, response.data.message ?? fallback)
    }
    // 删除类接口成功时 data 就是 null，只有 undefined（字段缺失）才算异常
    if (response.data.data === undefined) {
      throw new KnowledgeError(response.status, fallback)
    }
    return response.data.data
  } catch (error: unknown) {
    if (error instanceof KnowledgeError) {
      throw error
    }
    if (axios.isAxiosError<{ message?: string }>(error)) {
      throw new KnowledgeError(
        error.response?.status ?? 0,
        error.response?.data?.message ?? fallback
      )
    }
    return Promise.reject(error instanceof Error ? error : new Error(fallback))
  }
}
