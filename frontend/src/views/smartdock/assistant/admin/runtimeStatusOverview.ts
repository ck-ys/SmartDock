/**
 * 企业后台「运行与存储」顶部健康概览双来源纯函数（2026-12-17 三张板并行 · Q4-1 / Q5-1）。
 *
 * - 优先用新状态接口 GET /assistant/runtime/sandbox/status 的五态：
 *   NOT_CONFIGURED 未配置 / DISABLED 未开启 / IDLE 可用·空闲 / RUNNING 运行中 / ABNORMAL 异常；
 * - 新接口失败或尚未就绪时，降级用现有 /assistant/admin/runtime（RuntimeVo）推导；
 *   不造假状态，fallbackNote 明说当前来源；
 * - 加固计数沿用 runtimeOverview 的三组口径（已通过 / 未过·已知限制 / 待处理；没测另计）。
 */
import type { RuntimeVo, SandboxStatusVo } from '@/api/smartdock/assistant/runtime';
import { sandboxStatusView } from '@/views/smartdock/agent/runtime/sandboxRuntime';
import {
  buildRuntimeOverview,
  formatOverviewTime,
  type RuntimeOverviewTone,
  type RuntimeOverviewView
} from './runtimeOverview';

export interface RuntimeStatusOverviewInput {
  status?: SandboxStatusVo | null;
  statusLoading?: boolean;
  statusError?: boolean;
  runtime?: RuntimeVo | null;
  loading?: boolean;
  error?: boolean;
  stale?: boolean;
}

export interface RuntimeStatusOverviewView extends RuntimeOverviewView {
  source: 'status' | 'legacy';
  state: SandboxStatusVo['state'] | null;
  fallbackNote: string;
}

const STATUS_STATES: readonly string[] = ['NOT_CONFIGURED', 'DISABLED', 'IDLE', 'RUNNING', 'ABNORMAL'];

function isStatusVo(raw: unknown): raw is SandboxStatusVo {
  if (!raw || typeof raw !== 'object') return false;
  const state = (raw as { state?: unknown }).state;
  return typeof state === 'string' && STATUS_STATES.includes(state);
}

/**
 * 两路来源合并：
 * 1. status 是合法五态之一 → 用新状态接口（含五态标题 / 语气 / 原因 / 最近检测时间）；
 * 2. 否则 → 用 RuntimeVo 的可用 / 未开启 / 异常 / 加载 / 失败 / 还没检测过推导。
 */
export function runtimeStatusOverview(input: RuntimeStatusOverviewInput = {}): RuntimeStatusOverviewView {
  const legacy = buildRuntimeOverview(input.runtime, {
    loading: input.loading,
    error: input.error,
    stale: input.stale
  });

  if (isStatusVo(input.status)) {
    const view = sandboxStatusView(input.status);
    return {
      ...legacy,
      source: 'status',
      state: view.state,
      tone: view.tone as RuntimeOverviewTone,
      headline: view.stateText,
      summary: view.reasonText,
      lastCheckText: formatOverviewTime(input.status.lastCheckAt),
      fallbackNote: ''
    };
  }

  const hasLegacyData = !!input.runtime;
  const attempted = input.statusError === true || (!input.statusLoading && hasLegacyData);
  return {
    ...legacy,
    source: 'legacy',
    state: null,
    fallbackNote: attempted ? '新状态接口暂未就绪，当前按检测结果推导。' : ''
  };
}
