/**
 * 子智能体工作台轮询 composable（WP-E）。
 *
 * - 线程切换：清空 store / 页签，重新拉目录；
 * - 有活跃子体（running/waiting/blocked）或打开的只读子会话时每 1000ms 拉
 *   `GET /assistant/subagent/runs?group=all`，并给打开的 run 增量拉 events（afterSeq）；
 * - 全部终态后停；
 * - 页面 hidden 暂停，恢复可见时补一轮；
 * - 失败静默保留旧数据（不弹窗）；目录错误写进 store.loadError 供目录页「重试」；
 * - 卸载清理定时器与监听。
 */
import { onBeforeUnmount, watch, type Ref } from 'vue';
import { getSubagentRunEvents, getSubagentRuns } from '@/api/smartdock/assistant/subagent';
import { isTerminalStatus, nextPollDelay, subagentStore } from './subagentStore';
import type { RunVo } from './subagentTypes';
import { siderTabs } from './siderTabs';

type ThreadIdSource = Ref<string | null | undefined> | (() => string | null | undefined);

export interface SubagentPollingApi {
  /** 立即拉一轮目录 + 事件（派出子智能体后唤醒轮询 / 停止后刷新 / 专家团状态变化时调用）；不置 loading */
  refresh: () => void;
  /** 目录错误条上的「重试」：先清掉旧错误并置为加载中，再重新读取 */
  retryDirectory: () => void;
  /** 已结束列表下一页（「再显示 20 个」） */
  loadMoreEnded: () => Promise<void>;
}

export function useSubagentPolling(threadIdSource: ThreadIdSource): SubagentPollingApi {
  const getThreadId = (): string => {
    const raw = typeof threadIdSource === 'function' ? threadIdSource() : threadIdSource.value;
    return raw || '';
  };

  let disposed = false;
  let timer: ReturnType<typeof setTimeout> | null = null;
  /** null=本实例尚未同步过线程：首轮即使线程为空也要清掉上一个宿主留下的 store 数据 */
  let currentThread: string | null = null;
  let epoch = 0;
  let inFlightDir = false;
  let inFlightMore = false;
  const EVENTS_PAGE_LIMIT = 500;
  const DETAIL_MAX_ATTEMPTS = 5;
  let loadedEndedPage = 1;
  let currentTeamFilter: string | null = null;
  let terminalPolls: Record<string, number> = {};
  let detailFailures: Record<string, number> = {};
  const inFlightEvents = new Set<string>();
  const inFlightDetail = new Set<string>();

  function clearTimer(): void {
    if (timer) {
      clearTimeout(timer);
      timer = null;
    }
  }

  function isHidden(): boolean {
    return typeof document !== 'undefined' && document.hidden === true;
  }

  function schedule(delay: number | null): void {
    clearTimer();
    if (disposed || delay == null) {
      return;
    }
    if (isHidden()) {
      return;
    }
    const mine = epoch;
    timer = setTimeout(() => {
      timer = null;
      if (disposed || mine !== epoch) {
        return;
      }
      void pollCycle();
    }, delay);
  }

  function hasMoreWork(): boolean {
    if (nextPollDelay(subagentStore.allRuns()) != null) {
      return true;
    }
    for (const id of subagentStore.state.openedRunIds) {
      const run = subagentStore.findRun(id);
      if (!run) {
        if ((detailFailures[id] ?? 0) < DETAIL_MAX_ATTEMPTS) {
          return true;
        }
        continue;
      }
      if (isTerminalStatus(run.status) && subagentStore.state.eventsDoneByRun[id] !== true) {
        return true;
      }
    }
    return false;
  }

  function teamFilterParam(): string | undefined {
    const f = siderTabs.state.teamFilter;
    return f ? String(f) : undefined;
  }

  /** 已打开但详情还没回来（在飞或仍可重试）的新开 run：目录刷新时保护其页签不被误剪 */
  function pendingDetailIds(): string[] {
    return subagentStore.state.openedRunIds.filter(
      (id) => !subagentStore.findRun(id) && (inFlightDetail.has(id) || (detailFailures[id] ?? 0) < DETAIL_MAX_ATTEMPTS)
    );
  }

  async function fetchDirectory(tid: string, mine: number): Promise<void> {
    if (inFlightDir) {
      return;
    }
    inFlightDir = true;
    try {
      const prevEnded = subagentStore.state.ended.slice();
      const teamRunId = teamFilterParam();
      const dir = await getSubagentRuns({
        threadId: tid,
        ...(teamRunId ? { teamRunId } : {}),
        group: 'all',
        page: 1,
        pageSize: subagentStore.state.pageSize || 20
      });
      if (disposed || mine !== epoch) {
        return;
      }
      // 已加载过多页 ended（或打开过老 run 补了详情）时，先把首屏与旧页合成完整列表，再统一剪页签：
      // 否则首屏里没有第 2 页以后的已打开子会话，pruneDeadTabs 会把它误关。
      const firstRunning = Array.isArray(dir?.running) ? dir.running.filter(Boolean) : [];
      const firstEnded = Array.isArray(dir?.ended) ? dir.ended.filter(Boolean) : [];
      const pageSize = subagentStore.state.pageSize || 20;
      const prevTotal = subagentStore.state.endedTotal;
      const seen = new Set([...firstRunning, ...firstEnded].map((r) => r.runId));
      const total = typeof dir?.endedTotal === 'number' ? dir.endedTotal : null;
      // 已加载多页 ended 时不能只按条数截断旧 extras：服务端删除中间行后只靠数量会把被删 run
      // 留在本地、把仍存活的尾部 run 裁掉。首屏身份或总数变化时按身份重拉已加载页，用服务端
      // 当前页集合替换 extras；未变化才沿用旧 extras（仍截至「总数 - 首屏条数」防越界扩张）。
      const prevFirstIds = prevEnded.slice(0, firstEnded.length).map((r) => r.runId);
      const firstPageChanged = firstEnded.some((r, i) => r.runId !== prevFirstIds[i]);
      const totalChanged = prevEnded.length > 0 && total != null && total !== prevTotal;
      let extra: RunVo[] = [];
      if (prevEnded.length > pageSize && (firstPageChanged || totalChanged)) {
        const loadedPages = Math.ceil(prevEnded.length / pageSize);
        const totalPages = total == null
          ? loadedPages
          : Math.max(1, Math.ceil(Math.min(prevEnded.length, total) / pageSize));
        const pageCount = Math.min(loadedPages, totalPages);
        for (let p = 2; p <= pageCount; p++) {
          const pageDir = await getSubagentRuns({ threadId: tid, ...(teamRunId ? { teamRunId } : {}), group: 'ended', page: p, pageSize });
          if (disposed || mine !== epoch) {
            return;
          }
          const pageRows = Array.isArray(pageDir?.ended) ? pageDir.ended.filter(Boolean) : [];
          for (const r of pageRows) {
            if (r && r.runId && !seen.has(r.runId)) {
              seen.add(r.runId);
              extra.push(r);
            }
          }
          if (pageRows.length < pageSize) {
            break;
          }
        }
      } else {
        const extraCap = total == null ? Number.MAX_SAFE_INTEGER : Math.max(0, total - firstEnded.length);
        extra = prevEnded.filter((r) => r && r.runId && !seen.has(r.runId)).slice(0, extraCap);
      }
      const ended = [...firstEnded, ...extra];
      const hasMoreEnded = total != null ? ended.length < total : !!dir?.hasMoreEnded;
      subagentStore.applyDirectory(
        {
          ...dir,
          running: firstRunning,
          ended,
          hasMoreEnded
        },
        { pendingDetailIds: pendingDetailIds() }
      );
    } catch (e) {
      if (disposed || mine !== epoch) {
        return;
      }
      subagentStore.setLoadError(errorText(e));
    } finally {
      if (mine === epoch) {
        inFlightDir = false;
      }
    }
  }

  async function ensureRunDetail(id: string, tid: string, mine: number): Promise<void> {
    if (subagentStore.findRun(id) || inFlightDetail.has(id)) {
      return;
    }
    inFlightDetail.add(id);
    try {
      const res = await getSubagentRuns({ threadId: tid, runId: id });
      if (disposed || mine !== epoch) {
        return;
      }
      const detail: RunVo | null | undefined = res?.detail;
      if (detail && detail.runId) {
        subagentStore.upsertRun(detail);
        detailFailures[id] = 0;
        subagentStore.clearDetailError(id);
        return;
      }
      const list: RunVo[] = [...(Array.isArray(res?.running) ? res.running : []), ...(Array.isArray(res?.ended) ? res.ended : [])];
      const hit = list.find((r) => r && r.runId === id);
      if (hit) {
        subagentStore.upsertRun(hit);
        detailFailures[id] = 0;
        subagentStore.clearDetailError(id);
      } else {
        detailFailures[id] = (detailFailures[id] ?? 0) + 1;
        subagentStore.setDetailError(id, '子会话详情暂不可用');
      }
    } catch (e) {
      detailFailures[id] = (detailFailures[id] ?? 0) + 1;
      // 静默：保留现状，本轮轮询继续按次数重试，用户手动刷新也会重置计数
      subagentStore.setDetailError(id, errorText(e));
    } finally {
      inFlightDetail.delete(id);
    }
  }

  async function fetchEventsFor(id: string, tid: string, mine: number): Promise<void> {
    if (!id || inFlightEvents.has(id)) {
      return;
    }
    const done = subagentStore.state.eventsDoneByRun[id] === true;
    const status = subagentStore.state.eventsStatusByRun[id];
    if (done && status === 'ok') {
      return;
    }
    inFlightEvents.add(id);
    try {
      const afterSeq = subagentStore.state.eventsLastSeqByRun[id] ?? 0;
      const res = await getSubagentRunEvents(id, { threadId: tid, afterSeq, limit: EVENTS_PAGE_LIMIT });
      if (disposed || mine !== epoch) {
        return;
      }
      const incomingCount = Array.isArray(res?.events) ? res.events.length : 0;
      const nowRun = subagentStore.findRun(id);
      const terminal = isTerminalStatus(nowRun?.status ?? res?.status ?? '');
      let done = false;
      if (!terminal) {
        terminalPolls[id] = 0;
      } else if (incomingCount >= EVENTS_PAGE_LIMIT) {
        // 满页说明后面还有：继续按 afterSeq 分页，不把终态当“事件已拉完”
        terminalPolls[id] = 0;
      } else if (incomingCount > 0) {
        // 终态后还取到了新事件：再等一轮确认没有迟到事件落库，才允许收口
        terminalPolls[id] = 1;
      } else {
        // 终态且本次无新事件（或已读空页）：连续两轮空才收口，防终态写库与尾事件之间的竞态
        terminalPolls[id] = (terminalPolls[id] ?? 0) + 1;
        done = terminalPolls[id] >= 2;
      }
      subagentStore.applyEvents(id, { ...res, done });
    } catch {
      if (disposed || mine !== epoch) {
        return;
      }
      // 失败不计入终态稳定轮次：自动轮询会继续重试，手动刷新会重置计数
      subagentStore.applyEventsError(id, '事件加载失败');
    } finally {
      inFlightEvents.delete(id);
    }
  }

  async function fetchOpenedEvents(tid: string, mine: number): Promise<void> {
    const opened = subagentStore.state.openedRunIds.slice();
    for (const id of opened) {
      if (disposed || mine !== epoch) {
        return;
      }
      if (!subagentStore.findRun(id)) {
        await ensureRunDetail(id, tid, mine);
      }
      await fetchEventsFor(id, tid, mine);
    }
  }

  async function pollCycle(): Promise<void> {
    const tid = getThreadId();
    if (!tid || disposed) {
      return;
    }
    const mine = epoch;
    await fetchDirectory(tid, mine);
    if (disposed || mine !== epoch) {
      return;
    }
    await fetchOpenedEvents(tid, mine);
    if (disposed || mine !== epoch) {
      return;
    }
    schedule(hasMoreWork() ? 1000 : null);
  }

  /** 打开页签时补一次：不在列表里的老 run 先单查详情，再增量拉事件 */
  async function fetchNewlyOpened(): Promise<void> {
    const tid = getThreadId();
    if (!tid || disposed) {
      return;
    }
    const mine = epoch;
    for (const id of subagentStore.state.openedRunIds.slice()) {
      if (disposed || mine !== epoch) {
        return;
      }
      await ensureRunDetail(id, tid, mine);
      await fetchEventsFor(id, tid, mine);
    }
    if (hasMoreWork() && !timer) {
      schedule(1000);
    }
  }

  function syncThread(): void {
    const next = getThreadId();
    if (next === currentThread) {
      return;
    }
    currentThread = next;
    epoch += 1;
    clearTimer();
    inFlightDir = false;
    inFlightMore = false;
    inFlightEvents.clear();
    inFlightDetail.clear();
    terminalPolls = {};
    detailFailures = {};
    loadedEndedPage = 1;
    siderTabs.reset();
    currentTeamFilter = siderTabs.state.teamFilter;
    subagentStore.setThread(next);
    if (!next) {
      return;
    }
    // 换到新线程时目录还是空的，首轮返回前让目录页显示加载中；同线程重挂载时 store 里还留着上一趟的列表，不盖住它们
    // （轮询刷新不置 loading，避免每秒闪）
    if (!subagentStore.state.loaded) {
      subagentStore.setLoading(true);
    }
    void pollCycle();
  }

  function refresh(): void {
    if (!currentThread || disposed) {
      return;
    }
    clearTimer();
    for (const id of subagentStore.state.openedRunIds) {
      terminalPolls[id] = 0;
      detailFailures[id] = 0;
      subagentStore.clearDetailError(id);
      subagentStore.markEventsPending(id);
    }
    void pollCycle();
  }

  /** 目录错误条上的「重试」：先清掉旧错误并置为加载中（setLoading(true) 会清 loadError），再重新读取。
   * 目录面板只要在加载中且没有错误条就画「加载中」块，所以目录里已有旧列表时点重试，旧列表会先换成加载提示，
   * 请求回来再换成新列表（失败时旧列表和错误条一起回来）。
   * 不并进 refresh()：refresh() 还被「派出子智能体后唤醒轮询」「停止后刷新」「专家团状态变化」复用，
   * 在那里置 loading 会每次把「再显示」展开的条数收回去，列表为空时还会闪「加载中」 */
  function retryDirectory(): void {
    if (!currentThread || disposed) {
      return;
    }
    subagentStore.setLoading(true);
    refresh();
  }

  async function loadMoreEnded(): Promise<void> {
    const tid = getThreadId();
    if (!tid || disposed || inFlightMore) {
      return;
    }
    inFlightMore = true;
    const mine = epoch;
    const nextPage = loadedEndedPage + 1;
    const teamRunId = teamFilterParam();
    try {
      const dir = await getSubagentRuns({
        threadId: tid,
        ...(teamRunId ? { teamRunId } : {}),
        group: 'ended',
        page: nextPage,
        pageSize: subagentStore.state.pageSize || 20
      });
      if (disposed || mine !== epoch) {
        return;
      }
      subagentStore.applyDirectory(
        {
          running: [],
          ended: Array.isArray(dir?.ended) ? dir.ended : [],
          endedTotal: dir?.endedTotal,
          hasMoreEnded: !!dir?.hasMoreEnded,
          page: nextPage,
          pageSize: dir?.pageSize ?? subagentStore.state.pageSize ?? 20
        },
        { appendEnded: true, keepRunning: true, pendingDetailIds: pendingDetailIds() }
      );
      loadedEndedPage = nextPage;
    } catch (e) {
      if (disposed || mine !== epoch) {
        return;
      }
      subagentStore.setLoadError(errorText(e));
    } finally {
      if (mine === epoch) {
        inFlightMore = false;
      }
    }
  }

  function onVisibilityChange(): void {
    if (disposed || !currentThread) {
      return;
    }
    if (isHidden()) {
      clearTimer();
      return;
    }
    if (hasMoreWork()) {
      clearTimer();
      void pollCycle();
    }
  }

  const stopThreadWatch = watch(
    () => getThreadId(),
    () => syncThread(),
    { immediate: true }
  );
  const stopOpenedWatch = watch(
    () => subagentStore.state.openedRunIds.join('|'),
    () => void fetchNewlyOpened()
  );
  // 专家团过滤切换（进入/退出团会话或切换当前团）时按服务端 teamRunId 重新拉目录
  const stopTeamFilterWatch = watch(
    () => siderTabs.state.teamFilter,
    (next) => {
      const norm = next ? String(next) : null;
      if (norm === currentTeamFilter) {
        return;
      }
      currentTeamFilter = norm;
      if (!currentThread || disposed) {
        return;
      }
      epoch += 1;
      clearTimer();
      inFlightDir = false;
      inFlightMore = false;
      inFlightEvents.clear();
      inFlightDetail.clear();
      terminalPolls = {};
      detailFailures = {};
      loadedEndedPage = 1;
      subagentStore.setLoading(true);
      void pollCycle();
    }
  );

  if (typeof document !== 'undefined') {
    document.addEventListener('visibilitychange', onVisibilityChange);
  }
  subagentStore.registerRefreshHandler(refresh);

  onBeforeUnmount(() => {
    disposed = true;
    clearTimer();
    stopThreadWatch();
    stopOpenedWatch();
    stopTeamFilterWatch();
    if (typeof document !== 'undefined') {
      document.removeEventListener('visibilitychange', onVisibilityChange);
    }
    subagentStore.registerRefreshHandler(null);
    // 请求还在飞时卸载：结果会被丢弃（disposed），把本实例置上的「加载中」收回去，别在共享 store 里留一个永远收不回的 true（终版补审回修）
    subagentStore.setLoading(false);
  });

  return { refresh, retryDirectory, loadMoreEnded };
}

function errorText(e: unknown): string {
  const msg = (e as { message?: unknown } | null)?.message;
  return typeof msg === 'string' && msg.trim() ? msg.trim() : '加载失败';
}
