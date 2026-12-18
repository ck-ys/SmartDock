/**
 * 设置页「沙箱环境」与后台试跑区块共用的纯函数（2026-12-17 三张板并行 · 契约 §1-A）。
 *
 * - 新状态接口 GET /assistant/runtime/sandbox/status 的字段归一与四态/五态视图；
 * - 新接口未就绪时按现有 /assistant/admin/runtime + /assistant/runtime/sandbox/metrics 降级推导；
 * - 成员只读三态摘要（拿不到显示「由管理员管理」）；
 * - 试跑前置拦截、结果文案、轮询开关；
 * 不依赖 Vue / DOM，组件只负责渲染与定时器。
 */
import type {
  SandboxMemberStatusVo,
  SandboxReasonCategory,
  SandboxStatusState,
  SandboxStatusVo,
  SandboxTrialRunVo
} from '@/api/smartdock/assistant/runtime';
import type { RuntimeAccess } from '../settingsScope';

const STATUS_STATES: readonly SandboxStatusState[] = [
  'NOT_CONFIGURED',
  'DISABLED',
  'IDLE',
  'RUNNING',
  'ABNORMAL'
];

const REASON_CATEGORIES: readonly SandboxReasonCategory[] = [
  'NOT_CONFIGURED',
  'SWITCH_OFF',
  'CHECK_FAILED',
  'PROBE_FAILED',
  'NONE'
];

const STATE_TEXT: Record<SandboxStatusState, string> = {
  NOT_CONFIGURED: '未配置沙箱服务',
  DISABLED: '未开启',
  IDLE: '可用·空闲',
  RUNNING: '运行中',
  ABNORMAL: '异常'
};

const STATE_REASON: Record<SandboxStatusState, string> = {
  NOT_CONFIGURED: '还没接入沙箱服务，请联系平台管理员配置。',
  DISABLED: '运行环境总开关还没开启，管理员开启后才能运行脚本。',
  IDLE: '沙箱可用，当前没有任务在跑。',
  RUNNING: '当前有沙箱正在运行。',
  ABNORMAL: '运行环境检测未通过，请联系管理员查看检测结果。'
};

const STATE_CATEGORY: Record<SandboxStatusState, SandboxReasonCategory> = {
  NOT_CONFIGURED: 'NOT_CONFIGURED',
  DISABLED: 'SWITCH_OFF',
  IDLE: 'NONE',
  RUNNING: 'NONE',
  ABNORMAL: 'PROBE_FAILED'
};

export const IDLE_EXPLAIN =
  '当前没有任务在跑，所以没有实时指标；沙箱只在助手执行脚本时临时创建，跑完自动销毁，空闲是正常的。';

export type SandboxStatusTone = 'ok' | 'warn' | 'bad' | 'muted' | 'info';

function isRecord(v: unknown): v is Record<string, unknown> {
  return !!v && typeof v === 'object' && !Array.isArray(v);
}

function unwrapData(raw: unknown): unknown {
  let cur = raw;
  for (let i = 0; i < 2; i += 1) {
    if (isRecord(cur) && 'data' in cur && cur.data !== undefined) cur = cur.data;
    else break;
  }
  return cur;
}

function toNumberOrNull(v: unknown): number | null {
  if (typeof v === 'number' && Number.isFinite(v)) return v;
  if (typeof v === 'string' && v.trim() && Number.isFinite(Number(v))) return Number(v);
  return null;
}

function pad2(n: number): string {
  return n < 10 ? `0${n}` : String(n);
}

export function formatStatusTime(timestamp: number | null | undefined): string {
  if (timestamp == null || !Number.isFinite(Number(timestamp))) return '尚未检测';
  const d = new Date(Number(timestamp));
  if (Number.isNaN(d.getTime())) return '尚未检测';
  return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())} ${pad2(d.getHours())}:${pad2(d.getMinutes())}`;
}

/** 新状态接口字段归一；缺字段 / 脏值按保守值兜底，不抛错 */
export function normalizeSandboxStatus(raw: unknown): SandboxStatusVo | null {
  const cur = unwrapData(raw);
  if (!isRecord(cur)) return null;
  if (!('state' in cur) && !('stateText' in cur) && !('configured' in cur)) return null;
  const stateRaw = typeof cur.state === 'string' ? cur.state.trim() : '';
  const state: SandboxStatusState = (STATUS_STATES as readonly string[]).includes(stateRaw)
    ? (stateRaw as SandboxStatusState)
    : 'ABNORMAL';
  const categoryRaw = typeof cur.reasonCategory === 'string' ? cur.reasonCategory.trim() : '';
  const reasonCategory: SandboxReasonCategory = (REASON_CATEGORIES as readonly string[]).includes(categoryRaw)
    ? (categoryRaw as SandboxReasonCategory)
    : STATE_CATEGORY[state];
  const stateText =
    typeof cur.stateText === 'string' && cur.stateText.trim() ? cur.stateText.trim() : STATE_TEXT[state];
  const reasonText =
    typeof cur.reasonText === 'string' && cur.reasonText.trim() ? cur.reasonText.trim() : STATE_REASON[state];
  return {
    state,
    stateText,
    configured: typeof cur.configured === 'boolean' ? cur.configured : state !== 'NOT_CONFIGURED',
    enabled: typeof cur.enabled === 'boolean' ? cur.enabled : state !== 'DISABLED' && state !== 'NOT_CONFIGURED',
    ready: typeof cur.ready === 'boolean' ? cur.ready : state === 'IDLE',
    lastCheckAt: toNumberOrNull(cur.lastCheckAt),
    reasonCategory,
    reasonText
  };
}

export interface LegacyRuntimeLike {
  enabled?: boolean;
  ready?: boolean;
  statusText?: string;
  lastCheckAt?: number | null;
}

export interface LegacyMetricsLike {
  configured?: boolean;
  available?: boolean;
  items?: Array<{ kind?: string; sandboxId?: string; error?: string | null }>;
}

/**
 * 新接口未就绪时的降级推导，优先级与契约 §1-A 一致：
 * 未配置沙箱服务 → 开关关 → 有运行中的沙箱 → ready=true → 异常。
 */
export function deriveSandboxStatusFromLegacy(
  runtime: LegacyRuntimeLike | null | undefined,
  metrics: LegacyMetricsLike | null | undefined
): SandboxStatusVo {
  const lastCheckAt = toNumberOrNull(runtime?.lastCheckAt);
  const configured = metrics?.configured !== false;
  if (metrics && metrics.configured === false) {
    return {
      state: 'NOT_CONFIGURED',
      stateText: STATE_TEXT.NOT_CONFIGURED,
      configured: false,
      enabled: false,
      ready: false,
      lastCheckAt,
      reasonCategory: 'NOT_CONFIGURED',
      reasonText: STATE_REASON.NOT_CONFIGURED
    };
  }
  if (!runtime) {
    return {
      state: 'ABNORMAL',
      stateText: STATE_TEXT.ABNORMAL,
      configured,
      enabled: false,
      ready: false,
      lastCheckAt,
      reasonCategory: 'CHECK_FAILED',
      reasonText: '运行环境状态还没读到，请稍后重试。'
    };
  }
  if (runtime.enabled === false) {
    return {
      state: 'DISABLED',
      stateText: STATE_TEXT.DISABLED,
      configured,
      enabled: false,
      ready: false,
      lastCheckAt,
      reasonCategory: 'SWITCH_OFF',
      reasonText: STATE_REASON.DISABLED
    };
  }
  const items = Array.isArray(metrics?.items) ? metrics!.items! : [];
  if (items.length > 0) {
    return {
      state: 'RUNNING',
      stateText: STATE_TEXT.RUNNING,
      configured,
      enabled: true,
      ready: runtime.ready === true,
      lastCheckAt,
      reasonCategory: 'NONE',
      reasonText: STATE_REASON.RUNNING
    };
  }
  if (runtime.ready === true) {
    return {
      state: 'IDLE',
      stateText: STATE_TEXT.IDLE,
      configured,
      enabled: true,
      ready: true,
      lastCheckAt,
      reasonCategory: 'NONE',
      reasonText: STATE_REASON.IDLE
    };
  }
  const detail = runtime.statusText?.trim();
  return {
    state: 'ABNORMAL',
    stateText: STATE_TEXT.ABNORMAL,
    configured,
    enabled: true,
    ready: false,
    lastCheckAt,
    reasonCategory: 'PROBE_FAILED',
    reasonText: `运行环境当前异常：${detail || (metrics?.available === false ? '实时指标不可用' : '检测未通过')}`
  };
}

export interface SandboxStatusView {
  state: SandboxStatusState;
  stateText: string;
  tone: SandboxStatusTone;
  reasonText: string;
  lastCheckText: string;
  idleExplain: string;
}

export function sandboxStatusView(status: SandboxStatusVo | null | undefined): SandboxStatusView {
  const rawState = status?.state;
  const state: SandboxStatusState = rawState && (STATUS_STATES as readonly string[]).includes(rawState)
    ? rawState
    : 'ABNORMAL';
  const toneMap: Record<SandboxStatusState, SandboxStatusTone> = {
    NOT_CONFIGURED: 'muted',
    DISABLED: 'muted',
    IDLE: 'ok',
    RUNNING: 'info',
    ABNORMAL: 'bad'
  };
  const stateText = status?.stateText?.trim() || STATE_TEXT[state];
  const reasonText = status?.reasonText?.trim() || STATE_REASON[state];
  return {
    state,
    stateText,
    tone: toneMap[state],
    reasonText,
    lastCheckText: formatStatusTime(status?.lastCheckAt),
    idleExplain: state === 'IDLE' ? IDLE_EXPLAIN : state === 'RUNNING' ? '有沙箱正在运行，下面是实时指标。' : ''
  };
}

export type SandboxViewer = 'admin' | 'readonly' | 'member';

export function resolveSandboxViewer(access: RuntimeAccess): SandboxViewer {
  if (access === 'edit') return 'admin';
  if (access === 'readonly') return 'readonly';
  return 'member';
}

export interface MemberStatusView {
  state: string;
  stateText: string;
  tone: SandboxStatusTone;
  title: string;
  message: string;
  canRunScripts: boolean;
}

export function memberStatusView(vo: SandboxMemberStatusVo | null | undefined): MemberStatusView {
  if (!vo || !vo.state) {
    return {
      state: 'NOT_READY',
      stateText: '由管理员管理',
      tone: 'muted',
      title: '由管理员管理',
      message: '沙箱环境由管理员管理；需要运行脚本请联系管理员。',
      canRunScripts: false
    };
  }
  if (vo.state === 'READY') {
    return {
      state: vo.state,
      stateText: '可用',
      tone: 'ok',
      title: vo.title?.trim() || '运行环境可用',
      message: vo.message?.trim() || '现在可以运行脚本。',
      canRunScripts: vo.canRunScripts === true
    };
  }
  if (vo.state === 'ABNORMAL') {
    return {
      state: vo.state,
      stateText: '异常',
      tone: 'bad',
      title: vo.title?.trim() || '运行环境异常',
      message: vo.message?.trim() || '请管理员查看运行检测。',
      canRunScripts: false
    };
  }
  return {
    state: 'NOT_READY',
    stateText: '未开启',
    tone: 'muted',
    title: vo.title?.trim() || '运行环境未开启',
    message: vo.message?.trim() || '这项需要运行环境；管理员开启后可以运行脚本。',
    canRunScripts: false
  };
}

/** 试跑前置条件（契约：只有 IDLE 允许试跑；其余由后端返回 409 人话原因，前端提前说明） */
export function trialBlockedReasonFromStatus(status: SandboxStatusVo | null | undefined): string {
  if (!status) return '';
  if (status.state === 'IDLE') return '';
  if (status.state === 'NOT_CONFIGURED') return '沙箱服务未配置';
  if (status.state === 'DISABLED') return '运行环境未开启，请先开启运行环境';
  if (status.state === 'RUNNING') return '已有沙箱正在运行，请稍后再试';
  return `运行环境当前异常：${status.reasonText?.trim() || '检测未通过'}`;
}

export function trialBlockedReasonFromRuntime(rt: { enabled?: boolean; ready?: boolean; statusText?: string } | null | undefined): string {
  if (!rt) return '还没拿到运行环境状态';
  if (rt.enabled === false) return '运行环境未开启，请先开启运行环境';
  if (rt.ready !== true) return `运行环境当前异常：${rt.statusText?.trim() || '检测未通过'}`;
  return '';
}

export type TrialTone = 'ok' | 'bad' | 'muted';

export function formatTrialDuration(durationMs: number | null | undefined): string {
  if (durationMs == null || !Number.isFinite(Number(durationMs))) return '—';
  return `${(Number(durationMs) / 1000).toFixed(1)} 秒`;
}

export function trialExitText(t: SandboxTrialRunVo | null | undefined): string {
  if (!t || t.exitCode == null) return '无退出码';
  return `退出码 ${t.exitCode}`;
}

export function trialResultView(t: SandboxTrialRunVo | null | undefined): { tone: TrialTone; title: string; detail: string } {
  if (!t) return { tone: 'muted', title: '还没试跑过', detail: '' };
  if (t.timedOut) {
    return {
      tone: 'bad',
      title: '试跑超时',
      detail: t.error?.trim() || t.message?.trim() || '沙箱没有在限定时间内结束，已尽力清理。'
    };
  }
  if (t.ok) {
    return {
      tone: 'ok',
      title: '试跑通过',
      detail:
        t.message?.trim() ||
        `沙箱在 ${formatTrialDuration(t.durationMs)}内跑完并已自动销毁（${trialExitText(t)}）`
    };
  }
  return {
    tone: 'bad',
    title: '试跑失败',
    detail: t.error?.trim() || t.message?.trim() || `试跑没通过（${trialExitText(t)}）`
  };
}

export function resolveTrialErrorMessage(error: unknown): string {
  if (error instanceof Error && error.message?.trim()) return error.message.trim();
  if (typeof error === 'string' && error.trim()) return error.trim();
  if (isRecord(error)) {
    const m = error.msg ?? error.message;
    if (typeof m === 'string' && m.trim()) return m.trim();
  }
  return '试跑失败，请稍后重试';
}

export const TRIAL_POLL_INTERVAL_MS = 1000;

export function shouldPollTrialMetrics(input: { active?: boolean; hidden?: boolean; focused?: boolean }): boolean {
  if (input.active !== true) return false;
  if (input.hidden === true) return false;
  if (input.focused === false) return false;
  return true;
}
