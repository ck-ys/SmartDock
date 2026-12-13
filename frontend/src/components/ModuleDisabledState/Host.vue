<template>
  <transition name="mds-fade">
    <div v-if="visible && moduleKey" ref="host" class="mds-host" :class="`mds-host-${variant}`" role="region" aria-label="功能未开启">
      <ModuleDisabledState :module-key="moduleKey" />
    </div>
  </transition>
</template>

<script setup lang="ts">
/**
 * 「模块未开启」内联空态的宿位（工单 F1 §3.5）：绝对定位铺满父容器
 * （父容器要 position: relative；挂哪由主审决定，不遮顶栏与左栏）。
 * request.ts 里 emitModuleDisabled 一响就淡入；路由换了自动收起。
 *
 * 主审补（2026-12-14）：父容器自己会滚动（旧后台的内容区就是滚动容器），而空态铺的只是内容顶部那一屏——
 * 用户已经滚到很下面时不回到顶上就看不见它；出现以后再一滚，空态又被卷走、露出底下没加载出来的内容。
 * 所以出现时先把内容区回到顶部，再把内容区的滚动锁住，收起时解开。
 */
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import ModuleDisabledState from './index.vue';
import { onModuleDisabled } from './moduleDisabledBus';

defineProps<{ variant: 'backend' | 'agent' }>();

const route = useRoute();
const host = ref<HTMLElement | null>(null);
const visible = ref(false);
const moduleKey = ref('');

let off: (() => void) | null = null;
let locked: HTMLElement | null = null;
let lockedOverflow = '';

function lockScroll(container: HTMLElement | null) {
  if (!container) return;
  locked = container;
  lockedOverflow = container.style.overflow;
  container.style.overflow = 'hidden';
}

function unlockScroll() {
  if (!locked) return;
  locked.style.overflow = lockedOverflow;
  locked = null;
}

onMounted(() => {
  off = onModuleDisabled((event) => {
    moduleKey.value = event.moduleKey;
    visible.value = true;
    void nextTick(() => {
      const container = host.value?.parentElement ?? null;
      container?.scrollTo({ top: 0 });
      lockScroll(container);
    });
  });
});

onBeforeUnmount(() => {
  off?.();
  off = null;
  unlockScroll();
});

// 路由变化（含同页换参数）自动隐藏，别让旧空态盖住新页面
watch(
  () => route.path,
  () => {
    visible.value = false;
  }
);

watch(visible, (shown) => {
  if (!shown) unlockScroll();
});
</script>

<style lang="scss" scoped>
.mds-host {
  position: absolute;
  inset: 0;
  z-index: 20;
  display: flex;
  align-items: center;
  justify-content: center;
  box-sizing: border-box;
  padding: 24px;
  overflow: auto;
  background: var(--dcs-bg-page, #ffffff);
  transition: opacity 0.18s ease;
}
.mds-host-backend {
  z-index: 30;
  background: var(--el-bg-color, #ffffff);
}
.mds-host-agent {
  background: var(--dcs-bg-page, #ffffff);
}

.mds-fade-enter-active,
.mds-fade-leave-active {
  transition: opacity 0.18s ease;
}
.mds-fade-enter-from,
.mds-fade-leave-to {
  opacity: 0;
}
</style>
