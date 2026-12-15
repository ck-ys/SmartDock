<template>
  <div class="sadm-shell">
    <header class="sadm-shell-head">
      <div class="sadm-shell-title">
        <h1>{{ title }}</h1>
        <slot name="badges" />
      </div>
      <p v-if="desc" class="sadm-shell-desc">{{ desc }}</p>
      <div v-if="$slots.actions" class="sadm-shell-actions"><slot name="actions" /></div>
      <!-- Q2-1（2026-12-13）：左导轨换成顶部页签；内容分区与旧 tab key 一个不动 -->
      <div class="sadm-shell-tabs"><slot name="nav" /></div>
    </header>
    <main class="sadm-shell-main">
      <slot />
    </main>
  </div>
</template>

<script setup lang="ts">
defineProps<{
  title: string;
  desc?: string;
}>();
</script>

<style scoped>
.sadm-shell {
  max-width: 1120px;
  padding-top: var(--dcs-space-sm);
}
.sadm-shell-head {
  padding: 0 0 var(--dcs-space-lg);
}
.sadm-shell-title {
  display: flex;
  align-items: center;
  gap: var(--dcs-space-sm);
  flex-wrap: wrap;
}
.sadm-shell-title h1 {
  margin: 0;
  font-size: var(--dcs-font-2xl);
  line-height: 1.3;
  font-weight: 600;
  color: var(--dcs-text-primary);
}
.sadm-shell-desc {
  margin: 6px 0 0;
  font-size: var(--dcs-font-base);
  line-height: 1.6;
  color: var(--dcs-text-secondary);
}
.sadm-shell-actions {
  display: flex;
  align-items: center;
  gap: var(--dcs-space-sm);
  margin-top: var(--dcs-space-md);
  flex-wrap: wrap;
}
.sadm-shell-tabs {
  margin-top: var(--dcs-space-md);
  border-bottom: 1px solid var(--dcs-border-color-light);
}
.sadm-shell-main {
  min-width: 0;
}
</style>
