<template>
  <div
    class="sr"
    :class="['tone-' + tone, { clickable }]"
    :role="clickable ? 'button' : undefined"
    :tabindex="clickable ? 0 : undefined"
    :data-run-id="runId || undefined"
    :data-status-dot="dotKind"
    :title="fullTitle"
    @click="onActivate"
    @keydown.enter.prevent="onActivate"
    @keydown.space.prevent="onActivate"
  >
    <span class="sr-av">
      <span class="sr-av-t" aria-hidden="true">{{ initial }}</span>
      <span class="sr-dot" :class="'is-' + dotKind" role="img" :aria-label="ariaStatus">
        <IconSpan v-if="dotSymbol" :name="dotSymbol" :size="8" />
      </span>
    </span>
    <span class="sr-name">{{ displayName }}</span>
    <span class="sr-sum">{{ summary }}</span>
    <span v-if="elapsedText" class="sr-elapsed">{{ elapsedText }}</span>
    <span v-if="statusText" class="sr-status">{{ statusText }}</span>
  </div>
</template>

<script setup lang="ts">
/**
 * 主对话里 `dispatch_subagent` 工具步骤的单行摘要（WP-E）。
 *
 * - 永不展开、无展开箭头、无 aria-expanded；整行 role=button / tabindex=0 可点；
 * - run 从 subagentStore 按 runId 取最新；取不到回退步骤 args（name/task）静态展示，不编造运行数据；
 * - 运行耗时用独立秒级时钟，父 sending 停止后仍每秒刷新。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import IconSpan from '../IconSpan.vue';
import {
  formatElapsed,
  isActiveStatus,
  runElapsedMs,
  runSummaryText,
  statusDotKind,
  statusLabel,
  subagentStore,
  subagentTone
} from './subagentStore';
import type { SubagentDispatchResult } from './subagentTypes';

const props = defineProps<{
  runId?: string;
  name?: string;
  task?: string;
  result?: SubagentDispatchResult | null;
  stepStatus?: string;
}>();

const emit = defineEmits<{ 'open-subagent': [runId: string] }>();

const run = computed(() => (props.runId ? subagentStore.findRun(props.runId) : undefined));
const now = ref(Date.now());
let timer: ReturnType<typeof setInterval> | null = null;

function syncTimer() {
  const active = !!run.value && isActiveStatus(run.value.status);
  if (active) {
    if (!timer) {
      now.value = Date.now();
      timer = setInterval(() => {
        now.value = Date.now();
      }, 1000);
    }
  } else if (timer) {
    clearInterval(timer);
    timer = null;
  }
}

const displayName = computed(() => {
  if (run.value?.name) return run.value.name;
  const n = (props.name || props.result?.name || '').trim();
  return n || '子智能体';
});
const initial = computed(() => displayName.value.trim().charAt(0) || '子');
const tone = computed(() => subagentTone(run.value?.color));
const clickable = computed(() => !!props.runId);

const summary = computed(() => {
  if (run.value) {
    // Q9-08：有 run 时用最新子步骤（latestAction）或结果/任务；空摘要不再回退状态词（否则「运行中」重复两遍）
    return runSummaryText(run.value);
  }
  const task = (props.task || '').replace(/\s+/g, ' ').trim();
  if (task) return task;
  const res = props.result;
  const text = (res?.resultSummary || res?.message || '').replace(/\s+/g, ' ').trim();
  return text || '详情不可用';
});

const dotKind = computed(() => {
  if (run.value) {
    return statusDotKind(run.value.status);
  }
  if (props.stepStatus === 'run') return 'run';
  const s = props.result?.status;
  if (s === 'STARTED') return 'run';
  if (s === 'REJECTED' || s === 'ERROR') return 'fail';
  if (s === 'DONE') return 'done';
  return 'off';
});

/** Q9-23：图标区用不同符号区分结局（完成✓ / 已取消□ / 已丢失⚠），不只靠圆点颜色 */
const dotSymbol = computed(() => {
  if (run.value) {
    switch (run.value.status) {
      case 'completed':
        return 'check';
      case 'cancelled':
        return 'square';
      case 'lost':
        return 'warn';
      default:
        return '';
    }
  }
  const s = props.result?.status;
  if (s === 'DONE') return 'check';
  if (props.stepStatus === 'stopped' || props.stepStatus === 'denied') return 'square';
  return '';
});

const ariaStatus = computed(() => {
  if (run.value) return statusLabel(run.value.status);
  if (props.stepStatus === 'run') return '运行中';
  if (props.stepStatus === 'stopped') return '已取消';
  if (props.stepStatus === 'denied') return '已拒绝';
  const s = props.result?.status;
  if (s === 'STARTED') return '运行中';
  if (s === 'REJECTED') return '已拒绝';
  if (s === 'ERROR') return '失败';
  if (s === 'DONE') return '已完成';
  return '详情不可用';
});

const statusText = computed(() => {
  // Q9-23：完成态绿勾已经说明结果，不再在勾旁重复写「已完成」
  if (run.value) {
    return run.value.status === 'completed' ? '' : statusLabel(run.value.status);
  }
  if (props.stepStatus === 'run') return '运行中';
  if (props.stepStatus === 'stopped') return '已取消';
  if (props.stepStatus === 'denied') return '已拒绝';
  const s = props.result?.status;
  if (s === 'STARTED') return '运行中';
  if (s === 'REJECTED') return '已拒绝';
  if (s === 'ERROR') return '失败';
  if (s === 'DONE') return '';
  return '详情不可用';
});

const elapsedText = computed(() => {
  if (!run.value) {
    return '';
  }
  return formatElapsed(runElapsedMs(run.value, now.value));
});

const fullTitle = computed(() => `${displayName.value} · ${ariaStatus.value}${summary.value ? ' · ' + summary.value : ''}`);

function onActivate() {
  if (props.runId) {
    emit('open-subagent', props.runId);
  }
}

watch(run, syncTimer, { immediate: true });
onMounted(syncTimer);
onBeforeUnmount(() => {
  if (timer) {
    clearInterval(timer);
    timer = null;
  }
});
</script>

<style lang="scss" scoped>
.sr {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-width: 0;
  padding: 5px 8px;
  border-radius: var(--dcs-radius-md);
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
  line-height: 20px;
}
.sr.clickable {
  cursor: pointer;
}
.sr.clickable:hover,
.sr.clickable:focus-visible {
  background: var(--dcs-bg-fill-light);
  outline: none;
}
.sr-av {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 24px;
  height: 24px;
  border-radius: var(--dcs-radius-md);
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
.sr-av-t {
  line-height: 1;
}
.sr-dot {
  position: absolute;
  right: -2px;
  bottom: -2px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 10px;
  height: 10px;
  border: 2px solid var(--dcs-bg-card);
  border-radius: 999px;
  background: var(--dcs-text-placeholder);
  color: var(--dcs-bg-card);
}
.sr-dot.is-run {
  background: var(--el-color-primary);
}
.sr-dot.is-done {
  background: var(--el-color-success);
}
.sr-dot.is-fail {
  background: var(--el-color-danger);
}
.sr-dot.is-wait,
.sr-dot.is-off {
  background: var(--dcs-text-placeholder);
}
.sr-name {
  flex: none;
  max-width: 9rem;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--dcs-font-lg);
  font-weight: 600;
}
.sr-sum {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--dcs-text-secondary);
}
.sr-elapsed,
.sr-status {
  flex: none;
  white-space: nowrap;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  font-variant-numeric: tabular-nums;
}
</style>
