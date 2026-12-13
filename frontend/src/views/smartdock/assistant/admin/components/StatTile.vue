<template>
  <div class="sadm-stat">
    <div class="sadm-stat-num">{{ value }}</div>
    <div class="sadm-stat-lbl">{{ label }}</div>
    <div v-if="hint" class="sadm-stat-hint">{{ hint }}</div>
  </div>
</template>

<script setup lang="ts">
defineProps<{
  value: string | number;
  label: string;
  hint?: string;
}>();
</script>

<style scoped>
.sadm-stat {
  display: flex;
  flex-direction: column;
  gap: 1px;
  min-width: 0;
}
.sadm-stat-num {
  font-size: var(--dcs-kpi-size);
  font-weight: 600;
  line-height: 1.2;
  color: var(--dcs-text-primary);
  font-variant-numeric: tabular-nums;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sadm-stat-lbl {
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-secondary);
}
.sadm-stat-hint {
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-placeholder);
}
</style>
