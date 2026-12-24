<template>
  <nav class="sadm-nav" aria-label="管理导航">
    <button
      v-for="it in items"
      :key="it.key"
      type="button"
      class="sadm-nav-item"
      :class="{ on: it.key === modelValue }"
      :aria-current="it.key === modelValue ? 'page' : undefined"
      @click="$emit('select', it.key)"
    >
      <b>{{ it.label }}</b>
      <span v-if="it.badge && it.badge > 0" class="sadm-nav-badge" :title="`${it.badge} 条待审核`">{{ it.badge }}</span>
    </button>
  </nav>
</template>

<script setup lang="ts">
export interface AdminNavItem {
  key: string;
  label: string;
  /** 可选数字角标（如待审核专家数）；0 / 空不渲染 */
  badge?: number;
}

defineProps<{
  items: AdminNavItem[];
  modelValue: string;
}>();

defineEmits<{ (e: 'select', key: string): void }>();
</script>

<style scoped>
.sadm-nav {
  display: flex;
  align-items: center;
  gap: 30px;
  overflow-x: auto;
  scrollbar-width: none;
}
.sadm-nav::-webkit-scrollbar {
  display: none;
}
.sadm-nav-item {
  position: relative;
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 9px 0 12px;
  border: none;
  background: transparent;
  font: inherit;
  font-size: var(--dcs-font-xl);
  line-height: 1.4;
  color: var(--dcs-text-secondary);
  cursor: pointer;
  transition: color 0.15s ease;
}
.sadm-nav-item:hover {
  color: var(--dcs-text-primary);
}
.sadm-nav-item.on {
  color: var(--el-color-primary);
  font-weight: 600;
}
.sadm-nav-item.on::after {
  content: '';
  position: absolute;
  left: 0;
  right: 0;
  bottom: -1px;
  height: 2px;
  border-radius: 2px;
  background: var(--el-color-primary);
}
.sadm-nav-item:focus-visible {
  outline: 2px solid var(--el-color-primary-light-5);
  outline-offset: 2px;
  border-radius: var(--dcs-radius-sm);
}
.sadm-nav-item b {
  font-weight: inherit;
  white-space: nowrap;
}
.sadm-nav-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  border-radius: 999px;
  background: var(--el-color-danger);
  color: var(--el-color-white);
  font-size: var(--dcs-font-xs);
  font-weight: 600;
  line-height: 1;
  box-sizing: border-box;
}
@media (max-width: 640px) {
  .sadm-nav {
    gap: 22px;
  }
  .sadm-nav-item {
    min-height: 44px;
    padding: 0;
    font-size: var(--dcs-font-base);
  }
}
</style>
