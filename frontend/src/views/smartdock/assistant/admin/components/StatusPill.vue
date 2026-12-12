<template>
  <span class="sadm-pill" :class="tone">
    <i class="sadm-pill-dot" aria-hidden="true" />
    <span>{{ text }}</span>
  </span>
</template>

<script setup lang="ts">
defineProps<{
  text: string;
  tone: 'ok' | 'warn' | 'bad' | 'muted' | 'info';
}>();
</script>

<style scoped>
.sadm-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 1px 8px;
  border: 1px solid transparent;
  border-radius: 999px;
  font-size: var(--dcs-font-xs);
  line-height: 1.7;
  white-space: nowrap;
}
.sadm-pill-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: currentColor;
  flex: none;
}
.sadm-pill.ok {
  color: #067647;
  background: #ecfdf3;
  border-color: #abefc6;
}
.sadm-pill.warn {
  color: #b54708;
  background: #fffaeb;
  border-color: #fedf89;
}
.sadm-pill.bad {
  color: #b42318;
  background: #fef3f2;
  border-color: #fecdca;
}
.sadm-pill.muted {
  color: #475467;
  background: #f2f4f7;
  border-color: #e4e7ec;
}
.sadm-pill.info {
  color: #1d4ed8;
  background: #eff4ff;
  border-color: #84adff;
}
</style>
