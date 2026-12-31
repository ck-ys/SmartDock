<template>
  <aside class="sp" role="region" aria-label="右侧面板">
    <div class="sp-tabs" role="group" aria-label="右侧面板页签">
      <div
        v-for="t in tabs"
        :key="t.key"
        class="sp-tab-item"
        :class="{ on: activeKey === t.key, child: t.kind === 'child' }"
      >
        <button
          type="button"
          class="sp-tab"
          :class="{ on: activeKey === t.key }"
          :aria-pressed="activeKey === t.key"
          :data-tab-kind="t.kind"
          @click="onTabClick(t)"
        >
          <span
            v-if="t.kind === 'child'"
            class="sp-tab-av"
            :class="'tone-' + toneOf(t.runId)"
            aria-hidden="true"
          >{{ initialOf(t.label) }}</span>
          <span class="sp-tab-label">{{ t.label }}</span>
          <span v-if="t.kind === 'review' && reviewTotalCount > 0" class="sp-tab-badge">{{ reviewTotalCount }}</span>
        </button>
        <button
          v-if="t.closable"
          type="button"
          class="sp-tab-x"
          :aria-label="`关闭 ${t.label}`"
          :title="`关闭 ${t.label}`"
          @click.stop="closeTab(t)"
        >
          ×
        </button>
      </div>
      <span class="sp-grow" />
      <span
        v-if="sandbox"
        class="sp-sandbox"
        :class="'is-' + sandbox.tone"
        :data-sandbox-badge="sandbox.tone"
        :title="sandbox.title"
        role="status"
      >
        <span class="sp-sandbox-dot" aria-hidden="true"></span>
        <span class="sp-sandbox-text">{{ sandbox.text }}</span>
      </span>
      <button
        v-if="sandbox?.showSettings"
        type="button"
        class="sp-sandbox-go"
        title="去设置里开启沙箱环境"
        @click="emit('sandbox-settings')"
      >
        去设置
      </button>
      <button type="button" class="sp-close" title="收起右侧面板" aria-label="收起右侧面板" @click="emit('close')">收起</button>
    </div>

    <div class="sp-body">
      <div v-show="isFileLike" class="sp-file">
        <slot name="file" :tab="fileTab" />
      </div>
      <div v-if="activeKind === 'plans'" class="sp-plans" data-testid="plans-directory">
        <div v-if="planItems.length === 0" class="sp-plan-empty">暂无计划（历史会话不保留计划步骤）</div>
        <button
          v-for="p in planItems"
          :key="p.key"
          type="button"
          class="sp-plan-item"
          :data-plan-key="p.key"
          @click="openPlanFromDirectory(p)"
        >
          <span class="sp-plan-title">{{ p.title || '未命名计划' }}</span>
          <span class="sp-plan-meta">
            <span class="sp-plan-status" :class="p.status">{{ planStatusLabel(p.status) }}</span>
            <span class="sp-plan-sum">{{ planStepsSummary(p) }}</span>
          </span>
        </button>
      </div>
      <div v-else-if="activeKind === 'plan'" class="sp-plan-detail" data-testid="plan-detail">
        <plan-card v-if="activePlan" :plan="activePlan" full />
        <div v-else class="sp-plan-missing">这条计划已不在当前会话里，请回到「计划」目录重新选择。</div>
      </div>
      <subagent-directory-pane
        v-else-if="activeKind === 'directory'"
        :running="subagentStore.state.running"
        :ended="subagentStore.state.ended"
        :ended-total="subagentStore.state.endedTotal"
        :has-more-ended="subagentStore.state.hasMoreEnded"
        :page-size="subagentStore.state.pageSize"
        :loading="subagentStore.state.loading"
        :error="subagentStore.state.loadError"
        @open-run="onOpenRun"
        @retry="emit('retry')"
        @load-more="emit('load-more', $event)"
      />
      <subagent-child-view
        v-else-if="activeKind === 'child' && activeRunId"
        :run-id="activeRunId"
        :loading="activeChildLoading"
        :error="activeChildError"
      />
    </div>
  </aside>
</template>

<script setup lang="ts">
/**
 * 右栏顶层壳（WP-E）：统一渲染页签条（文件 / 审查 / 子智能体目录 / 每个打开的子会话），
 * 文件与审查的内容仍由 FilePanel 通过默认插槽 #file 提供（不把子智能体塞进 FilePanel 的 activeTab）。
 *
 * - 目录页签 ≥768px 可见，<768px 隐藏且激活的目录页签回落到文件；
 * - 打开的子会话页签同一 run 只开一个、可关闭、失效 run 自动剪枝（siderTabs + subagentStore）；
 * - filePanel.state.open 继续代表右栏整体开合（几何 / fpWide 不变）。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import SubagentDirectoryPane from './subagent/SubagentDirectoryPane.vue';
import SubagentChildView from './subagent/SubagentChildView.vue';
import PlanCard from './PlanCard.vue';
import { subagentStore, subagentTone } from './subagent/subagentStore';
import {
  buildSideTabs,
  replaceActiveIfHidden,
  siderTabs,
  type BuildSideTabsOptions,
  type SideTabEntry
} from './subagent/siderTabs';
import {
  planStatusLabel,
  planStepsSummary,
  type PlanDirectoryItem,
  type PlanDirectoryStep,
  type PlanStatus
} from './planDirectory';
import { filePanel } from './filePanel';
import type { SandboxBadgeModel } from './filePanel';
import { collectReviewRounds, reviewFileCount, type ReviewTurnLike } from './reviewGroups';

const props = withDefaults(
  defineProps<{
    turns?: ReviewTurnLike[];
    /** 测试 / 宿主可显式覆盖；不传按视口断点（≥768px 显示目录页签） */
    showDirectory?: boolean;
    /** Q10-11：会话计划目录（最新在前）；为空时不显示「计划」页签 */
    plans?: PlanDirectoryItem[];
    /** 2026-12-28 拍板 Q1 案 1：页签栏紧凑沙箱状态标签；加载中 / 未知为 null（不渲染） */
    sandbox?: SandboxBadgeModel | null;
  }>(),
  { showDirectory: undefined, sandbox: null }
);

const emit = defineEmits<{
  close: [];
  retry: [];
  /** 目录「再显示」：面板随事件带上的「请求结束」回调（宿主在请求结束时调用它），这里原样转发给宿主 */
  'load-more': [done: () => void];
  /** 2026-12-28 拍板 Q1 案 1：沙箱不可用时点「去设置」 */
  'sandbox-settings': [];
}>();

const mq =
  typeof window !== 'undefined' && typeof window.matchMedia === 'function' ? window.matchMedia('(min-width: 768px)') : null;
const mqMatches = ref(mq ? mq.matches : true);
const onMq = (e: MediaQueryListEvent) => {
  mqMatches.value = e.matches;
};
onMounted(() => mq?.addEventListener('change', onMq));
onBeforeUnmount(() => mq?.removeEventListener('change', onMq));

const dirVisible = computed(() => (props.showDirectory === undefined ? mqMatches.value : props.showDirectory));

const labels = computed<Record<string, string>>(() => {
  const out: Record<string, string> = { ...siderTabs.state.labels };
  for (const id of subagentStore.state.openedRunIds) {
    const run = subagentStore.findRun(id);
    if (run?.name) {
      out[id] = run.name;
    }
  }
  return out;
});

const planItems = computed<PlanDirectoryItem[]>(() => props.plans ?? []);
const tabs = computed(() => {
  const opts: BuildSideTabsOptions = {
    showDirectory: dirVisible.value,
    labels: labels.value,
    showPlans: planItems.value.length > 0,
    fileTabs: siderTabs.state.fileTabs,
    planTabs: siderTabs.state.planTabs
  };
  return buildSideTabs(subagentStore.state.openedRunIds, opts);
});
const activeKey = computed(() => siderTabs.state.active);
const activeTab = computed<SideTabEntry>(() => tabs.value.find((t) => t.key === activeKey.value) ?? tabs.value[0]);
const activeKind = computed(() => activeTab.value?.kind ?? 'files');
const activeRunId = computed(() => (activeTab.value?.kind === 'child' ? activeTab.value.runId ?? '' : ''));
const activeChildRun = computed(() => (activeRunId.value ? subagentStore.findRun(activeRunId.value) : undefined));
const activeChildError = computed(() => (activeRunId.value ? subagentStore.state.detailErrorByRun[activeRunId.value] ?? '' : ''));
const activeChildLoading = computed(() => !!activeRunId.value && !activeChildRun.value && !activeChildError.value);
const isFileLike = computed(
  () => activeKind.value === 'files' || activeKind.value === 'review' || activeKind.value === 'file'
);
const fileTab = computed<'files' | 'review'>(() => (activeKind.value === 'review' ? 'review' : 'files'));
const reviewTotalCount = computed(() => reviewFileCount(collectReviewRounds(props.turns ?? [])));
const activePlan = computed<{
  planId?: string;
  title?: string;
  steps: PlanDirectoryStep[];
  status?: PlanStatus;
} | null>(() => {
  if (activeKind.value !== 'plan') return null;
  const key = activeTab.value?.planKey ?? '';
  const item = planItems.value.find((p) => p.key === key);
  if (!item) return null;
  return {
    planId: item.planId || undefined,
    title: item.title || '未命名计划',
    steps: item.steps,
    status: item.status
  };
});

function toneOf(runId: string | undefined): string {
  return subagentTone(subagentStore.findRun(runId)?.color);
}
function initialOf(label: string): string {
  return (label || '子').trim().charAt(0) || '子';
}

/** 让 FilePanel 内部状态与当前激活页签保持一致（文件页签 = 对应路径；文件列表 = 清单态） */
function syncFilePanelToActive(): void {
  const t = activeTab.value;
  if (!t) return;
  if (t.kind === 'file' && t.path) {
    const version = t.version ?? null;
    const same =
      filePanel.state.open &&
      filePanel.state.mode === 'saved' &&
      filePanel.state.path === t.path &&
      (filePanel.state.version ?? null) === version;
    if (!same) {
      filePanel.openSaved({ path: t.path, version });
    }
    return;
  }
  if (t.kind === 'files') {
    if (filePanel.state.open && filePanel.state.mode !== 'list') {
      filePanel.openList();
    }
    return;
  }
  if (t.kind === 'review') {
    if (!filePanel.state.open) {
      filePanel.openReview();
    }
  }
}

function onTabClick(t: SideTabEntry): void {
  if (t.kind === 'files') {
    siderTabs.show('files');
    if (!filePanel.state.open || filePanel.state.mode !== 'list') {
      filePanel.openList();
    }
    return;
  }
  if (t.kind === 'file' && t.path) {
    siderTabs.openFile(t.path, { version: t.version ?? null });
    syncFilePanelToActive();
    return;
  }
  if (t.kind === 'review') {
    if (!filePanel.state.open) {
      filePanel.openReview();
    }
    siderTabs.show('review');
    return;
  }
  if (t.kind === 'plans') {
    siderTabs.show('plans');
    return;
  }
  if (t.kind === 'plan' && t.planKey) {
    siderTabs.openPlan(t.planKey, { label: t.label });
    return;
  }
  if (t.kind === 'directory') {
    siderTabs.show('directory');
    return;
  }
  if (t.kind === 'child' && t.runId) {
    siderTabs.show(`child:${t.runId}`);
  }
}

function openPlanFromDirectory(p: PlanDirectoryItem): void {
  if (!p?.key) return;
  siderTabs.openPlan(p.key, { label: p.title || '计划' });
}

function closeTab(t: SideTabEntry): void {
  if (t.kind === 'child' && t.runId) {
    siderTabs.closeChild(t.runId);
  } else if (t.kind === 'file' && t.path) {
    siderTabs.closeFileTab(t.path);
  } else if (t.kind === 'plan' && t.planKey) {
    siderTabs.closePlanTab(t.planKey);
  }
  syncFilePanelToActive();
}

function onOpenRun(runId: string): void {
  const run = subagentStore.findRun(runId);
  siderTabs.showChild(runId, { label: run?.name });
}

// 目录页签隐藏（<768px）：当前激活在目录则回落文件
watch(
  dirVisible,
  (visible) => {
    if (!visible && siderTabs.state.active === 'directory') {
      siderTabs.show(replaceActiveIfHidden(siderTabs.state.active, false));
      syncFilePanelToActive();
    }
  },
  { immediate: true }
);

// 激活页签不在当前页签列表里（run 被剪枝 / 目录隐藏 / 计划消失）：回落文件
watch(
  () => tabs.value.map((t) => t.key).join('|'),
  () => {
    if (tabs.value.some((t) => t.key === siderTabs.state.active)) {
      return;
    }
    // 页签被剪枝 / 目录隐藏 / 切线程后激活键不在列表：回落文件页签
    siderTabs.show('files');
    syncFilePanelToActive();
  },
  { immediate: true }
);

// 文件卡 / 确认卡 / 列表打开（openCount 递增）→ 切回文件页签（已保存文件自动开/复用文件页签）；审查直达由 reviewTick 驱动
watch(
  () => filePanel.state.openCount,
  () => {
    const st = filePanel.state;
    if (st.mode === 'saved' && st.path) {
      siderTabs.openFile(st.path, { version: st.version });
      return;
    }
    const cur = siderTabs.state.active;
    // 右栏宿主由目录 / 子会话入口用 openList 刚打开时，紧接着切到的页签不能被这里拉回「文件」
    if (
      st.mode === 'list' &&
      (cur === 'directory' || cur === 'plans' || cur.startsWith('plan:') || cur.startsWith('child:'))
    ) {
      return;
    }
    siderTabs.show('files');
  }
);
</script>

<style lang="scss" scoped>
.sp {
  display: flex;
  flex-direction: column;
  width: 100%;
  height: 100%;
  min-height: 0;
  border-left: 1px solid var(--dcs-border-color-light);
  background: var(--dcs-bg-card);
  color: var(--dcs-text-primary);
}
.sp-tabs {
  display: flex;
  align-items: center;
  gap: 2px;
  flex: none;
  padding: 6px 8px 0;
  border-bottom: 1px solid var(--dcs-border-color-light);
  overflow-x: auto;
  scrollbar-width: thin;
}
.sp-tab-item {
  display: inline-flex;
  align-items: center;
  flex: none;
  border-bottom: 2px solid transparent;
  color: var(--dcs-text-secondary);
}
.sp-tab-item.on {
  border-bottom-color: var(--dcs-color-primary);
  color: var(--dcs-text-primary);
}
.sp-tab {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  max-width: 8.5rem;
  padding: 5px 6px;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  font-size: var(--dcs-font-base);
  cursor: pointer;
  white-space: nowrap;
}
.sp-tab.on {
  font-weight: 600;
}
.sp-tab:hover {
  color: var(--dcs-text-primary);
}
.sp-tab-label {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sp-tab-av {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 18px;
  height: 18px;
  border-radius: var(--dcs-radius-sm);
  background: color-mix(in srgb, var(--sg-tone, var(--el-color-primary)) 14%, transparent);
  color: var(--sg-tone, var(--el-color-primary));
  font-size: var(--dcs-font-xs);
  font-weight: 600;
}
.tone-blue {
  --sg-tone: var(--el-color-primary);
}
.tone-green {
  --sg-tone: var(--el-color-success);
}
.tone-orange {
  --sg-tone: var(--el-color-warning);
}
.tone-purple {
  --sg-tone: color-mix(in srgb, var(--el-color-primary) 55%, var(--el-color-danger));
}
.tone-cyan {
  --sg-tone: color-mix(in srgb, var(--el-color-primary) 50%, var(--el-color-success));
}
.sp-tab-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  border-radius: var(--dcs-radius-sm);
  background: var(--dcs-text-primary);
  color: var(--dcs-bg-card);
  font-size: var(--dcs-font-xs);
  font-weight: 500;
}
.sp-tab-x {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 18px;
  height: 18px;
  margin-left: -2px;
  padding: 0;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-secondary);
  font: inherit;
  font-size: var(--dcs-font-base);
  line-height: 1;
  cursor: pointer;
}
.sp-tab-x:hover {
  background: var(--dcs-bg-fill-light);
  color: var(--dcs-text-primary);
}
.sp-grow {
  flex: 1 1 auto;
}
.sp-sandbox {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex: none;
  padding: 0 4px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  line-height: 16px;
  white-space: nowrap;
}
.sp-sandbox.is-ok .sp-sandbox-dot {
  background: var(--dcs-color-success);
}
.sp-sandbox.is-off .sp-sandbox-dot {
  background: var(--dcs-color-warning);
}
.sp-sandbox-dot {
  flex: none;
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: var(--dcs-text-placeholder);
}
.sp-sandbox-text {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
}
.sp-sandbox-go {
  flex: none;
  padding: 0 4px;
  border: 0;
  background: transparent;
  color: var(--el-color-primary);
  font: inherit;
  font-size: var(--dcs-font-xs);
  cursor: pointer;
  white-space: nowrap;
}
.sp-sandbox-go:hover {
  text-decoration: underline;
}
.sp-close {
  flex: none;
  height: 24px;
  padding: 0 8px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-sm);
  background: var(--dcs-bg-card);
  color: var(--dcs-text-secondary);
  font: inherit;
  font-size: var(--dcs-font-sm);
  cursor: pointer;
}
.sp-close:hover {
  color: var(--dcs-text-primary);
  border-color: var(--dcs-border-color);
}
.sp-body {
  flex: 1 1 auto;
  min-height: 0;
  display: flex;
  flex-direction: column;
}
.sp-file {
  flex: 1 1 auto;
  min-height: 0;
  display: flex;
  flex-direction: column;
}
.sp-file > :deep(*) {
  flex: 1 1 auto;
  min-height: 0;
}
.sp-plans {
  flex: 1 1 auto;
  min-height: 0;
  overflow-y: auto;
  padding: 8px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.sp-plan-empty {
  padding: 20px 8px;
  text-align: center;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
}
.sp-plan-item {
  display: flex;
  flex-direction: column;
  gap: 4px;
  width: 100%;
  padding: 8px 10px;
  border: 1px solid transparent;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-primary);
  font: inherit;
  font-size: var(--dcs-font-base);
  text-align: left;
  cursor: pointer;
}
.sp-plan-item:hover {
  background: var(--dcs-bg-fill-light);
}
.sp-plan-item:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: -2px;
}
.sp-plan-title {
  font-weight: 500;
  overflow-wrap: anywhere;
}
.sp-plan-meta {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
}
.sp-plan-status {
  padding: 0 6px;
  border-radius: var(--dcs-radius-xs);
  background: var(--dcs-bg-fill-light);
  color: var(--dcs-text-secondary);
}
.sp-plan-status.pending {
  color: var(--el-color-primary);
}
.sp-plan-status.confirmed {
  color: var(--el-color-success);
}
.sp-plan-status.cancelled,
.sp-plan-status.expired {
  color: var(--dcs-text-secondary);
}
.sp-plan-status.adjusted {
  color: var(--el-color-warning);
}
.sp-plan-detail {
  flex: 1 1 auto;
  min-height: 0;
  overflow-y: auto;
  padding: 8px;
}
.sp-plan-missing {
  padding: 20px 8px;
  text-align: center;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
}
</style>
