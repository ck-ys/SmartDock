<template>
  <el-config-provider :locale="appStore.locale" :size="appStore.size">
    <!-- 批3：业务壳 ↔ 智能体工作台是顶层换端，给一次轻微淡入（内页切换走 AppMain 既有过渡，不受影响）。
         before-enter：跨产品那次导航的色板同步在这里落地（旧页已淡出，还带着自己的配色；新页进场前才换） -->
    <router-view v-slot="{ Component }">
      <transition name="shell-fade" mode="out-in" @before-enter="flushPalette">
        <component :is="Component" />
      </transition>
    </router-view>
    <!-- 平台转向（2026-12-14）两个全局覆盖层：首启形态向导（owner 还没确认过形态时弹一次）、
         强制改密门（首装 owner 首登 / 管理员建的成员 / 重置过密码：不改密码进不了工作台）。
         两个组件都自己读 store 决定显隐，登录页 / 首启页上不出现。 -->
    <SetupWizard />
    <PwdChangeGate />
  </el-config-provider>
</template>

<script setup lang="ts">
import { useSettingsStore } from '@/store/modules/settings';
import { applyThemeMode, flushRoutePalette } from '@/utils/theme';
import { useAppStore } from '@/store/modules/app';
import SetupWizard from '@/components/SetupWizard/index.vue';
import PwdChangeGate from '@/components/PwdChangeGate/index.vue';

const appStore = useAppStore();

// 初始化外观：明暗由这里同步（皮肤 skin 在 main.ts 更早的 applyInitialSkin 已挂好）。
// 必须在 setup 顶层同步执行——放到 onMounted 会晚于子组件的 useChartTokens() 求值，
// computed 缓存了 :root 默认色，刷新后图表会停在默认强调色（界面已换色、图没换）
const settingsStore = useSettingsStore();
applyThemeMode(settingsStore.dark);

/**
 * 新的顶层页面进场前（平台转向 Q4 修订，2026-12-14）：把跨产品那次导航压着的色板同步落地。
 * 色板只属于智能体工作台；属性挂在整站根节点上，等旧页面淡出、新页面进场前才换，
 * 两个产品都不会在过渡途中变色。没有压着的同步（同一个产品里换页）就什么都不做。
 * 2026-12-26：工作台主题一并落地（data-ws-theme 与 /agent 内的 html.dark）。
 */
function flushPalette() {
  flushRoutePalette(settingsStore.palette, settingsStore.workbenchTheme);
}
</script>

<style>
.shell-fade-enter-active,
.shell-fade-leave-active {
  transition: opacity 0.14s ease;
}
.shell-fade-enter-from,
.shell-fade-leave-to {
  opacity: 0;
}
@media (prefers-reduced-motion: reduce) {
  .shell-fade-enter-active,
  .shell-fade-leave-active {
    transition: none;
  }
}
</style>
