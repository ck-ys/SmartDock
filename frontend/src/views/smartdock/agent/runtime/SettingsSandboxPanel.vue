<template>
  <div class="ssp">
    <template v-if="viewer === 'admin'">
      <section class="ssp-card" aria-label="沙箱状态">
        <header class="ssp-hd">
          <h2>沙箱状态</h2>
          <span class="ssp-badge" :class="`is-${statusView.tone}`">{{ statusView.stateText }}</span>
          <span class="ssp-spacer" />
          <span class="ssp-note">上次检测：{{ statusView.lastCheckText }}</span>
        </header>
        <div v-if="statusLoading && !status" class="ssp-state">正在读取沙箱状态…</div>
        <div v-else-if="statusError && !status" class="ssp-error" role="alert">
          <b>沙箱状态没读出来</b>
          <p>{{ statusError }}</p>
          <el-button size="small" @click="loadAdminStatus">重试</el-button>
        </div>
        <template v-else-if="status">
          <p class="ssp-reason">{{ statusView.reasonText }}</p>
          <p v-if="statusView.idleExplain" class="ssp-idle">{{ statusView.idleExplain }}</p>
          <p v-if="fallbackUsed" class="ssp-note">新状态接口暂未就绪，当前状态由现有运行检测与实时指标接口推导。</p>
        </template>
        <p class="ssp-hint">
          只读摘要；总开关与资源参数在企业后台配置。
          <el-button size="small" text @click="goBackend">去企业后台管理 ↗</el-button>
        </p>
      </section>

      <!-- 只读资源摘要（Q5-1 / 07 STEP 3）：独立加载，失败只影响本块，不阻塞状态卡与试跑 -->
      <section class="ssp-card" aria-label="资源摘要">
        <header class="ssp-hd">
          <h2>资源摘要</h2>
          <span class="ssp-badge">只读</span>
          <span class="ssp-spacer" />
        </header>
        <p v-if="(resourceLoading || !resourceChecked) && !resource" class="ssp-state">正在读取资源参数…</p>
        <div v-else-if="!resource || !resource.ok" class="ssp-error" role="alert">
          <b>暂时读不到资源参数</b>
          <p>资源参数由企业后台平台级配置，这里只做只读展示；不影响上面的状态卡与试跑。</p>
          <el-button size="small" @click="loadResourceSummary">重试</el-button>
        </div>
        <template v-else>
          <dl class="ssp-res">
            <div v-for="item in resource.items" :key="item.key" class="ssp-res-item">
              <dt>{{ item.label }}</dt>
              <dd>{{ item.value }}</dd>
            </div>
          </dl>
          <p v-if="resource.diskNote" class="ssp-note">{{ resource.diskNote }}</p>
          <p v-if="resource.appliesToNewOnly" class="ssp-note">只对新建沙箱生效。</p>
        </template>
      </section>

      <!-- 被挡记录：只给管理员看（2026-12-18，OCR P1 回修：接上后端统计接口；Q3-1：工作台传 compact 压成一条线） -->
      <section class="ssp-card" aria-label="被挡记录">
        <header class="ssp-hd">
          <h2>被挡记录</h2>
          <span class="ssp-badge">仅管理员可见</span>
        </header>
        <BlockedCapabilityStats ref="blockedRef" :scope-epoch="scopeEpoch" hide-refresh compact />
      </section>

      <section class="ssp-card" aria-label="实时监控与试跑">
        <SandboxTrialPanel ref="trialRef" :can-trial="true" :disabled-reason="trialDisabledReason" :scope-epoch="scopeEpoch" hide-refresh />
      </section>
    </template>

    <section v-else class="ssp-card" aria-label="沙箱只读摘要">
      <header class="ssp-hd">
        <h2>沙箱环境</h2>
        <span class="ssp-badge" :class="`is-${memberView.tone}`">{{ memberView.stateText }}</span>
        <span v-if="viewer === 'readonly'" class="ssp-badge">只读</span>
        <span class="ssp-spacer" />
      </header>
      <p v-if="memberLoading && !memberLoaded" class="ssp-state">正在读取沙箱摘要…</p>
      <template v-else>
        <p class="ssp-member-title">{{ memberView.title }}</p>
        <p class="ssp-idle">{{ memberView.message }}</p>
        <p v-if="memberFallback" class="ssp-note">暂时拿不到安全摘要，按「由管理员管理」展示。</p>
        <p class="ssp-note">成员只能看到只读摘要；密钥、命令与主机路径不会对成员展示。</p>
        <p class="ssp-hint">需要开启或排查运行环境请联系管理员；沙箱环境由管理员管理。</p>
      </template>
    </section>
  </div>
</template>

<script setup lang="ts">
/**
 * 设置页「沙箱环境」分节（2026-12-17 三张板并行 Q5-1 / Q7-1）。
 * - 管理员：GET /assistant/runtime/sandbox/status 五态卡片（未配置 / 未开启 / 可用·空闲 / 运行中 / 异常）+ 试跑 / 最近结果（SandboxTrialPanel）；
 *   新接口未就绪时按现有 /assistant/admin/runtime + /assistant/runtime/sandbox/metrics 降级推导；
 * - 非管理员：GET /assistant/runtime/sandbox/member-status 只读三态摘要，拿不到显示「由管理员管理」；
 * - 不在这里改总开关与资源参数；给「总开关/资源参数在企业后台配置」提示与链接。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import {
  getRuntime,
  getSandboxMemberStatus,
  getSandboxMetrics,
  getSandboxStatus,
  type SandboxMemberStatusVo,
  type SandboxStatusVo
} from '@/api/smartdock/assistant/runtime';
import type { RuntimeAccess } from '../settingsScope';
import { parseSandboxMetrics, RUNTIME_BACKEND_PATH } from './runtimePanel';
import {
  deriveSandboxStatusFromLegacy,
  memberStatusView,
  normalizeSandboxStatus,
  resolveSandboxViewer,
  sandboxStatusView,
  trialBlockedReasonFromStatus
} from './sandboxRuntime';
import { fetchSandboxResourceSummary, type SandboxResourceSummaryView } from './sandboxResourceSummary';
import BlockedCapabilityStats from './BlockedCapabilityStats.vue';
import SandboxTrialPanel from './SandboxTrialPanel.vue';

const props = withDefaults(
  defineProps<{
    runtimeAccess: RuntimeAccess;
    degraded?: boolean;
    scopeEpoch?: number;
  }>(),
  { degraded: false, scopeEpoch: 0 }
);

const router = useRouter();
const viewer = computed(() => resolveSandboxViewer(props.runtimeAccess));
const blockedRef = ref<{ refresh: () => unknown } | null>(null);
const trialRef = ref<{ refresh: () => unknown } | null>(null);

const status = ref<SandboxStatusVo | null>(null);
const statusLoading = ref(false);
const statusError = ref('');
const fallbackUsed = ref(false);

const resource = ref<SandboxResourceSummaryView | null>(null);
const resourceLoading = ref(false);
const resourceChecked = ref(false);

const memberStatus = ref<SandboxMemberStatusVo | null>(null);
const memberLoading = ref(false);
const memberLoaded = ref(false);
const memberFallback = ref(false);

let alive = true;
let statusSeq = 0;
let resourceSeq = 0;
let memberSeq = 0;

const statusView = computed(() => sandboxStatusView(status.value));
const trialDisabledReason = computed(() => {
  if (statusError.value && !status.value) return '沙箱状态没读出来，请先刷新';
  if (statusLoading.value && !status.value) return '正在读取沙箱状态…';
  return trialBlockedReasonFromStatus(status.value);
});
const memberView = computed(() => memberStatusView(memberStatus.value));

function errorText(e: unknown, fallback: string): string {
  if (e instanceof Error && e.message?.trim()) return e.message.trim();
  if (typeof e === 'string' && e.trim()) return e.trim();
  if (e && typeof e === 'object') {
    const m = (e as { msg?: unknown; message?: unknown }).msg ?? (e as { message?: unknown }).message;
    if (typeof m === 'string' && m.trim()) return m.trim();
  }
  return fallback;
}

async function loadAdminStatus() {
  if (viewer.value !== 'admin') return;
  const my = ++statusSeq;
  statusLoading.value = true;
  statusError.value = '';
  fallbackUsed.value = false;
  let primaryErr: unknown = null;
  try {
    const raw = await getSandboxStatus();
    if (!alive || my !== statusSeq) return;
    const normalized = normalizeSandboxStatus(raw);
    if (normalized) {
      status.value = normalized;
      return;
    }
    primaryErr = new Error('沙箱状态接口返回为空');
  } catch (e) {
    primaryErr = e;
  }
  // 新接口未就绪时降级：现有运行检测 + 实时指标
  try {
    const [rtRes, mxRes] = await Promise.allSettled([getRuntime(), getSandboxMetrics()]);
    if (!alive || my !== statusSeq) return;
    const rt = rtRes.status === 'fulfilled' ? rtRes.value : null;
    const metrics = mxRes.status === 'fulfilled' ? parseSandboxMetrics(mxRes.value) : null;
    if (!rt && !metrics) throw primaryErr;
    status.value = deriveSandboxStatusFromLegacy(rt, metrics);
    fallbackUsed.value = true;
  } catch (fallbackErr) {
    if (!alive || my !== statusSeq) return;
    status.value = null;
    statusError.value = errorText(fallbackErr, errorText(primaryErr, '沙箱状态读取失败'));
  } finally {
    if (alive && my === statusSeq) statusLoading.value = false;
  }
}

async function loadResourceSummary() {
  if (viewer.value !== 'admin') return;
  const my = ++resourceSeq;
  resourceLoading.value = true;
  try {
    const view = await fetchSandboxResourceSummary();
    if (!alive || my !== resourceSeq) return;
    resource.value = view;
  } finally {
    if (alive && my === resourceSeq) {
      resourceLoading.value = false;
      resourceChecked.value = true;
    }
  }
}

async function loadMemberStatus() {
  if (viewer.value === 'admin') return;
  const my = ++memberSeq;
  memberLoading.value = true;
  memberFallback.value = false;
  try {
    const res = await getSandboxMemberStatus();
    if (!alive || my !== memberSeq) return;
    if (res && typeof res === 'object') {
      memberStatus.value = res;
    } else {
      memberStatus.value = null;
      memberFallback.value = true;
    }
  } catch {
    if (!alive || my !== memberSeq) return;
    memberStatus.value = null;
    memberFallback.value = true;
  } finally {
    if (alive && my === memberSeq) {
      memberLoading.value = false;
      memberLoaded.value = true;
    }
  }
}

function loadByViewer() {
  if (viewer.value === 'admin') {
    void loadAdminStatus();
    void loadResourceSummary();
  } else {
    void loadMemberStatus();
  }
}

function goBackend() {
  void router.push(RUNTIME_BACKEND_PATH);
}

/** 页头唯一刷新入口：管理员刷新四块，非管理员刷新成员只读摘要（WS-07）。 */
function refreshAll() {
  if (viewer.value === 'admin') {
    return Promise.all([
      loadAdminStatus(),
      loadResourceSummary(),
      blockedRef.value?.refresh(),
      trialRef.value?.refresh()
    ]);
  }
  return loadMemberStatus();
}

defineExpose({ refreshAll });

watch(viewer, () => {
  status.value = null;
  statusError.value = '';
  fallbackUsed.value = false;
  resource.value = null;
  resourceLoading.value = false;
  resourceChecked.value = false;
  memberStatus.value = null;
  memberLoaded.value = false;
  memberFallback.value = false;
  loadByViewer();
});

watch(
  () => props.scopeEpoch,
  () => {
    statusSeq += 1;
    resourceSeq += 1;
    memberSeq += 1;
    status.value = null;
    statusError.value = '';
    fallbackUsed.value = false;
    resource.value = null;
    resourceLoading.value = false;
    resourceChecked.value = false;
    memberStatus.value = null;
    memberLoaded.value = false;
    memberFallback.value = false;
    loadByViewer();
  }
);

onMounted(loadByViewer);

onBeforeUnmount(() => {
  alive = false;
  statusSeq += 1;
  resourceSeq += 1;
  memberSeq += 1;
});
</script>

<style scoped lang="scss">
.ssp {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
}
.ssp-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  padding: 14px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
}
.ssp-hd {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;

  h2 {
    margin: 0;
    font-size: var(--dcs-font-xl);
    font-weight: 600;
    color: var(--app-text);
  }
  .el-button {
    margin-left: auto;
  }
}
.ssp-spacer {
  flex: 1;
}
.ssp-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border: 1px solid var(--app-border);
  border-radius: 999px;
  background: var(--app-raised);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  white-space: nowrap;

  &.is-ok {
    border-color: var(--el-color-success);
    color: var(--el-color-success);
  }
  &.is-warn {
    border-color: var(--el-color-warning);
    color: var(--el-color-warning);
  }
  &.is-bad {
    border-color: var(--el-color-danger);
    color: var(--el-color-danger);
  }
  &.is-info {
    border-color: var(--el-color-primary);
    color: var(--el-color-primary);
  }
}
.ssp-note {
  min-width: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.ssp-reason {
  margin: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  overflow-wrap: anywhere;
}
.ssp-member-title {
  margin: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-lg);
  font-weight: 600;
  overflow-wrap: anywhere;
}
.ssp-idle {
  margin: 0;
  padding: 10px 12px;
  border: 1px solid var(--app-rule);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.ssp-state {
  margin: 0;
  padding: 10px 12px;
  border: 1px solid var(--app-rule);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.ssp-error {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  margin: 0;
  padding: 10px 12px;
  border: 1px solid var(--el-color-danger);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-ground);
  font-size: var(--dcs-font-xs);

  b {
    color: var(--app-text);
  }
  p {
    margin: 0;
    color: var(--app-muted);
    overflow-wrap: anywhere;
  }
}
.ssp-hint {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.ssp-res {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
  gap: 8px;
  margin: 0;
}
.ssp-res-item {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  padding: 8px 10px;
  border: 1px solid var(--app-rule);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-ground);

  dt {
    color: var(--app-muted);
    font-size: var(--dcs-font-xs);
    overflow-wrap: anywhere;
  }
  dd {
    margin: 0;
    color: var(--app-text);
    font-size: var(--dcs-font-base);
    font-weight: 600;
    overflow-wrap: anywhere;
  }
}
@media (max-width: 480px) {
  .ssp-res {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
