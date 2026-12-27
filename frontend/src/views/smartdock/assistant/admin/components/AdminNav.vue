<template>
  <div class="sadm-nav-wrap" :class="{ 'is-overflow': navState.overflow }">
    <button
      type="button"
      class="sadm-nav-arrow"
      aria-label="向左滚动页签"
      title="向左滚动页签"
      :disabled="!navState.canLeft"
      @click="scrollNav(-1)"
    >
      <SvgIcon icon-class="caret-back" />
    </button>
    <nav ref="navRef" class="sadm-nav" aria-label="管理导航" @scroll.passive="syncNavScroll">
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
    <button
      type="button"
      class="sadm-nav-arrow"
      aria-label="向右滚动页签"
      title="向右滚动页签"
      :disabled="!navState.canRight"
      @click="scrollNav(1)"
    >
      <SvgIcon icon-class="caret-forward" />
    </button>
  </div>
</template>

<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import SvgIcon from '@/components/SvgIcon/index.vue';
import { navScrollState, navScrollStep, type NavScrollState } from './adminNavScroll';

export interface AdminNavItem {
  key: string;
  label: string;
  /** 可选数字角标（如待审核专家数）；0 / 空不渲染 */
  badge?: number;
}

const props = defineProps<{
  items: AdminNavItem[];
  modelValue: string;
}>();

defineEmits<{ (e: 'select', key: string): void }>();

const navRef = ref<HTMLElement | null>(null);
const navState = reactive<NavScrollState>({ overflow: false, canLeft: false, canRight: false });
let resizeObserver: ResizeObserver | null = null;

/** 工单5 M390-04：读页签栏几何，决定溢出与左右箭头是否可点（1440 不溢出时箭头不显示） */
function syncNavScroll() {
  const el = navRef.value;
  if (!el) return;
  Object.assign(
    navState,
    navScrollState({ scrollLeft: el.scrollLeft, scrollWidth: el.scrollWidth, clientWidth: el.clientWidth })
  );
}

function scrollNav(direction: -1 | 1) {
  const el = navRef.value;
  if (!el) return;
  const distance = direction < 0 ? el.scrollLeft : el.scrollWidth - el.clientWidth - el.scrollLeft;
  const delta = navScrollStep(el.clientWidth, distance);
  if (delta <= 0) return;
  if (typeof el.scrollBy === 'function') {
    el.scrollBy({ left: direction * delta, behavior: 'smooth' });
  } else {
    el.scrollLeft += direction * delta;
  }
}

watch(
  () => props.items.map((it) => it.key).join('|'),
  () => nextTick(syncNavScroll)
);

onMounted(() => {
  nextTick(syncNavScroll);
  window.addEventListener('resize', syncNavScroll, { passive: true });
  if (typeof ResizeObserver !== 'undefined' && navRef.value) {
    resizeObserver = new ResizeObserver(() => syncNavScroll());
    resizeObserver.observe(navRef.value);
  }
});

onBeforeUnmount(() => {
  window.removeEventListener('resize', syncNavScroll);
  resizeObserver?.disconnect();
  resizeObserver = null;
});
</script>

<style scoped>
.sadm-nav-wrap {
  display: flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
}
.sadm-nav {
  display: flex;
  flex: 1;
  min-width: 0;
  align-items: center;
  gap: 30px;
  overflow-x: auto;
  scrollbar-width: none;
}
.sadm-nav::-webkit-scrollbar {
  display: none;
}
.sadm-nav-arrow {
  display: none;
  flex: none;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  padding: 0;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-sm);
  background: var(--el-bg-color);
  color: var(--dcs-text-secondary);
  cursor: pointer;
}
.sadm-nav-wrap.is-overflow .sadm-nav-arrow {
  display: inline-flex;
}
.sadm-nav-arrow:hover:not(:disabled) {
  background: var(--el-fill-color-light);
  color: var(--dcs-text-primary);
}
.sadm-nav-arrow:disabled {
  opacity: 0.4;
  cursor: default;
}
.sadm-nav-arrow:focus-visible {
  outline: 2px solid var(--el-color-primary-light-5);
  outline-offset: 2px;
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
  .sadm-nav-arrow {
    width: 32px;
    height: 32px;
  }
  .sadm-nav-item {
    min-height: 44px;
    padding: 0;
    font-size: var(--dcs-font-base);
  }
}
</style>
