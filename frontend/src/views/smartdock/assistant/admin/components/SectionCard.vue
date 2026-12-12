<template>
  <section class="sadm-card">
    <div v-if="label" class="sadm-card-label">{{ label }}</div>
    <div v-if="title || $slots.actions" class="sadm-card-head">
      <div class="sadm-card-ttl">
        <b>{{ title }}</b>
        <span v-if="note" class="sadm-card-note">{{ note }}</span>
      </div>
      <div v-if="$slots.actions" class="sadm-card-actions"><slot name="actions" /></div>
    </div>
    <div class="sadm-card-body" :class="{ plain }"><slot /></div>
  </section>
</template>

<script setup lang="ts">
defineProps<{
  label?: string;
  title?: string;
  note?: string;
  plain?: boolean;
}>();
</script>

<style scoped>
.sadm-card {
  background: var(--el-bg-color-overlay);
  border: 1px solid var(--el-border-color-light);
  border-radius: var(--dcs-radius-lg);
  margin-bottom: var(--dcs-space-lg);
}
.sadm-card-label {
  padding: var(--dcs-space-md) var(--dcs-space-lg) 0;
  font-size: var(--dcs-font-xs);
  font-weight: 600;
  color: var(--dcs-text-secondary);
}
.sadm-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--dcs-space-md);
  padding: 14px var(--dcs-space-lg);
  border-bottom: 1px solid var(--el-border-color-lighter);
}
.sadm-card-ttl {
  display: flex;
  align-items: baseline;
  gap: var(--dcs-space-sm);
  min-width: 0;
  flex-wrap: wrap;
}
.sadm-card-ttl b {
  font-size: var(--dcs-font-lg);
  font-weight: 600;
  color: var(--dcs-text-primary);
}
.sadm-card-note {
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-secondary);
}
.sadm-card-actions {
  display: flex;
  align-items: center;
  gap: var(--dcs-space-sm);
  flex: none;
  flex-wrap: wrap;
}
.sadm-card-body {
  padding: 0 var(--dcs-space-lg);
}
.sadm-card-body.plain {
  padding: 0;
}
@media (max-width: 760px) {
  .sadm-card-head {
    flex-direction: column;
    align-items: flex-start;
    gap: var(--dcs-space-sm);
  }
  .sadm-card-actions {
    width: 100%;
  }
}
</style>
