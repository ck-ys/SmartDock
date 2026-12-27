<template>
  <nav v-if="rows.length" class="asn" aria-label="智能体导航">
    <button
      v-for="row in rows"
      :key="row.key"
      type="button"
      class="asn-row"
      :class="{ on: activeKey === row.key }"
      :aria-current="activeKey === row.key ? 'page' : undefined"
      :title="row.title"
      @click="go(row)"
    >
      <IconSpan :name="row.icon" :size="16" />
      <span class="asn-label">{{ row.label }}</span>
    </button>
  </nav>
</template>

<script setup lang="ts">
/**
 * 智能体工作台左栏的顶部导航（2026-12-15 用户纠偏，对齐 ZCode 极简侧栏）：
 * 只放智能体自己的入口——自动化 / 能力中心 / 扩展市场，不再分组、不再带计数；
 * 业务模块 / 待审文件 / 模型与钥匙 / 成员 / 租户 / 套餐 / 权限矩阵等全部回企业后台。
 * 行有哪些、去哪、亮哪行全在 agentNav.ts（纯函数、有单测）；这里只负责跳转后通知外层收起手机抽屉。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import { useUserStore } from '@/store/modules/user';
import { activeNavKey, buildAgentNav, shouldHideAgentNav, type AgentNavRow } from './agentNav';

const emit = defineEmits<{ navigate: [] }>();

const router = useRouter();
const userStore = useUserStore();

/** Q10-09：手机档（≤992）左栏变抽屉，收起管理导航，避免 4 行入口占掉半屏任务列表 */
const mqMobile =
  typeof window !== 'undefined' && typeof window.matchMedia === 'function'
    ? window.matchMedia('(max-width: 992px)')
    : null;
const isMobile = ref(mqMobile ? mqMobile.matches : false);
const onMq = (e: MediaQueryListEvent) => {
  isMobile.value = e.matches;
};
onMounted(() => mqMobile?.addEventListener?.('change', onMq));
onBeforeUnmount(() => mqMobile?.removeEventListener?.('change', onMq));

const rows = computed<AgentNavRow[]>(() => {
  if (shouldHideAgentNav(isMobile.value)) {
    return [];
  }
  return buildAgentNav({
    permissions: userStore.permissions,
    marketReady: !userStore.demoAccount
  }).primary;
});

const activeKey = computed(() => activeNavKey(router.currentRoute.value.path));

function go(row: AgentNavRow) {
  emit('navigate');
  void router.push(row.to);
}
</script>

<style lang="scss" scoped>
/* ZCode 侧栏同款：裸行 32px、圆角 8、14px 字；静息无底色，悬停浅灰，选中一层轻底、无左侧竖条。
   导航在 .side-body 之外（列表单独滚动），左右内距 8px 与下方会话行对齐。 */
.asn {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 0 8px 6px;
}
.asn-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  height: 32px;
  padding: 0 10px;
  border: 0;
  border-radius: 8px;
  background: none;
  font-family: inherit;
  font-size: 14px;
  font-weight: 400;
  text-align: left;
  color: var(--color-foreground-subtle, var(--dcs-text-secondary));
  user-select: none;
  cursor: pointer;
  transition:
    background-color 0.16s,
    color 0.16s;

  &:hover:not(.on) {
    background: var(--color-surface-hover, color-mix(in srgb, var(--app-text, #181818) 6%, transparent));
    color: var(--color-foreground, var(--dcs-text-primary));
  }
  &:focus-visible {
    outline: 2px solid var(--color-ask-foreground, var(--el-color-primary));
    outline-offset: 2px;
  }
  &.on {
    background: var(--color-selected, var(--app-active));
    color: var(--color-foreground, var(--text));
    font-weight: 500;
  }
}
.asn-label {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
