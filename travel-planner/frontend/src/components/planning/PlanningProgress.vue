<script setup lang="ts">
import { computed } from 'vue'

import type { StageView } from '@/api/schema'
import { usePlanningStore } from '@/stores/planning'

const planning = usePlanningStore()

const stages = computed<StageView[]>(() => planning.stages)

const connectionText = computed(() => {
  switch (planning.connection) {
    case 'connecting':
      return '正在连接进度…'
    case 'live':
      return '进度实时同步中'
    case 'reconnecting':
      return `连接中断，3 秒内自动重连（第 ${planning.attempts} 次）`
    case 'closed':
      return '规划已结束'
    case 'failed':
      return '进度连接失败，重新进入会话可恢复'
    default:
      return '等待规划开始'
  }
})

function stageStatus(stage: StageView): string {
  if (stage.status === 'COMPLETED') {
    return 'done'
  }
  if (stage.status === 'RUNNING') {
    return 'running'
  }
  if (stage.status === 'FAILED') {
    return 'failed'
  }
  return 'waiting'
}
</script>

<template>
  <section class="plan-progress" aria-label="规划进度">
    <header class="progress-head">
      <div>
        <p class="eyebrow">PLANNING PROGRESS</p>
        <h3>{{ planning.currentStageLabel || '规划进度' }}</h3>
      </div>
      <span class="percent">{{ planning.percent }}%</span>
    </header>

    <div class="progress-track" role="progressbar" :aria-valuenow="planning.percent">
      <span class="progress-fill" :style="{ width: `${planning.percent}%` }" />
    </div>

    <ol class="stage-list">
      <li v-for="stage in stages" :key="stage.stage" class="stage" :class="stageStatus(stage)">
        <span class="dot" />
        <span class="stage-label">{{ stage.stageLabel }}</span>
        <span class="stage-status">{{ stage.statusLabel }}</span>
      </li>
    </ol>

    <p class="progress-note" :class="{ warn: planning.connection === 'failed' }">
      {{ planning.error || planning.progress?.message || connectionText }}
    </p>
    <p v-if="planning.connection === 'reconnecting'" class="progress-connection">
      {{ connectionText }}
    </p>
  </section>
</template>

<style scoped>
.plan-progress {
  border: 1px solid var(--border-subtle, rgba(148, 163, 184, 0.25));
  border-radius: 14px;
  padding: 16px 18px;
  background: var(--surface-raised, rgba(15, 23, 42, 0.35));
  display: grid;
  gap: 12px;
}

.progress-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.eyebrow {
  margin: 0;
  font-size: 11px;
  letter-spacing: 0.14em;
  color: var(--text-muted, #94a3b8);
}

h3 {
  margin: 2px 0 0;
  font-size: 15px;
}

.percent {
  font-size: 20px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.progress-track {
  height: 6px;
  border-radius: 999px;
  background: rgba(148, 163, 184, 0.22);
  overflow: hidden;
}

.progress-fill {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, #38bdf8, #6366f1);
  transition: width 0.35s ease;
}

.stage-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(120px, 1fr));
  gap: 8px 12px;
}

.stage {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--text-muted, #94a3b8);
}

.stage .dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: rgba(148, 163, 184, 0.45);
  flex: none;
}

.stage.done {
  color: var(--text, #e2e8f0);
}

.stage.done .dot {
  background: #22c55e;
}

.stage.running {
  color: #38bdf8;
  font-weight: 600;
}

.stage.running .dot {
  background: #38bdf8;
  box-shadow: 0 0 0 4px rgba(56, 189, 248, 0.18);
}

.stage.failed {
  color: #f87171;
}

.stage.failed .dot {
  background: #f87171;
}

.stage-status {
  font-size: 11px;
  opacity: 0.75;
}

.progress-note {
  margin: 0;
  font-size: 12px;
  color: var(--text-muted, #94a3b8);
}

.progress-note.warn {
  color: #f87171;
}

.progress-connection {
  margin: 0;
  font-size: 12px;
  color: #facc15;
}
</style>
