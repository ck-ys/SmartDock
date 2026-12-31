<template>
  <div class="sd" :class="{ 'is-state-only': !hasAny }" data-testid="subagent-directory">
    <div v-if="error" class="sd-error" role="alert">
      <span class="sd-error-t">无法加载子智能体目录</span>
      <button type="button" class="sd-retry" @click="emit('retry')">重试</button>
    </div>

    <!-- 加载中且没有错误条就画加载块，目录里已有旧列表时也一样：错误条上的「重试」点下去要让人看见在重新读取（轮询刷新不置 loading，平时不会闪） -->
    <div v-if="loading && !error" class="sd-state" role="status" data-state="loading">正在加载子智能体目录…</div>
    <div v-else-if="!hasAny && !error" class="sd-state sd-empty" data-state="empty">
      <b>还没有子智能体</b>
      <span>主助手派出的子智能体会出现在这里；运行中与已结束分开看。</span>
    </div>

    <template v-else-if="hasAny">
      <section v-if="activeRuns.length" class="sd-sec">
        <h3 class="sd-sec-hd">正在运行<span class="sd-sec-n"> · {{ activeRuns.length }}</span></h3>
        <ul class="sd-list">
          <li v-for="run in activeRuns" :key="run.runId">
            <button type="button" class="sd-row" :data-run-id="run.runId" @click="openRun(run)">
              <span class="sd-av" :class="'tone-' + subagentTone(run.color)" aria-hidden="true">
                <span class="sd-av-t">{{ initialOf(run) }}</span>
                <span class="sd-dot" :class="'is-' + statusDotKind(run.status)"></span>
              </span>
              <span class="sd-main">
                <span class="sd-line">
                  <span class="sd-name">{{ run.name || '子智能体' }}</span>
                  <span class="sd-status">
                    <span class="sd-status-dot" :class="'is-' + statusDotKind(run.status)" aria-hidden="true"></span>
                    {{ statusLabel(run.status) }}
                  </span>
                  <span v-if="elapsedOf(run)" class="sd-elapsed">{{ elapsedOf(run) }}</span>
                </span>
                <span class="sd-task" :title="run.taskText">{{ run.taskText || '（未填写任务）' }}</span>
                <span v-if="secondaryOf(run)" class="sd-action" :title="secondaryOf(run)">{{ secondaryOf(run) }}</span>
              </span>
            </button>
          </li>
        </ul>
      </section>

      <section v-if="visibleEnded.length" class="sd-sec">
        <h3 class="sd-sec-hd">已结束<span class="sd-sec-n"> · {{ endedTotalText }}</span></h3>
        <ul class="sd-list">
          <li v-for="run in visibleEnded" :key="run.runId">
            <button type="button" class="sd-row" :data-run-id="run.runId" @click="openRun(run)">
              <span class="sd-av" :class="'tone-' + subagentTone(run.color)" aria-hidden="true">
                <span class="sd-av-t">{{ initialOf(run) }}</span>
                <span class="sd-dot" :class="'is-' + statusDotKind(run.status)"></span>
              </span>
              <span class="sd-main">
                <span class="sd-line">
                  <span class="sd-name">{{ run.name || '子智能体' }}</span>
                  <span class="sd-status">
                    <span class="sd-status-dot" :class="'is-' + statusDotKind(run.status)" aria-hidden="true"></span>
                    {{ statusLabel(run.status) }}
                  </span>
                  <span v-if="elapsedOf(run)" class="sd-elapsed">{{ elapsedOf(run) }}</span>
                </span>
                <span class="sd-task" :title="run.taskText">{{ run.taskText || '（未填写任务）' }}</span>
                <span v-if="secondaryOf(run)" class="sd-action" :title="secondaryOf(run)">{{ secondaryOf(run) }}</span>
              </span>
            </button>
          </li>
        </ul>
        <button v-if="showMore" type="button" class="sd-more" :disabled="moreBusy || loading" @click="loadMore">再显示 {{ pageStep }} 个</button>
      </section>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * 子智能体目录页签（WP-E）：只读列表，不含输入框 / 停止 / 确认。
 * - 分组：正在运行（running/waiting/blocked）与已结束（completed/failed/cancelled/lost）；
 * - 已结束每页 20，底部「再显示 20 个」按页追加（emit load-more 给宿主拉下一页）；
 * - 点击整行 emit open-run → 宿主打开 / 切到该 run 的只读子会话页签；
 * - 加载 / 失败（可重试）/ 空态三种状态。
 */
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import {
  formatElapsed,
  groupDirectory,
  isActiveStatus,
  runElapsedMs,
  runSummaryText,
  statusDotKind,
  statusLabel,
  subagentTone
} from './subagentStore';
import type { RunVo } from './subagentTypes';
import { siderTabs } from './siderTabs';

const props = withDefaults(
  defineProps<{
    running?: RunVo[];
    ended?: RunVo[];
    endedTotal?: number;
    hasMoreEnded?: boolean;
    pageSize?: number;
    loading?: boolean;
    error?: string;
    /** 专家团（第三期 W4）：只显示该次开团记录（teamRunId）的成员；缺省读 siderTabs.state.teamFilter */
    teamRunId?: string | null;
  }>(),
  { running: () => [], ended: () => [], endedTotal: 0, hasMoreEnded: false, pageSize: 20, loading: false, error: '', teamRunId: undefined }
);

const emit = defineEmits<{
  'open-run': [runId: string];
  retry: [];
  /** 宿主拉下一页；请求结束（成功 / 失败 / 被忽略）时调用 done 放开「再显示」按钮 */
  'load-more': [done: () => void];
}>();

const pageStep = computed(() => (Number.isFinite(props.pageSize) && props.pageSize > 0 ? props.pageSize : 20));
const visibleCount = ref(pageStep.value);
const moreBusy = ref(false);
const now = ref(Date.now());
let timer: ReturnType<typeof setInterval> | null = null;

/** 专家团过滤：本次开团记录的成员（teamRunId 逐字对齐）；空 = 不过滤（旧行为不变） */
const teamFilter = computed(() => {
  const direct = props.teamRunId;
  const raw = direct !== undefined ? direct : siderTabs.state.teamFilter;
  return raw ? String(raw) : '';
});
function byTeam(runs: RunVo[]): RunVo[] {
  const f = teamFilter.value;
  if (!f) return runs;
  return runs.filter((r) => !!r && String(r.teamRunId ?? '') === f);
}

const grouped = computed(() => groupDirectory([...byTeam(props.running ?? []), ...byTeam(props.ended ?? [])]));
const activeRuns = computed(() => grouped.value.running);
const endedRuns = computed(() => grouped.value.ended);
const visibleEnded = computed(() => endedRuns.value.slice(0, visibleCount.value));
const totalEnded = computed(() => Math.max(props.endedTotal ?? 0, endedRuns.value.length));
const endedTotalText = computed(() => totalEnded.value);
const hasMoreLocal = computed(() => endedRuns.value.length > visibleCount.value);
const showMore = computed(() => {
  if (hasMoreLocal.value) return true;
  if (teamFilter.value) return !!props.hasMoreEnded;
  return !!props.hasMoreEnded || totalEnded.value > endedRuns.value.length;
});
const hasAny = computed(() => activeRuns.value.length > 0 || endedRuns.value.length > 0);

function initialOf(run: RunVo): string {
  const name = (run.name || '子').trim();
  return name.charAt(0) || '子';
}

function secondaryOf(run: RunVo): string {
  if (isActiveStatus(run.status)) {
    return (run.latestAction || '').replace(/\s+/g, ' ').trim();
  }
  return runSummaryText(run);
}

function elapsedOf(run: RunVo): string {
  const ms = runElapsedMs(run, now.value);
  if (!isActiveStatus(run.status) && ms <= 0) {
    return '';
  }
  return formatElapsed(ms);
}

function openRun(run: RunVo): void {
  if (run.runId) {
    emit('open-run', run.runId);
  }
}

let moreToken = 0;
function loadMore(): void {
  if (props.loading || moreBusy.value) {
    return;
  }
  moreBusy.value = true;
  const token = ++moreToken;
  visibleCount.value += pageStep.value;
  // 忙碌标记由宿主在这次请求结束时（成功 / 失败 / 被忽略）回调放开，不靠监听属性变化去猜：
  // 目录轮询每秒换一份新数组会把标记误清掉（请求还在飞就能再点），连续两次同样的报错又不会触发任何变化（按钮永久灰死）
  emit('load-more', () => {
    if (token === moreToken) {
      moreBusy.value = false;
    }
  });
}

const hasActive = computed(() => activeRuns.value.length > 0);
watch(
  hasActive,
  (active) => {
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
  },
  { immediate: true }
);
watch(
  () => endedRuns.value.length === 0 || props.loading,
  (emptyOrLoading) => {
    if (emptyOrLoading) {
      visibleCount.value = pageStep.value;
    }
  }
);
watch(teamFilter, () => {
  visibleCount.value = pageStep.value;
  // 切换过滤 = 换了一份列表：忙碌标记先复位；切换前那次请求迟到的回调作废（令牌已变），不许放开新请求的标记
  moreToken += 1;
  moreBusy.value = false;
});
watch(pageStep, (step) => {
  if (visibleCount.value < step) {
    visibleCount.value = step;
  }
});
onBeforeUnmount(() => {
  if (timer) {
    clearInterval(timer);
    timer = null;
  }
});
</script>

<style lang="scss" scoped>
.sd {
  display: flex;
  flex-direction: column;
  gap: 12px;
  height: 100%;
  min-height: 0;
  overflow: auto;
  padding: 12px;
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-base);
  line-height: 20px;
}
.sd-error {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 10px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-md);
  background: var(--dcs-color-danger-light-9);
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-sm);
}
.sd-retry {
  flex: none;
  height: 26px;
  padding: 0 10px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-sm);
  background: var(--dcs-bg-card);
  color: var(--dcs-text-primary);
  font: inherit;
  font-size: var(--dcs-font-sm);
  cursor: pointer;
}
.sd-retry:hover {
  border-color: var(--dcs-color-primary);
  color: var(--dcs-color-primary);
}
.sd-state {
  display: flex;
  flex: 1 1 auto;
  flex-direction: column;
  gap: 4px;
  align-items: center;
  justify-content: center;
  padding: 28px 12px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
  text-align: center;
}
.sd-empty b {
  color: var(--dcs-text-primary);
  font-size: var(--dcs-font-lg);
  font-weight: 600;
}
.sd-empty span {
  text-wrap: balance;
}
.sd.is-state-only .sd-error {
  margin-top: auto;
  margin-bottom: auto;
}
.sd-sec {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.sd-sec-hd {
  display: flex;
  align-items: center;
  gap: 4px;
  margin: 0;
  padding: 2px 2px 4px;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
  font-weight: 600;
}
.sd-sec-n {
  font-weight: 400;
  font-variant-numeric: tabular-nums;
}
.sd-list {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.sd-row {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  width: 100%;
  min-width: 0;
  padding: 7px 8px;
  border: 1px solid transparent;
  border-radius: var(--dcs-radius-md);
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
}
.sd-row:hover,
.sd-row:focus-visible {
  border-color: var(--dcs-border-color-light);
  background: var(--dcs-bg-fill-light);
  outline: none;
}
.sd-av {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 26px;
  height: 26px;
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
.sd-av-t {
  line-height: 1;
}
.sd-dot {
  position: absolute;
  right: -2px;
  bottom: -2px;
  width: 9px;
  height: 9px;
  border: 2px solid var(--dcs-bg-card);
  border-radius: 999px;
  background: var(--dcs-text-placeholder);
}
.sd-dot.is-run,
.sd-status-dot.is-run {
  background: var(--el-color-primary);
}
.sd-dot.is-done,
.sd-status-dot.is-done {
  background: var(--el-color-success);
}
.sd-dot.is-fail,
.sd-status-dot.is-fail {
  background: var(--el-color-danger);
}
.sd-dot.is-wait,
.sd-status-dot.is-wait,
.sd-dot.is-off,
.sd-status-dot.is-off {
  background: var(--dcs-text-placeholder);
}
.sd-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  flex: 1 1 auto;
  min-width: 0;
}
.sd-line {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.sd-name {
  flex: 0 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--dcs-font-lg);
  font-weight: 600;
}
.sd-status {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex: none;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  white-space: nowrap;
}
.sd-status-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: var(--dcs-text-placeholder);
}
.sd-elapsed {
  flex: none;
  margin-left: auto;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.sd-task,
.sd-action {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
}
.sd-action {
  color: var(--dcs-text-placeholder);
}
.sd-more {
  align-self: center;
  margin-top: 4px;
  height: 28px;
  padding: 0 12px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-sm);
  background: var(--dcs-bg-card);
  color: var(--dcs-text-primary);
  font: inherit;
  font-size: var(--dcs-font-sm);
  cursor: pointer;
}
.sd-more:hover {
  border-color: var(--dcs-color-primary);
  color: var(--dcs-color-primary);
}
.sd-more:disabled {
  opacity: 0.55;
  cursor: default;
}
</style>
