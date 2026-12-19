<script setup lang="ts">
/**
 * 后台用户管理面板：关键字 + 状态筛选、分页、启停账号。
 *
 * 后端禁止对自己启停，这里同样把当前登录账号的按钮置灰，避免点了才报错。
 */

import { computed, onMounted, ref } from 'vue'

import { fetchAdminUsers, updateUserStatus, type AdminUser } from '@/api/adminConsole'
import { useAuthStore } from '@/stores/auth'

const SIZE = 20

const auth = useAuthStore()
const users = ref<AdminUser[]>([])
const total = ref(0)
const page = ref(1)
const keyword = ref('')
const status = ref('')
const loading = ref(false)
const errorText = ref('')
const notice = ref('')
const busyId = ref<number | null>(null)

const pageCount = computed(() => Math.max(1, Math.ceil(total.value / SIZE)))

const selfName = computed(() => auth.user?.username ?? '')

function timeText(value: string | null): string {
  return value ? value.replace('T', ' ') : '—'
}

function statusLabel(value: string): string {
  if (value === 'ACTIVE') {
    return '正常'
  }
  if (value === 'DISABLED') {
    return '已禁用'
  }
  return '已删除'
}

function isSelf(user: AdminUser): boolean {
  return user.username === selfName.value
}

async function load(): Promise<void> {
  loading.value = true
  errorText.value = ''
  try {
    const result = await fetchAdminUsers({
      keyword: keyword.value.trim(),
      status: status.value,
      page: page.value,
      size: SIZE
    })
    users.value = result.items
    total.value = result.total
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '用户列表加载失败'
  } finally {
    loading.value = false
  }
}

async function toggle(user: AdminUser): Promise<void> {
  busyId.value = user.id
  errorText.value = ''
  notice.value = ''
  const next = user.status === 'DISABLED' ? 'ACTIVE' : 'DISABLED'
  try {
    const updated = await updateUserStatus(user.id, next)
    users.value = users.value.map((item) => (item.id === updated.id ? updated : item))
    notice.value = `${updated.username} 已${next === 'ACTIVE' ? '启用' : '禁用'}`
  } catch (error: unknown) {
    errorText.value = error instanceof Error ? error.message : '账号状态更新失败'
  } finally {
    busyId.value = null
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
        <span>关键字</span>
        <input v-model="keyword" type="search" placeholder="账号 / 邮箱 / 昵称" />
      </label>
      <label>
        <span>状态</span>
        <select v-model="status">
          <option value="">全部</option>
          <option value="ACTIVE">正常</option>
          <option value="DISABLED">已禁用</option>
        </select>
      </label>
      <button type="submit" :disabled="loading">查询</button>
    </form>

    <p v-if="errorText" class="alert">
      <span class="alert__tag">失败</span>
      <span>{{ errorText }}</span>
    </p>
    <p v-if="notice" class="notice">{{ notice }}</p>

    <p v-if="loading" class="hint">正在加载用户…</p>
    <p v-else-if="users.length === 0" class="hint">没有匹配的用户。</p>

    <div v-else class="table-scroll">
      <table class="table">
        <thead>
          <tr>
            <th>账号</th>
            <th>昵称</th>
            <th>邮箱</th>
            <th>角色</th>
            <th>状态</th>
            <th>注册时间</th>
            <th>最近登录</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="user in users" :key="user.id">
            <td>
              <strong>{{ user.username }}</strong>
              <span v-if="isSelf(user)" class="self-tag">本人</span>
            </td>
            <td>{{ user.nickname || '—' }}</td>
            <td>{{ user.email || '—' }}</td>
            <td>
              <code>{{ user.role }}</code>
            </td>
            <td>
              <span class="badge" :class="`badge--${user.status.toLowerCase()}`">
                {{ statusLabel(user.status) }}
              </span>
            </td>
            <td>{{ timeText(user.createTime) }}</td>
            <td>{{ timeText(user.lastLoginTime) }}</td>
            <td>
              <button
                type="button"
                class="link"
                :disabled="isSelf(user) || busyId === user.id || user.status === 'DELETED'"
                @click="toggle(user)"
              >
                {{ busyId === user.id ? '处理中…' : user.status === 'DISABLED' ? '启用' : '禁用' }}
              </button>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <div class="pager">
      <span>共 {{ total }} 个账号，第 {{ page }} / {{ pageCount }} 页</span>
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
  min-width: 0;
  gap: 16px;
}

.filters {
  display: flex;
  flex-wrap: wrap;
  align-items: end;
  gap: 14px;
}

.filters label {
  display: grid;
  gap: 6px;
  color: #64748b;
  font-size: 12px;
}

.filters input,
.filters select {
  min-width: 200px;
  padding: 9px 12px;
  border: 1px solid #dbe3ef;
  background: #fff;
  color: #0f172a;
  font-size: 14px;
}

.filters select {
  min-width: 120px;
}

.filters button,
.pager button {
  padding: 9px 18px;
  border: 1px solid #1d4ed8;
  background: #1d4ed8;
  color: #fff;
  cursor: pointer;
}

.pager button:disabled {
  border-color: #cbd5e1;
  background: #eef2f7;
  color: #94a3b8;
  cursor: not-allowed;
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

.table {
  width: 100%;
  border-collapse: collapse;
  background: #fff;
  font-size: 14px;
}

.table-scroll {
  width: 100%;
  min-width: 0;
  overflow-x: auto;
  overscroll-behavior-inline: contain;
}

.table th,
.table td {
  padding: 11px 12px;
  border-bottom: 1px solid #eef2f7;
  text-align: left;
  white-space: nowrap;
}

.table th {
  background: #f8fafc;
  color: #64748b;
  font-size: 12px;
  font-weight: 700;
}

.table td {
  color: #334155;
}

.table code {
  padding: 2px 8px;
  background: #eef2f7;
  color: #334155;
}

.self-tag {
  margin-left: 6px;
  padding: 1px 6px;
  background: #dbeafe;
  color: #1e40af;
  font-size: 11px;
}

.badge {
  padding: 2px 8px;
  font-size: 12px;
}

.badge--active {
  background: #dcfce7;
  color: #15803d;
}

.badge--disabled {
  background: #fee2e2;
  color: #b91c1c;
}

.badge--deleted {
  background: #e2e8f0;
  color: #475569;
}

.link {
  padding: 4px 10px;
  border: 1px solid #1d4ed8;
  background: #fff;
  color: #1d4ed8;
  cursor: pointer;
}

.link:disabled {
  border-color: #e2e8f0;
  color: #cbd5e1;
  cursor: not-allowed;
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
</style>
