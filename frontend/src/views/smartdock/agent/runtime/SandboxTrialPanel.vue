<template>
  <div class="stp" aria-label="沙箱实时监控与试跑">
    <section class="stp-block" aria-label="实时监控">
      <header class="stp-hd">
        <h3>实时监控</h3>
        <span class="stp-note">每 5 秒刷新 · 最近采样 {{ lastSampleText }}</span>
        <el-button v-if="!hideRefresh" size="small" :loading="metricsLoading && !trialRunning" @click="refreshMetrics(true)">刷新</el-button>
      </header>
      <p v-if="metricsError" class="stp-err" role="alert">
        {{ metricsError }}<template v-if="metrics.length">（保留上次采样值）</template>
      </p>
      <div v-if="metricsLoading && !metrics.length && !metricsLoaded" class="stp-state">正在读取实时指标…</div>
      <div v-else-if="metrics.length" class="stp-metrics">
        <article v-for="m in metrics" :key="m.sandboxId" class="stp-metric">
          <div class="stp-metric-hd">
            <b>{{ m.sandboxId }}</b>
            <span v-if="m.kind" class="stp-tag">{{ m.kind === 'trial' ? '试跑' : m.kind }}</span>
          </div>
          <p v-if="m.error" class="stp-err" role="alert">{{ m.error }}</p>
          <dl class="stp-kv">
            <div>
              <dt>CPU</dt>
              <dd>
                {{ formatPercent(m.cpuUsedPercentage) }}
                <small v-if="m.cpuCount != null"> · {{ m.cpuCount }} 核</small>
              </dd>
            </div>
            <div>
              <dt>内存</dt>
              <dd>{{ formatMiB(m.memoryUsedInMiB) }} / {{ formatMiB(m.memoryTotalInMiB) }}</dd>
            </div>
            <div>
              <dt>磁盘</dt>
              <dd>
                {{ formatMiB(m.diskUsedMiB) }} / {{ formatMiB(m.diskLimitMiB) }}
                <span class="stp-tag">软上限</span>
              </dd>
            </div>
            <div>
              <dt>采样时间</dt>
              <dd>{{ formatMetricTime(m.timestamp) }}</dd>
            </div>
          </dl>
        </article>
      </div>
      <p v-else class="stp-state">
        {{ trialRunning ? '试跑沙箱正在启动，等待实时指标…' : '当前没有任务在跑，所以没有实时指标；沙箱只在助手执行脚本时临时创建，跑完自动销毁，空闲是正常的。' }}
      </p>
    </section>

    <section v-if="canTrial" class="stp-block stp-trial" aria-label="试跑">
      <header class="stp-hd">
        <h3>试跑一次</h3>
        <span class="stp-note">临时起一个小沙箱跑固定无害脚本（约 5 秒），跑完自动销毁；不改总开关、不落库、不降级。</span>
      </header>
      <div class="stp-actions">
        <el-button
          size="small"
          type="primary"
          plain
          :loading="trialRunning"
          :disabled="trialDisabled"
          @click="runTrial"
        >
          {{ trialRunning ? '试跑中…' : '试跑一次（约 5 秒）' }}
        </el-button>
        <span v-if="trialRunning" class="stp-note">正在试跑并轮询实时指标…</span>
        <span v-else-if="disabledReason" class="stp-note">{{ disabledReason }}</span>
      </div>
      <p v-if="trialError" class="stp-err" role="alert">{{ trialError }}</p>
      <div v-if="trialResult" class="stp-result" :class="`is-${trialView.tone}`" role="status">
        <b>{{ trialView.title }}</b>
        <p>{{ trialView.detail }}</p>
        <dl class="stp-kv">
          <div>
            <dt>退出码</dt>
            <dd>{{ trialExitText(trialResult) }}</dd>
          </div>
          <div>
            <dt>耗时</dt>
            <dd>{{ formatTrialDuration(trialResult.durationMs) }}</dd>
          </div>
          <div>
            <dt>峰值 CPU</dt>
            <dd>{{ formatPercent(trialResult.peakCpuPercent) }}</dd>
          </div>
          <div>
            <dt>峰值内存</dt>
            <dd>{{ formatMiB(trialResult.peakMemoryUsedInMiB) }}</dd>
          </div>
          <div>
            <dt>磁盘</dt>
            <dd>{{ formatMiB(trialResult.diskUsedMiB) }} / {{ formatMiB(trialResult.diskLimitMiB) }}</dd>
          </div>
          <div>
            <dt>销毁</dt>
            <dd>{{ trialResult.destroyed ? '已自动销毁' : '未确认销毁' }}</dd>
          </div>
        </dl>
      </div>

      <div class="stp-recent">
        <header class="stp-hd">
          <h4>最近试跑结果</h4>
          <el-button v-if="!hideRefresh" size="small" text :loading="recentLoading" @click="loadRecent">刷新</el-button>
        </header>
        <p v-if="recentError" class="stp-err" role="alert">{{ recentError }}</p>
        <p v-if="recentLoading && !recent.length && !recentError" class="stp-state">正在读取最近试跑结果…</p>
        <p v-else-if="!recent.length && !recentError" class="stp-state">
          还没有试跑记录（本进程内存里最多保留最近 5 次，重启后清空）。
        </p>
        <ul v-else-if="recent.length" class="stp-recent-list">
          <li v-for="r in recent" :key="r.trialId">
            <span class="stp-tag" :class="r.ok ? 'is-ok' : 'is-bad'">
              {{ r.ok ? '通过' : r.timedOut ? '超时' : '失败' }}
            </span>
            <span class="stp-recent-main">
              <b>{{ trialResultView(r).detail || r.message }}</b>
              <span>{{ formatStatusTime(r.startedAt) }} · {{ trialExitText(r) }} · {{ formatTrialDuration(r.durationMs) }}</span>
            </span>
          </li>
        </ul>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
/**
 * 沙箱实时监控 + 试跑一次 + 最近结果（契约 §1-A）。
 * 设置页「沙箱环境」与企业后台「运行与存储 → 运行环境」共用：
 * - 实时指标每 5 秒轮询；试跑中按 1 秒轮询 /metrics 显示 CPU / 内存 / 磁盘；页面隐藏 / 失焦暂停；
 * - 试跑只调用 POST /assistant/runtime/sandbox/trial（不改总开关、不落库、不降级），失败文案内联展示；
 * - 最近结果来自 GET .../trial/recent（本进程内存，重启后为空）。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import {
  getSandboxMetrics,
  getSandboxTrialRecent,
  runSandboxTrial,
  type SandboxTrialRunVo
} from '@/api/smartdock/assistant/runtime';
import {
  applyMetricsFailure,
  formatMetricTime,
  formatMiB,
  formatPercent,
  METRICS_POLL_INTERVAL_MS,
  parseSandboxMetrics,
  shouldPollMetrics,
  type SandboxMetricItem
} from './runtimePanel';
import {
  formatStatusTime,
  formatTrialDuration,
  resolveTrialErrorMessage,
  shouldPollTrialMetrics,
  trialExitText,
  trialResultView,
  TRIAL_POLL_INTERVAL_MS
} from './sandboxRuntime';

const props = withDefaults(
  defineProps<{
    canTrial?: boolean;
    disabledReason?: string;
    scopeEpoch?: number;
    /** 嵌入设置页时隐藏卡片内刷新按钮，由页头统一刷新（WS-07） */
    hideRefresh?: boolean;
  }>(),
  { canTrial: false, disabledReason: '', scopeEpoch: 0, hideRefresh: false }
);

const metrics = ref<SandboxMetricItem[]>([]);
const metricsLoaded = ref(false);
const metricsLoading = ref(false);
const metricsError = ref('');
const lastSampleTime = ref<string | number | null>(null);
let lastSuccessAt: number | null = null;
let metricsSeq = 0;
let alive = true;
let pollTimer: number | undefined;
let trialTimer: number | undefined;
let docHidden = typeof document !== 'undefined' ? document.hidden : false;
let windowFocused = true;

const trialRunning = ref(false);
const trialResult = ref<SandboxTrialRunVo | null>(null);
const trialError = ref('');
const recent = ref<SandboxTrialRunVo[]>([]);
const recentLoading = ref(false);
const recentError = ref('');

const trialView = computed(() => trialResultView(trialResult.value));
const trialDisabled = computed(() => trialRunning.value || !!props.disabledReason?.trim());

const lastSampleText = computed(() => {
  if (lastSampleTime.value != null) return formatMetricTime(lastSampleTime.value);
  if (lastSuccessAt != null) return formatMetricTime(lastSuccessAt);
  return '—';
});

function errorText(e: unknown, fallback: string): string {
  if (e instanceof Error && e.message?.trim()) return e.message.trim();
  if (typeof e === 'string' && e.trim()) return e.trim();
  if (e && typeof e === 'object') {
    const m = (e as { msg?: unknown; message?: unknown }).msg ?? (e as { message?: unknown }).message;
    if (typeof m === 'string' && m.trim()) return m.trim();
  }
  return fallback;
}

async function refreshMetrics(manual = false) {
  const seq = ++metricsSeq;
  metricsLoading.value = true;
  try {
    const res = await getSandboxMetrics();
    if (!alive || seq !== metricsSeq) return;
    const state = parseSandboxMetrics(res);
    if (state.error) {
      metricsError.value = state.error;
      if (state.items.length) metrics.value = state.items;
    } else {
      metrics.value = state.items;
      metricsError.value = '';
    }
    metricsLoaded.value = true;
    lastSuccessAt = Date.now();
    const rows = state.items;
    const latest = rows
      .map((r) => {
        if (r.timestamp == null) return null;
        if (typeof r.timestamp === 'number') return r.timestamp < 1e11 ? r.timestamp * 1000 : r.timestamp;
        const parsed = Date.parse(r.timestamp);
        return Number.isFinite(parsed) ? parsed : null;
      })
      .filter((v): v is number => v != null);
    lastSampleTime.value = latest.length ? Math.max(...latest) : lastSuccessAt;
  } catch (e) {
    if (!alive || seq !== metricsSeq) return;
    const failed = applyMetricsFailure(metrics.value, e);
    metrics.value = failed.items;
    metricsError.value = failed.error;
    metricsLoaded.value = true;
    if (manual) ElMessage.error(failed.error);
  } finally {
    if (alive && seq === metricsSeq) metricsLoading.value = false;
  }
}

async function loadRecent() {
  if (!props.canTrial) return;
  recentLoading.value = true;
  recentError.value = '';
  try {
    const list = await getSandboxTrialRecent();
    if (!alive) return;
    recent.value = Array.isArray(list) ? list : [];
  } catch (e) {
    if (!alive) return;
    recentError.value = errorText(e, '最近试跑结果暂时读不到');
  } finally {
    if (alive) recentLoading.value = false;
  }
}

function refresh() {
  return Promise.all([refreshMetrics(true), loadRecent()]);
}

defineExpose({ refresh });

function startTrialPolling() {
  stopTrialPolling();
  trialTimer = window.setInterval(() => {
    if (shouldPollTrialMetrics({ active: trialRunning.value, hidden: docHidden, focused: windowFocused })) {
      void refreshMetrics();
    }
  }, TRIAL_POLL_INTERVAL_MS);
}

function stopTrialPolling() {
  if (trialTimer != null) {
    window.clearInterval(trialTimer);
    trialTimer = undefined;
  }
}

async function runTrial() {
  if (!props.canTrial || trialRunning.value || trialDisabled.value) return;
  trialError.value = '';
  trialResult.value = null;
  trialRunning.value = true;
  startTrialPolling();
  try {
    const res = await runSandboxTrial();
    if (!alive) return;
    if (res && typeof res === 'object') {
      trialResult.value = res;
      const rest = recent.value.filter((r) => r.trialId !== res.trialId);
      recent.value = [res, ...rest].slice(0, 5);
      if (res.ok) ElMessage.success(res.message || '试跑通过');
      else ElMessage.warning(res.message || res.error || '试跑没通过');
    } else {
      trialError.value = '试跑结果为空，请稍后重试';
    }
  } catch (e) {
    if (alive) trialError.value = resolveTrialErrorMessage(e);
  } finally {
    if (alive) {
      trialRunning.value = false;
      stopTrialPolling();
      void refreshMetrics();
      void loadRecent();
    }
  }
}

function startMetricsPolling() {
  if (pollTimer != null) window.clearInterval(pollTimer);
  pollTimer = window.setInterval(() => {
    if (shouldPollMetrics({ hidden: docHidden, focused: windowFocused })) void refreshMetrics();
  }, METRICS_POLL_INTERVAL_MS);
}

function onVisibilityChange() {
  docHidden = document.hidden;
  if (!docHidden && shouldPollMetrics({ hidden: docHidden, focused: windowFocused })) void refreshMetrics();
}
function onBlur() {
  windowFocused = false;
}
function onFocus() {
  windowFocused = true;
  if (shouldPollMetrics({ hidden: docHidden, focused: windowFocused })) void refreshMetrics();
}

watch(
  () => props.scopeEpoch,
  () => {
    metricsSeq += 1;
    metrics.value = [];
    metricsLoaded.value = false;
    metricsError.value = '';
    lastSampleTime.value = null;
    lastSuccessAt = null;
    trialResult.value = null;
    trialError.value = '';
    recent.value = [];
    recentError.value = '';
    void Promise.all([refreshMetrics(), loadRecent()]);
  }
);

onMounted(() => {
  document.addEventListener('visibilitychange', onVisibilityChange);
  window.addEventListener('blur', onBlur);
  window.addEventListener('focus', onFocus);
  void refreshMetrics();
  void loadRecent();
  startMetricsPolling();
});

onBeforeUnmount(() => {
  alive = false;
  if (pollTimer != null) window.clearInterval(pollTimer);
  stopTrialPolling();
  document.removeEventListener('visibilitychange', onVisibilityChange);
  window.removeEventListener('blur', onBlur);
  window.removeEventListener('focus', onFocus);
});
</script>

<style scoped lang="scss">
.stp {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
  padding: 10px 0 12px;
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
}
.stp-block {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}
.stp-block + .stp-block {
  padding-top: 12px;
  border-top: 1px solid var(--app-rule);
}
.stp-hd {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;

  h3,
  h4 {
    margin: 0;
    font-weight: 600;
    color: var(--app-text);
  }
  h3 {
    font-size: var(--dcs-font-lg);
  }
  h4 {
    font-size: var(--dcs-font-base);
  }
  .el-button {
    margin-left: auto;
  }
}
.stp-note {
  min-width: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.stp-state {
  margin: 0;
  padding: 10px;
  border: 1px solid var(--app-rule);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.stp-err {
  margin: 0;
  color: var(--el-color-danger);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.stp-metrics {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 10px;
}
.stp-metric {
  min-width: 0;
  padding: 10px;
  border: 1px solid var(--app-rule);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
}
.stp-metric-hd {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-width: 0;
  margin-bottom: 6px;

  b {
    font-weight: 600;
    color: var(--app-text);
    overflow-wrap: anywhere;
  }
}
.stp-kv {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin: 0;

  div {
    display: flex;
    gap: 8px;
    justify-content: space-between;
    min-width: 0;
    font-size: var(--dcs-font-xs);
  }
  dt {
    flex: none;
    color: var(--app-muted);
  }
  dd {
    margin: 0;
    min-width: 0;
    color: var(--app-text);
    text-align: right;
    overflow-wrap: anywhere;
  }
  small {
    color: var(--app-muted);
    font-size: var(--dcs-font-xs);
  }
}
.stp-tag {
  display: inline-flex;
  align-items: center;
  padding: 1px 6px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-sm);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  white-space: nowrap;

  &.is-ok {
    border-color: var(--el-color-success);
    color: var(--el-color-success);
  }
  &.is-bad {
    border-color: var(--el-color-danger);
    color: var(--el-color-danger);
  }
}
.stp-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.stp-result {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  padding: 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);

  b {
    font-weight: 600;
    color: var(--app-text);
  }
  p {
    margin: 0;
    color: var(--app-muted);
    font-size: var(--dcs-font-xs);
    overflow-wrap: anywhere;
  }
  &.is-ok {
    border-color: var(--el-color-success);
  }
  &.is-bad {
    border-color: var(--el-color-danger);
  }
}
.stp-recent {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}
.stp-recent-list {
  display: flex;
  flex-direction: column;
  gap: 0;
  margin: 0;
  padding: 0;
  list-style: none;

  li {
    display: flex;
    align-items: flex-start;
    gap: 8px;
    min-width: 0;
    padding: 8px 0;
    border-top: 1px solid var(--app-rule);
  }
}
.stp-recent-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;

  b {
    font-weight: 500;
    color: var(--app-text);
    font-size: var(--dcs-font-xs);
    overflow-wrap: anywhere;
  }
  span {
    color: var(--app-muted);
    font-size: var(--dcs-font-xs);
    overflow-wrap: anywhere;
  }
}
@media (max-width: 640px) {
  .stp-metrics {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
