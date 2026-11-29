<script setup lang="ts">
import { RouterLink, RouterView } from 'vue-router'
</script>

<template>
  <header class="app-header">
    <strong>travel-planner</strong>
    <nav>
      <RouterLink to="/planner"> 行程规划 </RouterLink>
      <RouterLink to="/"> 首页 </RouterLink>
      <RouterLink to="/dashboard"> 数据大屏 </RouterLink>
      <RouterLink to="/admin"> 运营配置 </RouterLink>
      <RouterLink to="/demo"> Demo </RouterLink>
    </nav>
  </header>

  <main class="app-main">
    <RouterView />
  </main>
</template>

<style scoped>
.app-header {
  display: flex;
  align-items: center;
  gap: 24px;
  padding: 16px 24px;
  border-bottom: 1px solid #e5e7eb;
  background: #ffffff;
}

.app-header nav {
  display: flex;
  gap: 16px;
  font-size: 14px;
}

.app-header nav a {
  color: #4b5563;
}

.app-header nav a.router-link-active {
  color: #1d4ed8;
  font-weight: 600;
}

.app-main {
  padding: 24px;
}
</style>
