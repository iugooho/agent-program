<script setup lang="ts">
import { computed } from 'vue'

import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()

/** 首页未登录也能打开，所以入口按「有没有用户信息」和「有没有管理台权限」分别判断。 */
const loggedIn = computed(() => auth.user !== null)
const canConsole = computed(() => auth.can('admin.console.access'))

const entries = computed(() => [
  {
    to: '/dashboard',
    tag: 'OPS',
    title: '数据大屏',
    desc: '预聚合加实时埋点：8 个核心指标、热门城市分布、环节耗时、消息队列状态，2 秒一帧推过来。',
    enabled: loggedIn.value && canConsole.value,
    note: loggedIn.value ? '当前账号没有管理台权限' : '登录且具备管理台权限才能看'
  },
  {
    to: '/admin/console',
    tag: 'ADM',
    title: '企业后台',
    desc: '用户启停、方案审核、操作日志、定时任务四块合一，写操作会自动留痕。',
    enabled: loggedIn.value && canConsole.value,
    note: loggedIn.value ? '当前账号没有管理台权限' : '登录且具备管理台权限才能看'
  },
  {
    to: '/admin/segments',
    tag: 'SEG',
    title: '用户画像分组',
    desc: '按最近活跃程度把有埋点的用户分成高频活跃 / 活跃 / 沉默 / 流失，看人数、占比和人均事件量。',
    enabled: loggedIn.value && canConsole.value,
    note: loggedIn.value ? '当前账号没有管理台权限' : '登录且具备管理台权限才能看'
  },
  {
    to: '/trips',
    tag: 'PLAN',
    title: '生成行程',
    desc: '一句自然语言，交给智能体解析需求、查景点和天气，按天排出能照着走的行程与预算。',
    enabled: loggedIn.value,
    note: '登录后可用'
  },
  {
    to: '/profile',
    tag: 'ME',
    title: '个人中心',
    desc: '账号信息、出行偏好，以及当前账号挂着哪些角色和权限。',
    enabled: loggedIn.value,
    note: '登录后可用'
  }
])

const stack: string[] = ['Vue 3', 'Spring Boot', 'MyBatis', 'Redis', 'RabbitMQ', 'WebSocket']
</script>

<template>
  <section class="home">
    <header class="hero">
      <p class="eyebrow">TRAVEL AGENT</p>
      <h1>一句话，变成一份能带走的行程</h1>
      <p class="lede">
        DeepSeek 负责理解需求，高德补景点，和风天气给预报，Java 校验时间与预算；每一次生成都会打点，
        汇总到监控大屏上。
      </p>
      <div class="hero__actions">
        <router-link v-if="loggedIn" class="cta" to="/trips">开始规划</router-link>
        <router-link v-else class="cta" to="/login">登录后开始</router-link>
        <router-link v-if="canConsole" class="cta cta--ghost" to="/dashboard"
          >看数据大屏</router-link
        >
      </div>
    </header>

    <section class="entries">
      <router-link
        v-for="item in entries"
        :key="item.to"
        class="card"
        :class="{ 'card--off': !item.enabled }"
        :to="item.to"
      >
        <span class="card__tag">{{ item.tag }}</span>
        <h2>{{ item.title }}</h2>
        <p>{{ item.desc }}</p>
        <span class="card__note">{{ item.enabled ? '进入 →' : item.note }}</span>
      </router-link>
    </section>

    <footer class="stack">
      <span v-for="item in stack" :key="item">{{ item }}</span>
    </footer>
  </section>
</template>

<style scoped>
.home {
  display: grid;
  gap: 30px;
  max-width: 1080px;
  margin: 0 auto;
}

.eyebrow {
  margin: 0;
  color: #2563eb;
  font-size: 12px;
  font-weight: 800;
  letter-spacing: 0.12em;
}

.hero h1 {
  max-width: 760px;
  margin: 6px 0 12px;
  font-size: clamp(30px, 5vw, 50px);
  line-height: 1.1;
}

.lede {
  max-width: 680px;
  margin: 0;
  color: #64748b;
  line-height: 1.8;
}

.hero__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 22px;
}

.cta {
  padding: 11px 22px;
  border: 1px solid #2563eb;
  border-radius: 999px;
  background: #2563eb;
  color: #ffffff;
  font-size: 14px;
  font-weight: 700;
  text-decoration: none;
  transition:
    transform 0.2s ease,
    box-shadow 0.2s ease;
}

.cta:hover {
  transform: translateY(-1px);
  box-shadow: 0 14px 30px rgb(37 99 235 / 26%);
}

.cta--ghost {
  background: #ffffff;
  color: #2563eb;
}

.entries {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: 16px;
}

.card {
  display: grid;
  gap: 8px;
  padding: 22px;
  border: 1px solid #dbe3ef;
  border-radius: 16px;
  background: #ffffff;
  color: inherit;
  text-decoration: none;
  box-shadow: 0 16px 50px rgb(15 23 42 / 6%);
  transition:
    transform 0.2s ease,
    box-shadow 0.2s ease,
    border-color 0.2s ease;
}

.card:hover {
  transform: translateY(-2px);
  border-color: rgb(37 99 235 / 45%);
  box-shadow: 0 22px 54px rgb(37 99 235 / 14%);
}

.card--off {
  opacity: 0.66;
}

.card__tag {
  color: #2563eb;
  font-size: 11px;
  font-weight: 800;
  letter-spacing: 0.14em;
}

.card h2 {
  margin: 0;
  font-size: 20px;
}

.card p {
  margin: 0;
  color: #64748b;
  font-size: 14px;
  line-height: 1.7;
}

.card__note {
  margin-top: 4px;
  color: #94a3b8;
  font-size: 12px;
}

.stack {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding-top: 4px;
}

.stack span {
  padding: 4px 10px;
  border: 1px solid #e2e8f0;
  border-radius: 999px;
  color: #94a3b8;
  font-size: 12px;
}
</style>
