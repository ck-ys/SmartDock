<template>
  <nav class="sadm-nav" aria-label="AI 助手管理导航">
    <template v-for="g in groups" :key="g.label">
      <div class="sadm-nav-group">{{ g.label }}</div>
      <button
        v-for="it in g.items"
        :key="it.key"
        type="button"
        class="sadm-nav-item"
        :class="{ on: it.key === modelValue }"
        :aria-current="it.key === modelValue ? 'page' : undefined"
        @click="$emit('select', it.key)"
      >
        <span class="sadm-nav-tx">
          <b>{{ it.label }}</b>
          <em v-if="it.desc">{{ it.desc }}</em>
        </span>
      </button>
    </template>
  </nav>
</template>

<script setup lang="ts">
import { computed } from 'vue';

export interface AdminNavItem {
  key: string;
  label: string;
  desc?: string;
  group: string;
}

const props = defineProps<{
  items: AdminNavItem[];
  modelValue: string;
}>();

defineEmits<{ (e: 'select', key: string): void }>();

const groups = computed(() => {
  const out: Array<{ label: string; items: AdminNavItem[] }> = [];
  for (const it of props.items) {
    let g = out.find((x) => x.label === it.group);
    if (!g) {
      g = { label: it.group, items: [] };
      out.push(g);
    }
    g.items.push(it);
  }
  return out;
});
</script>

<style scoped>
.sadm-nav {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.sadm-nav-group {
  padding: 14px 10px 6px;
  font-size: var(--dcs-font-xs);
  font-weight: 600;
  color: var(--dcs-text-secondary);
  letter-spacing: 0.04em;
}
.sadm-nav-group:first-child {
  padding-top: 0;
}
.sadm-nav-item {
  display: flex;
  align-items: center;
  width: 100%;
  padding: 9px 10px;
  border: 1px solid transparent;
  border-radius: var(--dcs-radius-md);
  background: transparent;
  text-align: left;
  cursor: pointer;
  transition: background-color 0.15s ease, border-color 0.15s ease;
}
.sadm-nav-item:hover {
  background: var(--el-fill-color-light);
}
.sadm-nav-item.on {
  background: var(--el-color-primary-light-9);
  border-color: var(--el-color-primary-light-7);
}
.sadm-nav-tx {
  display: flex;
  flex-direction: column;
  gap: 1px;
  min-width: 0;
}
.sadm-nav-tx b {
  font-size: var(--dcs-font-base);
  font-weight: 500;
  color: var(--dcs-text-primary);
}
.sadm-nav-item.on .sadm-nav-tx b {
  color: var(--el-color-primary);
  font-weight: 600;
}
.sadm-nav-tx em {
  font-style: normal;
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
@media (max-width: 992px) {
  .sadm-nav {
    flex-direction: row;
    align-items: center;
    gap: var(--dcs-space-sm);
    overflow-x: auto;
    padding-bottom: 4px;
  }
  .sadm-nav-group {
    display: none;
  }
  .sadm-nav-item {
    flex: none;
    width: auto;
    padding: 8px 12px;
    border-color: var(--el-border-color-light);
    background: var(--el-bg-color-overlay);
  }
  .sadm-nav-tx em {
    display: none;
  }
  .sadm-nav-tx b {
    white-space: nowrap;
  }
}
</style>
