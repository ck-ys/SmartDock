<template>
  <div class="sadm-row" :class="{ danger }">
    <div class="sadm-row-tx">
      <b>{{ title }}</b>
      <em v-if="desc">{{ desc }}</em>
      <slot name="under" />
    </div>
    <div class="sadm-row-ctl"><slot /></div>
  </div>
</template>

<script setup lang="ts">
defineProps<{
  title: string;
  desc?: string;
  danger?: boolean;
}>();
</script>

<style scoped>
.sadm-row {
  display: flex;
  align-items: center;
  gap: var(--dcs-space-lg);
  min-height: 52px;
  padding: var(--dcs-space-sm) 0;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
.sadm-row:last-child {
  border-bottom: none;
}
.sadm-row-tx {
  display: flex;
  flex-direction: column;
  gap: 2px;
  flex: 1 1 auto;
  min-width: 0;
}
.sadm-row-tx b {
  font-size: var(--dcs-font-base);
  font-weight: 500;
  color: var(--dcs-text-primary);
}
.sadm-row-tx em {
  font-style: normal;
  font-size: var(--dcs-font-xs);
  line-height: 1.55;
  color: var(--dcs-text-secondary);
}
.sadm-row-ctl {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: var(--dcs-space-sm);
  flex: none;
  flex-wrap: wrap;
}
.sadm-row.danger {
  margin-top: var(--dcs-space-md);
  padding: var(--dcs-space-md);
  border: 1px solid var(--el-color-danger-light-5);
  border-radius: var(--dcs-radius-md);
  background: var(--el-color-danger-light-9);
}
.sadm-row.danger .sadm-row-tx b {
  color: var(--el-color-danger);
}
@media (max-width: 760px) {
  .sadm-row {
    flex-direction: column;
    align-items: stretch;
    gap: var(--dcs-space-sm);
  }
  .sadm-row-ctl {
    justify-content: flex-start;
  }
}
</style>
