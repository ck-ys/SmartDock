/**
 * 专家团（第三期，W4）会话内开团记录轮询。
 *
 * 数据源：GET /assistant/expert-team-run/by-thread/{threadId}（按 create_time desc 最多 10 条）。
 * 轮询规则（计划 §8.3）：
 * - 有 pending_confirm / running 运行，或终态但还在等汇总消息落库（teamRunAwaitingSummary）时，每 1500ms 拉一次；
 * - 终态且 summary 出现（summaryMessageId / summaryError）后调 onSummaryReady 刷新会话消息，成功后停表；
 * - 消息刷新失败保留轮询重试，同一运行最多 3 次，之后停表避免无限空转；
 * - 线程切换 / 禁用 / 卸载即停并清运行缓存（不把上一会话的团运行留给下一会话）。
 *
 * 模块级状态与 Workspace 共用：TeamRunCard / TeamPlanCard / TeamUsageCard 都读 `teamRunsState`（同一份响应式数据）。
 */
import { getCurrentScope, onScopeDispose, reactive, ref, watch } from 'vue';
import {
  listExpertTeamRunsByThread,
  teamRunIsActive,
  teamRunAwaitingSummary,
  type ExpertTeamRunVo
} from '@/api/smartdock/assistant/expertTeam';

/** 轮询间隔：1500ms（与计划 §8.3 / 板面一致） */
export const TEAM_POLL_INTERVAL_MS = 1500;
/** 汇总消息刷新最多重试次数 */
export const TEAM_SUMMARY_MAX_RETRIES = 3;

export interface TeamRunsState {
  threadId: string;
  /** 接口返回顺序（最新在前） */
  order: string[];
  runs: Record<string, ExpertTeamRunVo>;
  loading: boolean;
  error: string;
}

export const teamRunsState = reactive<TeamRunsState>({
  threadId: '',
  order: [],
  runs: {},
  loading: false,
  error: ''
});

/** 手动刷新信号：确认 / 取消 / 停止 / 新 plan 到达后立即拉一次，不等下一个 1500ms */
export const teamRunsRefreshTick = ref(0);

export function refreshTeamRuns(): void {
  teamRunsRefreshTick.value += 1;
}

export function resetTeamRunsState(): void {
  teamRunsState.threadId = '';
  teamRunsState.order = [];
  teamRunsState.runs = {};
  teamRunsState.loading = false;
  teamRunsState.error = '';
}

export function teamRunsList(): ExpertTeamRunVo[] {
  return teamRunsState.order.map((id) => teamRunsState.runs[id]).filter(Boolean) as ExpertTeamRunVo[];
}

/** 最新一次开团记录（后端返回最新在前；order[0]） */
export function latestTeamRun(): ExpertTeamRunVo | null {
  return teamRunsList()[0] ?? null;
}

/** 单条运行 upsert（确认/取消/停止响应即时回写；后续轮询以服务端为准覆盖） */
export function upsertTeamRun(run: ExpertTeamRunVo | null | undefined): void {
  if (!run || run.id === undefined || run.id === null) return;
  const id = String(run.id);
  const prev = teamRunsState.runs[id];
  teamRunsState.runs[id] = prev ? { ...prev, ...run } : { ...run };
  if (!prev) {
    teamRunsState.order = [id, ...teamRunsState.order.filter((x) => x !== id)];
  }
}

/** 是否还需要继续轮询（进行中，或终态但汇总消息尚未落库） */
export function teamRunsNeedPolling(runs: readonly ExpertTeamRunVo[] | null | undefined): boolean {
  return (runs ?? []).some((r) => !!r && (teamRunIsActive(r.status) || teamRunAwaitingSummary(r)));
}

function isSummaryTerminal(status: string | null | undefined): boolean {
  return status === 'completed' || status === 'partial' || status === 'failed';
}

function hasSummary(run: Pick<ExpertTeamRunVo, 'summaryMessageId' | 'summaryError'>): boolean {
  return !!(run.summaryMessageId || run.summaryError);
}

function applyFetchedRuns(threadId: string, items: readonly ExpertTeamRunVo[] | null | undefined): void {
  const order: string[] = [];
  const runs: Record<string, ExpertTeamRunVo> = {};
  for (const r of items ?? []) {
    if (!r || r.id === undefined || r.id === null) continue;
    const id = String(r.id);
    if (runs[id]) continue;
    runs[id] = r;
    order.push(id);
  }
  teamRunsState.threadId = threadId;
  teamRunsState.order = order;
  teamRunsState.runs = runs;
}

export interface UseTeamPollingOptions {
  /** 是否启用；缺省 = threadId 非空即启用 */
  enabled?: () => boolean;
  /** 终态且 summary 出现后刷新会话消息；返回 false 或抛错表示失败（保留轮询，最多 3 次） */
  onSummaryReady?: (run: ExpertTeamRunVo) => Promise<boolean> | boolean;
  /** 测试可调间隔；缺省 1500ms */
  intervalMs?: number;
  /** 每拉一次成功后的轻量回调（宿主可用来顺手唤醒子体目录刷新） */
  onRuns?: (runs: ExpertTeamRunVo[]) => void;
}

export function useTeamPolling(threadId: () => string, opts: UseTeamPollingOptions = {}) {
  const intervalMs = opts.intervalMs && opts.intervalMs > 0 ? opts.intervalMs : TEAM_POLL_INTERVAL_MS;
  let disposed = false;
  let timer: ReturnType<typeof setTimeout> | null = null;
  let inFlight = false;
  let queued = false;
  let epoch = 0;
  let currentThread = '';
  let summaryAttempts = new Map<string, number>();
  let summaryDone = new Set<string>();
  let summaryBusy = false;

  const enabledNow = (): boolean => (opts.enabled ? opts.enabled() : true);

  function clearTimer(): void {
    if (timer) {
      clearTimeout(timer);
      timer = null;
    }
  }

  function pendingSummaryRuns(): ExpertTeamRunVo[] {
    if (!opts.onSummaryReady) return [];
    return teamRunsList().filter(
      (r) =>
        isSummaryTerminal(r.status) &&
        hasSummary(r) &&
        !summaryDone.has(r.id) &&
        (summaryAttempts.get(r.id) ?? 0) < TEAM_SUMMARY_MAX_RETRIES
    );
  }

  function shouldContinue(): boolean {
    if (disposed || !enabledNow()) return false;
    const tid = threadId();
    if (!tid || tid !== teamRunsState.threadId) return false;
    if (teamRunsNeedPolling(teamRunsList())) return true;
    return pendingSummaryRuns().length > 0;
  }

  function schedule(): void {
    clearTimer();
    if (!shouldContinue()) return;
    const mine = epoch;
    timer = setTimeout(() => {
      timer = null;
      if (disposed || mine !== epoch) return;
      void tick();
    }, intervalMs);
  }

  async function processSummaries(mine: number): Promise<void> {
    if (summaryBusy || !opts.onSummaryReady) return;
    const list = pendingSummaryRuns();
    if (!list.length) return;
    const run = list[0];
    const id = String(run.id);
    summaryBusy = true;
    try {
      const ok = await opts.onSummaryReady(run);
      if (disposed || mine !== epoch) return;
      if (ok) {
        summaryDone.add(id);
        summaryAttempts.delete(id);
      } else {
        const next = (summaryAttempts.get(id) ?? 0) + 1;
        summaryAttempts.set(id, next);
        if (next >= TEAM_SUMMARY_MAX_RETRIES) summaryDone.add(id);
      }
    } catch {
      if (disposed || mine !== epoch) return;
      const next = (summaryAttempts.get(id) ?? 0) + 1;
      summaryAttempts.set(id, next);
      if (next >= TEAM_SUMMARY_MAX_RETRIES) summaryDone.add(id);
    } finally {
      summaryBusy = false;
    }
  }

  async function tick(): Promise<void> {
    if (disposed) return;
    if (inFlight) {
      queued = true;
      return;
    }
    const tid = threadId();
    if (!tid || !enabledNow()) return;
    const mine = epoch;
    inFlight = true;
    try {
      const list = await listExpertTeamRunsByThread(tid);
      if (disposed || mine !== epoch || threadId() !== tid) return;
      applyFetchedRuns(tid, list?.items ?? []);
      teamRunsState.error = '';
      teamRunsState.loading = false;
      await processSummaries(mine);
      if (opts.onRuns) opts.onRuns(teamRunsList());
    } catch {
      if (!disposed && mine === epoch) {
        teamRunsState.error = '专家团运行记录加载失败';
        teamRunsState.loading = false;
      }
    } finally {
      inFlight = false;
      if (!disposed && mine === epoch) {
        if (queued) {
          queued = false;
          void tick();
        } else {
          schedule();
        }
      }
    }
  }

  function resetForThread(tid: string): void {
    epoch += 1;
    currentThread = tid;
    clearTimer();
    inFlight = false;
    queued = false;
    summaryAttempts = new Map();
    summaryDone = new Set();
    summaryBusy = false;
    resetTeamRunsState();
  }

  watch(
    () => [threadId(), enabledNow() && !!threadId()] as const,
    ([tid, on]) => {
      if (disposed) return;
      if (tid !== currentThread) {
        resetForThread(tid);
      }
      if (!on) {
        clearTimer();
        return;
      }
      void tick();
    },
    { immediate: true }
  );

  watch(teamRunsRefreshTick, () => {
    if (disposed || !enabledNow() || !threadId()) return;
    clearTimer();
    void tick();
  });

  function stop(): void {
    if (disposed) return;
    disposed = true;
    epoch += 1;
    clearTimer();
  }

  if (getCurrentScope()) {
    onScopeDispose(stop);
  }

  return {
    state: teamRunsState,
    refresh: () => {
      if (disposed) return;
      clearTimer();
      void tick();
    },
    stop
  };
}
