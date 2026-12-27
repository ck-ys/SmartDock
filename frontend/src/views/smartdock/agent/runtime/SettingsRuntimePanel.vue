<template>
  <div class="rt-panel" aria-label="环境与运行">
    <div v-if="access === 'hidden'" class="rt-unavailable" role="status">
      <IconSpan name="lock" :size="14" /> 沙箱不可用 · 由管理员管理
    </div>
    <template v-else>
      <div class="rt-top">
        <div class="rt-badges">
          <span class="rt-badge"><IconSpan name="timer" :size="13" /> 平台级</span>
          <span v-if="readOnly" class="rt-badge rt-badge-muted">只读</span>
          <span v-if="poolReadonly" class="rt-note">当前部署形态只读查看状态与实时指标；与平台使用同一沙箱池口径。</span>
        </div>
        <div class="rt-links">
          <el-button size="small" :loading="refreshingAll" @click="refreshAll">刷新</el-button>
          <el-button size="small" text @click="goBackend">高级配置 ↗</el-button>
          <el-button size="small" text @click="goLogs">运行日志 ↗</el-button>
        </div>
      </div>

      <p v-if="degradedActive" class="rt-degraded" role="status">
        环境面板已降级为只读（能力抽取超过 2 天）：仍可查看状态与实时指标；修改与检测请前往企业后台。
      </p>

      <!-- 状态与检测（嵌入企业后台「运行与存储」时已有同款检测卡，传 hide-status 只留资源参数与实时监控） -->
      <section v-if="!props.hideStatus" class="rt-card" aria-label="运行环境状态">
        <header class="rt-card-hd">
          <h2>运行环境（沙箱）</h2>
          <span v-if="runtime" class="rt-status" :class="runtime.ready ? 'is-ok' : 'is-warn'">
            {{ runtime.ready ? '可用' : '未就绪' }}
          </span>
          <span v-else-if="runtimeLoading" class="rt-status">读取中</span>
          <span class="rt-spacer" />
          <span class="rt-note">最近检测：{{ lastCheckText }}</span>
        </header>

        <div v-if="runtimeLoading && !runtime" class="rt-state">正在读取运行环境状态…</div>
        <div v-else-if="runtimeError && !runtime" class="rt-state rt-error" role="alert">
          <b>运行环境状态没读出来</b>
          <p>{{ runtimeError }}</p>
          <el-button size="small" @click="loadRuntime">重试</el-button>
        </div>
        <template v-else-if="runtime">
          <p class="rt-meta">
            <span>总开关：{{ runtime.enabled ? '已开启' : '已关闭' }}</span>
            <span>状态：{{ runtime.statusText || runtime.status || (runtime.ready ? '可用' : '未就绪') }}</span>
          </p>
          <p v-if="runtime.hint" class="rt-hint">{{ runtime.hint }}</p>
          <div class="rt-actions">
            <template v-if="!readOnly && !degradedActive">
              <el-switch
                :model-value="runtime.enabled"
                :loading="switching"
                aria-label="沙箱总开关"
                @change="onToggle"
              />
              <span class="rt-state-tx">{{ runtime.enabled ? '已开启' : '已关闭' }}</span>
              <el-button size="small" :loading="checking" @click="onRecheck">重新检测</el-button>
            </template>
            <span v-else class="rt-state-tx">只读：总开关与检测由平台管理员操作</span>
          </div>
          <p v-if="runtimeError" class="rt-error-line" role="alert">{{ runtimeError }}</p>

          <div v-if="columns.length" class="rt-cols">
            <div v-for="col in columns" :key="col.key" class="rt-col">
              <div class="rt-col-hd">
                <b>{{ col.title }}</b>
                <span v-if="col.badge" class="rt-badge rt-badge-muted">{{ col.badge }}</span>
              </div>
              <p v-if="col.note" class="rt-col-note">{{ col.note }}</p>
              <ul class="rt-rows">
                <li v-for="row in col.rows" :key="row.key" class="rt-row" :class="`is-${row.state || 'plain'}`">
                  <span class="rt-glyph" aria-hidden="true">{{ glyphOf(row.state) }}</span>
                  <span class="rt-row-main">
                    <b>{{ row.label }}</b>
                    <span>{{ row.value }}</span>
                  </span>
                </li>
              </ul>
            </div>
          </div>
          <p v-else class="rt-state">
            {{ runtime.enabled ? '暂无检测明细' : '运行环境未开启，最近一次检测结果会在开启后显示' }}
          </p>

          <div v-if="runtime.missing && runtime.missing.count > 0" class="rt-missing">
            <div class="rt-col-hd">
              <b>缺件清单（{{ runtime.missing.count }}）</b>
            </div>
            <p v-if="runtime.missing.note" class="rt-col-note">{{ runtime.missing.note }}</p>
            <ul class="rt-rows">
              <li v-for="row in runtime.missing.missing" :key="row.key" class="rt-row is-fail">
                <span class="rt-glyph" aria-hidden="true">✗</span>
                <span class="rt-row-main">
                  <b>{{ row.label }}</b>
                  <span>{{ row.value }}</span>
                </span>
              </li>
            </ul>
            <p v-if="runtime.missing.readyTools.length" class="rt-col-note">
              已经能用：{{ runtime.missing.readyTools.join('、') }}
            </p>
            <pre v-if="runtime.missing.command" class="rt-cmd">{{ runtime.missing.command }}</pre>
            <p v-if="runtime.missing.commandNote" class="rt-col-note">{{ runtime.missing.commandNote }}</p>
          </div>
          <p v-else class="rt-empty-note">当前没有缺件。</p>
        </template>
      </section>

      <!-- 资源参数 -->
      <section class="rt-card" aria-label="资源参数">
        <header class="rt-card-hd">
          <h2>资源参数</h2>
          <span class="rt-spacer" />
          <span class="rt-note">只对新建沙箱生效；运行中的沙箱保持启动时配置</span>
        </header>

        <div v-if="configLoading && !configLoaded" class="rt-state">正在读取资源参数…</div>
        <div v-else-if="configError && !configLoaded" class="rt-state rt-error" role="alert">
          <b>资源参数没读出来</b>
          <p>{{ configError }}</p>
          <el-button size="small" @click="loadConfig">重试</el-button>
        </div>
        <template v-else>
          <div class="rt-form">
            <label class="rt-field">
              <span>CPU（核）</span>
              <el-input-number
                v-model="form.cpu"
                :min="1"
                :max="64"
                :step="1"
                :precision="0"
                :disabled="readOnly || degradedActive || savingConfig"
                aria-label="CPU 核数"
              />
            </label>
            <label class="rt-field">
              <span>内存（MiB）</span>
              <el-input-number
                v-model="form.memoryMiB"
                :min="128"
                :max="65536"
                :step="128"
                :disabled="readOnly || degradedActive || savingConfig"
                aria-label="内存上限 MiB"
              />
            </label>
            <label class="rt-field">
              <span>磁盘上限（MiB）</span>
              <el-input-number
                v-model="form.diskWatchdogMiB"
                :min="128"
                :max="1048576"
                :step="128"
                :disabled="readOnly || degradedActive || savingConfig"
                aria-label="磁盘上限 MiB"
              />
              <small class="rt-field-note">以上是软上限：容器环境可能另有更严的限制。</small>
            </label>
          </div>
          <p v-if="configErrors.length" class="rt-error-line" role="alert">{{ configErrors.join('；') }}</p>
          <p v-if="configError && configLoaded" class="rt-error-line" role="alert">{{ configError }}</p>
          <div class="rt-actions">
            <el-button
              v-if="!readOnly && !degradedActive"
              size="small"
              type="primary"
              plain
              :loading="savingConfig"
              @click="onSaveConfig"
            >
              保存参数
            </el-button>
            <span v-else class="rt-state-tx">只读：参数由平台管理员修改</span>
            <span v-if="!readOnly && !degradedActive" class="rt-state-tx">只对新建沙箱生效</span>
          </div>
        </template>
      </section>

      <!-- 实时监控 -->
      <section class="rt-card" aria-label="实时监控">
        <header class="rt-card-hd">
          <h2>实时监控</h2>
          <span class="rt-spacer" />
          <span class="rt-note">每 5 秒刷新 · 最近采样 {{ lastSampleText }}</span>
        </header>
        <p class="rt-note">
          数据来源：沙箱运行监控；磁盘用量取自工作区采样，上限取上面配置的磁盘上限。
        </p>
        <p v-if="metricsError" class="rt-error-line" role="alert">
          {{ metricsError }}<template v-if="metrics.length">（保留上次采样值）</template>
        </p>

        <div v-if="metricsLoading && !metrics.length && !metricsLoaded" class="rt-state">正在读取实时指标…</div>
        <div v-else-if="!metrics.length && metricsError && metricsLoaded" class="rt-state rt-error" role="alert">
          <b>实时指标没读出来</b>
          <p>{{ metricsError }}</p>
          <el-button size="small" @click="refreshMetrics(true)">重试</el-button>
        </div>
        <div v-else-if="!metrics.length && metricsLoaded" class="rt-state">无运行沙箱</div>
        <div v-else-if="metrics.length" class="rt-metrics">
          <article v-for="m in metrics" :key="m.sandboxId" class="rt-metric">
            <h3>{{ m.sandboxId }}</h3>
            <p v-if="m.error" class="rt-error-line" role="alert">{{ m.error }}</p>
            <dl class="rt-kv">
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
                  {{ formatMiB(m.diskUsedMiB) }} / {{ formatMiB(diskLimitOf(m)) }}
                  <span class="rt-soft">软上限</span>
                </dd>
              </div>
              <div v-if="m.diskSource">
                <dt>磁盘来源</dt>
                <dd>{{ diskSourceText(m.diskSource) }}</dd>
              </div>
              <div>
                <dt>采样时间</dt>
                <dd>{{ formatMetricTime(m.timestamp) }}</dd>
              </div>
            </dl>
          </article>
        </div>
        <p v-else class="rt-state">正在等待首次采样…</p>

        <div class="rt-links rt-links-foot">
          <span class="rt-note">高级配置、原始报错与日志在企业后台维护（后台旧页保留）。</span>
          <el-button size="small" text @click="goBackend">去企业后台管理 ↗</el-button>
        </div>
      </section>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * Q17 设置壳「环境与运行」面板（嵌入 /agent/settings?s=runtime）。
 * - 固定后端契约：GET/POST /assistant/runtime/sandbox/config、GET /assistant/runtime/sandbox/metrics；
 *   开关/检测复用现有 /assistant/admin/runtime 接口。
 * - 角色×部署形态：平台超管 / Org 平台管理员可改；Solo / Shared owner 只读；租户管理员与成员不显示。
 * - 前端隐藏不是权限，后端校验为准；degraded 功能开关/降级态时只读。
 * - 实时指标每 5 秒轮询，页面隐藏/失焦暂停；失败保留上次值并显示错误。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import { useUserStore } from '@/store/modules/user';
import { useDeploymentStore } from '@/store/modules/deployment';
import {
  checkRuntime,
  getRuntime,
  getSandboxConfig,
  getSandboxMetrics,
  saveSandboxConfig,
  toggleRuntime,
  type RuntimeVo,
  type SandboxConfigVo
} from '@/api/smartdock/assistant/runtime';
import { resolveRuntimeAccess, type RuntimeAccess } from '../settingsScope';
import {
  currentScopeEpoch,
  getActiveScope,
  isScopeEpochCurrent,
  registerInflight,
  type ScopeKey
} from '@/utils/scopeContext';
import {
  applyMetricsFailure,
  DEFAULT_SANDBOX_CONFIG,
  diskSourceText,
  formatMetricTime,
  formatMiB,
  formatPercent,
  METRICS_POLL_INTERVAL_MS,
  normalizeSandboxConfig,
  parseSandboxMetrics,
  resolveRuntimeDegraded,
  RUNTIME_BACKEND_PATH,
  RUNTIME_LOG_PATH,
  shouldPollMetrics,
  validateSandboxConfig,
  type SandboxConfig,
  type SandboxMetricItem
} from './runtimePanel';

const props = withDefaults(
  defineProps<{
    degraded?: boolean;
    scope?: ScopeKey;
    scopeEpoch?: number;
    hideStatus?: boolean;
  }>(),
  { degraded: undefined, scope: undefined, scopeEpoch: 0, hideStatus: false }
);

const router = useRouter();
const userStore = useUserStore();
const deployStore = useDeploymentStore();

const mode = computed(() => deployStore.mode);
const isOwner = computed(() => deployStore.vo?.owner === true);
const actor = computed(() => ({
  userId: userStore.userId,
  roles: userStore.roles,
  permissions: userStore.permissions,
  isOwner: isOwner.value,
  mode: mode.value
}));
const access = computed<RuntimeAccess>(() => resolveRuntimeAccess(actor.value));
const degradedActive = computed(() =>
  resolveRuntimeDegraded(props.degraded, import.meta.env.VITE_RUNTIME_PANEL_DEGRADED)
);
const readOnly = computed(() => access.value !== 'edit' || degradedActive.value);
const poolReadonly = computed(
  () => (mode.value === 'solo' || mode.value === 'shared') && isOwner.value && access.value === 'readonly'
);

const runtime = ref<RuntimeVo | null>(null);
const runtimeLoading = ref(false);
const runtimeError = ref('');
const switching = ref(false);
const checking = ref(false);

const config = ref<SandboxConfig>({ ...DEFAULT_SANDBOX_CONFIG });
const form = reactive<SandboxConfig>({ ...DEFAULT_SANDBOX_CONFIG });
const configLoaded = ref(false);
const configLoading = ref(false);
const configError = ref('');
const configErrors = ref<string[]>([]);
const savingConfig = ref(false);
const refreshingAll = ref(false);

const metrics = ref<SandboxMetricItem[]>([]);
const metricsLoaded = ref(false);
const metricsLoading = ref(false);
const metricsError = ref('');
const lastSampleTime = ref<string | number | null>(null);
let lastSuccessAt: number | null = null;

let pollTimer: number | undefined;
let docHidden = typeof document !== 'undefined' ? document.hidden : false;
let windowFocused = true;
let metricsSeq = 0;
let alive = true;
let initPromise: Promise<void> | null = null;

function activeScope(): ScopeKey {
  return props.scope ?? getActiveScope();
}

function beginTrack() {
  const scope = activeScope();
  const epoch = currentScopeEpoch();
  let cancelled = false;
  const unregister = registerInflight(scope, {
    cancel: () => {
      cancelled = true;
    }
  });
  return {
    isCancelled: () => !alive || cancelled || !isScopeEpochCurrent(epoch),
    done: () => unregister()
  };
}

const lastCheckText = computed(() => {
  const t = runtime.value?.lastCheckAt;
  return t == null ? '尚未检测' : formatMetricTime(t);
});

interface RuntimeRowView {
  key: string;
  label: string;
  value: string;
  state?: string;
}

interface RuntimeColumnView {
  key: string;
  title: string;
  badge?: string;
  note?: string;
  rows: RuntimeRowView[];
}

const columns = computed<RuntimeColumnView[]>(() => {
  const rt = runtime.value;
  if (!rt) return [];
  if (Array.isArray(rt.layers) && rt.layers.length) {
    return rt.layers.map((layer, i) => ({
      key: layer.key || `layer-${i}`,
      title: layer.title || layer.key || `检测栏 ${i + 1}`,
      badge: layer.badge,
      note: layer.note,
      rows: (layer.rows ?? []).map((row, j) => ({
        key: row.key || `row-${i}-${j}`,
        label: row.label,
        value: row.value,
        state: row.state
      }))
    }));
  }
  const steps = rt.steps ?? [];
  if (!steps.length) return [];
  const mid = Math.ceil(steps.length / 2);
  const toRows = (list: typeof steps): RuntimeRowView[] =>
    list.map((s) => ({
      key: s.key,
      label: s.label,
      value: s.ok ? s.detail || '通过' : s.reason || s.detail || '未通过',
      state: s.ok ? 'pass' : 'fail'
    }));
  return [
    { key: 'step-col-1', title: '检测结果 · 1', rows: toRows(steps.slice(0, mid)) },
    { key: 'step-col-2', title: '检测结果 · 2', rows: toRows(steps.slice(mid)) }
  ];
});

function glyphOf(state?: string): string {
  if (state === 'pass') return '✓';
  if (state === 'fail') return '✗';
  if (state === 'skip') return '–';
  return '';
}

const lastSampleText = computed(() => {
  if (lastSampleTime.value != null) return formatMetricTime(lastSampleTime.value);
  if (lastSuccessAt != null) return formatMetricTime(lastSuccessAt);
  return '—';
});

function diskLimitOf(m: SandboxMetricItem): number | null {
  if (m.diskLimitMiB != null) return m.diskLimitMiB;
  return config.value.diskWatchdogMiB;
}

function applyConfig(next: SandboxConfig) {
  config.value = { ...next };
  form.cpu = next.cpu;
  form.memoryMiB = next.memoryMiB;
  form.diskWatchdogMiB = next.diskWatchdogMiB;
}

async function loadRuntime() {
  if (access.value === 'hidden') return;
  const track = beginTrack();
  runtimeLoading.value = true;
  runtimeError.value = '';
  try {
    const r = await getRuntime();
    if (track.isCancelled()) return;
    if (r) runtime.value = r;
    else runtimeError.value = '运行环境状态为空';
  } catch (e: any) {
    if (!track.isCancelled()) runtimeError.value = String(e?.message || '运行环境状态读取失败');
  } finally {
    if (!track.isCancelled()) runtimeLoading.value = false;
    track.done();
  }
}

async function loadConfig() {
  if (access.value === 'hidden') return;
  const track = beginTrack();
  configLoading.value = true;
  configError.value = '';
  try {
    const res = await getSandboxConfig();
    if (track.isCancelled()) return;
    applyConfig(normalizeSandboxConfig(res));
    configLoaded.value = true;
  } catch (e: any) {
    if (!track.isCancelled()) configError.value = String(e?.message || '资源参数读取失败');
  } finally {
    if (!track.isCancelled()) configLoading.value = false;
    track.done();
  }
}

async function onSaveConfig() {
  if (readOnly.value || savingConfig.value) return;
  const checked = validateSandboxConfig({ ...form });
  configErrors.value = checked.errors;
  if (!checked.ok) return;
  const track = beginTrack();
  savingConfig.value = true;
  configError.value = '';
  try {
    const res = await saveSandboxConfig({ ...checked.value } as SandboxConfigVo);
    if (track.isCancelled()) return;
    const next =
      res && typeof res === 'object' && Object.keys(res as object).length
        ? normalizeSandboxConfig(res)
        : { ...checked.value };
    applyConfig(next);
    configLoaded.value = true;
    ElMessage.success('已保存，只对新建沙箱生效');
  } catch (e: any) {
    if (!track.isCancelled()) configError.value = String(e?.message || '资源参数保存失败');
  } finally {
    if (!track.isCancelled()) savingConfig.value = false;
    track.done();
  }
}

async function onToggle(val: boolean | string | number) {
  if (readOnly.value || switching.value || !runtime.value) return;
  const want = val === true;
  const track = beginTrack();
  switching.value = true;
  runtimeError.value = '';
  try {
    const r = await toggleRuntime(want);
    if (track.isCancelled()) return;
    if (r) runtime.value = r;
    ElMessage.success(want ? '已开启运行环境' : '已关闭运行环境');
  } catch (e: any) {
    if (!track.isCancelled()) runtimeError.value = String(e?.message || '运行环境开关操作失败');
  } finally {
    if (!track.isCancelled()) switching.value = false;
    track.done();
  }
}

async function onRecheck() {
  if (readOnly.value || checking.value) return;
  const track = beginTrack();
  checking.value = true;
  runtimeError.value = '';
  try {
    const r = await checkRuntime();
    if (track.isCancelled()) return;
    if (r) runtime.value = r;
    ElMessage.success('已重新检测');
  } catch (e: any) {
    if (!track.isCancelled()) runtimeError.value = String(e?.message || '重新检测失败');
  } finally {
    if (!track.isCancelled()) checking.value = false;
    track.done();
  }
}

async function refreshMetrics(manual = false) {
  if (access.value === 'hidden') return;
  const seq = ++metricsSeq;
  const track = beginTrack();
  metricsLoading.value = true;
  try {
    const res = await getSandboxMetrics();
    if (track.isCancelled() || seq !== metricsSeq) return;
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
  } catch (e: any) {
    if (track.isCancelled() || seq !== metricsSeq) return;
    const failed = applyMetricsFailure(metrics.value, e);
    metrics.value = failed.items;
    metricsError.value = failed.error;
    metricsLoaded.value = true;
    if (manual) ElMessage.error(failed.error);
  } finally {
    if (seq === metricsSeq && !track.isCancelled()) metricsLoading.value = false;
    track.done();
  }
}

function stopPolling() {
  if (pollTimer != null) {
    window.clearInterval(pollTimer);
    pollTimer = undefined;
  }
}

function startPolling() {
  stopPolling();
  if (access.value === 'hidden') return;
  pollTimer = window.setInterval(() => {
    if (shouldPollMetrics({ hidden: docHidden, focused: windowFocused })) {
      void refreshMetrics();
    }
  }, METRICS_POLL_INTERVAL_MS);
}

function onVisibilityChange() {
  docHidden = document.hidden;
  if (!docHidden && shouldPollMetrics({ hidden: docHidden, focused: windowFocused })) {
    void refreshMetrics();
  }
}
function onBlur() {
  windowFocused = false;
}
function onFocus() {
  windowFocused = true;
  if (shouldPollMetrics({ hidden: docHidden, focused: windowFocused })) {
    void refreshMetrics();
  }
}

function goBackend() {
  void router.push(RUNTIME_BACKEND_PATH);
}
function goLogs() {
  void router.push(RUNTIME_LOG_PATH);
}

/** 页头唯一刷新入口（WS-07）：一次拉齐状态、资源参数与实时指标。 */
async function refreshAll() {
  if (access.value === 'hidden' || refreshingAll.value) return;
  refreshingAll.value = true;
  try {
    await Promise.all([loadRuntime(), loadConfig(), refreshMetrics(true)]);
  } finally {
    refreshingAll.value = false;
  }
}

function isAccessHidden() {
  return access.value === 'hidden';
}

async function runInitPanel() {
  if (!deployStore.loaded) {
    await deployStore.fetch();
  }
  if (!alive || isAccessHidden()) return;
  await Promise.all([loadRuntime(), loadConfig(), refreshMetrics()]);
  if (alive && !isAccessHidden()) startPolling();
}

function initPanel(): Promise<void> {
  if (initPromise) return initPromise;
  initPromise = runInitPanel().finally(() => {
    initPromise = null;
  });
  return initPromise;
}

watch(
  () => props.scopeEpoch,
  () => {
    if (access.value === 'hidden') return;
    metricsSeq += 1;
    // 切作用域先清空上一作用域的现场，避免迟到结果或旧值闪留
    runtime.value = null;
    runtimeError.value = '';
    configError.value = '';
    configLoaded.value = false;
    metrics.value = [];
    metricsLoaded.value = false;
    metricsError.value = '';
    lastSampleTime.value = null;
    lastSuccessAt = null;
    void Promise.all([loadRuntime(), loadConfig(), refreshMetrics()]);
  }
);

watch(access, (next) => {
  if (next === 'hidden') {
    stopPolling();
  } else if (alive && pollTimer == null) {
    void initPanel();
  }
});

onMounted(() => {
  document.addEventListener('visibilitychange', onVisibilityChange);
  window.addEventListener('blur', onBlur);
  window.addEventListener('focus', onFocus);
  void initPanel();
});

onBeforeUnmount(() => {
  alive = false;
  stopPolling();
  document.removeEventListener('visibilitychange', onVisibilityChange);
  window.removeEventListener('blur', onBlur);
  window.removeEventListener('focus', onFocus);
});
</script>

<style scoped lang="scss">
.rt-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
  color: var(--app-text);
  font-size: 13px;
  line-height: 1.5;
}
.rt-unavailable {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 16px;
  border: 1px solid var(--app-border);
  border-radius: 8px;
  background: var(--app-surface);
  color: var(--app-muted);
  font-size: 13px;
}
.rt-top {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  justify-content: space-between;
}
.rt-badges {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.rt-badge {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  border: 1px solid var(--app-border);
  border-radius: 999px;
  background: var(--app-raised);
  color: var(--app-text);
  font-size: 12px;
  white-space: nowrap;
}
.rt-badge-muted {
  color: var(--app-muted);
}
.rt-note {
  color: var(--app-muted);
  font-size: 12px;
  min-width: 0;
  overflow-wrap: anywhere;
}
.rt-spacer {
  flex: 1;
}
.rt-links {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
}
.rt-links-foot {
  justify-content: space-between;
  margin-top: 4px;
}
.rt-degraded {
  margin: 0;
  padding: 8px 12px;
  border: 1px solid var(--el-color-warning);
  border-radius: 8px;
  background: var(--app-surface);
  color: var(--app-text);
  font-size: 12px;
}
.rt-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
  padding: 14px;
  border: 1px solid var(--app-border);
  border-radius: 8px;
  background: var(--app-surface);
}
.rt-card-hd {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;

  h2 {
    margin: 0;
    font-size: 15px;
    font-weight: 600;
    color: var(--app-text);
  }
}
.rt-status {
  padding: 2px 8px;
  border: 1px solid var(--app-border);
  border-radius: 999px;
  font-size: 12px;
  color: var(--app-muted);
  white-space: nowrap;

  &.is-ok {
    border-color: var(--el-color-success);
    color: var(--el-color-success);
  }
  &.is-warn {
    border-color: var(--el-color-warning);
    color: var(--el-color-warning);
  }
}
.rt-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 16px;
  margin: 0;
  color: var(--app-text);
  font-size: 13px;
  overflow-wrap: anywhere;
}
.rt-hint {
  margin: 0;
  padding: 8px 10px;
  border-radius: 4px;
  background: var(--app-raised);
  color: var(--app-text);
  font-size: 12px;
  overflow-wrap: anywhere;
}
.rt-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.rt-state-tx {
  color: var(--app-muted);
  font-size: 12px;
  overflow-wrap: anywhere;
}
.rt-state {
  margin: 0;
  padding: 12px;
  border-radius: 4px;
  background: var(--app-raised);
  color: var(--app-muted);
  font-size: 12px;
  overflow-wrap: anywhere;
}
.rt-error {
  border: 1px solid var(--el-color-danger);
  color: var(--app-text);
}
.rt-error-line {
  margin: 0;
  color: var(--el-color-danger);
  font-size: 12px;
  overflow-wrap: anywhere;
}
.rt-empty-note {
  margin: 0;
  color: var(--app-muted);
  font-size: 12px;
}
.rt-cols {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.rt-col,
.rt-missing {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  padding: 10px;
  border: 1px solid var(--app-rule);
  border-radius: 4px;
  background: var(--app-ground);
}
.rt-col-hd {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-width: 0;
  font-size: 13px;
}
.rt-col-note {
  margin: 0;
  color: var(--app-muted);
  font-size: 12px;
  overflow-wrap: anywhere;
}
.rt-rows {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.rt-row {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  min-width: 0;
  font-size: 12px;
  overflow-wrap: anywhere;
}
.rt-glyph {
  flex: none;
  width: 14px;
  text-align: center;
  color: var(--app-muted);

  .rt-row.is-pass & {
    color: var(--el-color-success);
  }
  .rt-row.is-fail & {
    color: var(--el-color-danger);
  }
}
.rt-row-main {
  display: flex;
  flex-direction: column;
  min-width: 0;
  gap: 1px;

  b {
    font-weight: 500;
    color: var(--app-text);
  }
  span {
    color: var(--app-muted);
    overflow-wrap: anywhere;
  }
}
.rt-cmd {
  margin: 0;
  padding: 8px;
  border: 1px solid var(--app-border);
  border-radius: 4px;
  background: var(--app-surface);
  color: var(--app-text);
  font-size: 12px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.rt-form {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: 12px;
  align-items: start;
}
.rt-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  color: var(--app-text);
  font-size: 13px;
}
.rt-field-note {
  color: var(--app-muted);
  font-size: 12px;
  overflow-wrap: anywhere;
}
.rt-metrics {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 10px;
}
.rt-metric {
  min-width: 0;
  padding: 10px;
  border: 1px solid var(--app-rule);
  border-radius: 4px;
  background: var(--app-ground);

  h3 {
    margin: 0 0 6px;
    font-size: 13px;
    font-weight: 600;
    color: var(--app-text);
    overflow-wrap: anywhere;
  }
}
.rt-kv {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin: 0;

  div {
    display: flex;
    gap: 8px;
    justify-content: space-between;
    min-width: 0;
    font-size: 12px;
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
    font-size: 12px;
  }
}
.rt-soft {
  display: inline-block;
  padding: 1px 6px;
  border: 1px solid var(--app-border);
  border-radius: 2px;
  color: var(--app-muted);
  font-size: 12px;
  white-space: nowrap;
}
@media (max-width: 720px) {
  .rt-cols {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
