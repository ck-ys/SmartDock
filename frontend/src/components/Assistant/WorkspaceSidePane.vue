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
          v-if="t.closable && t.runId"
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
      <button type="button" class="sp-close" title="收起右侧面板" aria-label="收起右侧面板" @click="emit('close')">收起</button>
    </div>

    <div class="sp-body">
      <div v-show="isFileLike" class="sp-file">
        <slot name="file" :tab="fileTab" />
      </div>
      <subagent-directory-pane
        v-if="activeKind === 'directory'"
        :running="subagentStore.state.running"
        :ended="subagentStore.state.ended"
        :ended-total="subagentStore.state.endedTotal"
        :has-more-ended="subagentStore.state.hasMoreEnded"
        :page-size="subagentStore.state.pageSize"
        :loading="subagentStore.state.loading"
        :error="subagentStore.state.loadError"
        @open-run="onOpenRun"
        @retry="emit('retry')"
        @load-more="emit('load-more')"
      />
      <subagent-child-view v-else-if="activeKind === 'child' && activeRunId" :run-id="activeRunId" />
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
import { subagentStore, subagentTone } from './subagent/subagentStore';
import { buildSideTabs, replaceActiveIfHidden, siderTabs } from './subagent/siderTabs';
import type { SidePaneTab } from './subagent/subagentTypes';
import { filePanel } from './filePanel';
import { collectReviewRounds, reviewFileCount, type ReviewTurnLike } from './reviewGroups';

const props = withDefaults(
  defineProps<{
    turns?: ReviewTurnLike[];
    /** 测试 / 宿主可显式覆盖；不传按视口断点（≥768px 显示目录页签） */
    showDirectory?: boolean;
  }>(),
  { showDirectory: undefined }
);

const emit = defineEmits<{
  close: [];
  retry: [];
  'load-more': [];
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

const tabs = computed(() =>
  buildSideTabs(subagentStore.state.openedRunIds, { showDirectory: dirVisible.value, labels: labels.value })
);
const activeKey = computed(() => siderTabs.state.active);
const activeTab = computed<SidePaneTab>(() => tabs.value.find((t) => t.key === activeKey.value) ?? tabs.value[0]);
const activeKind = computed(() => activeTab.value?.kind ?? 'files');
const activeRunId = computed(() => (activeTab.value?.kind === 'child' ? activeTab.value.runId ?? '' : ''));
const isFileLike = computed(() => activeKind.value === 'files' || activeKind.value === 'review');
const fileTab = computed<'files' | 'review'>(() => (activeKind.value === 'review' ? 'review' : 'files'));
const reviewTotalCount = computed(() => reviewFileCount(collectReviewRounds(props.turns ?? [])));

function toneOf(runId: string | undefined): string {
  return subagentTone(subagentStore.findRun(runId)?.color);
}
function initialOf(label: string): string {
  return (label || '子').trim().charAt(0) || '子';
}

function onTabClick(t: SidePaneTab): void {
  if (t.kind === 'files') {
    if (!filePanel.state.open || filePanel.state.mode == null) {
      filePanel.openList();
    }
    siderTabs.show('files');
    return;
  }
  if (t.kind === 'review') {
    if (!filePanel.state.open) {
      filePanel.openReview();
    }
    siderTabs.show('review');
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

function closeTab(t: SidePaneTab): void {
  if (t.runId) {
    siderTabs.closeChild(t.runId);
  }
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
    }
  },
  { immediate: true }
);

// 激活页签不在当前页签列表里（run 被剪枝 / 目录隐藏）：回落文件
watch(
  () => tabs.value.map((t) => t.key).join('|'),
  () => {
    if (tabs.value.some((t) => t.key === siderTabs.state.active)) {
      return;
    }
    // 页签被剪枝 / 目录隐藏 / 切线程后激活键不在列表：回落文件页签
    siderTabs.show('files');
  },
  { immediate: true }
);

// 文件卡 / 确认卡 / 列表打开（openCount 递增）→ 切回文件页签；审查直达由 FilePanel reviewTick 驱动
watch(
  () => filePanel.state.openCount,
  () => {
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
</style>
