/**
 * 「加载更早的消息」（G11，2026-12-01 查漏板）。
 *
 * 长会话只载入尾部 100 条——记下当前会话与首屏问题行，顶部按钮按最早一条 id 向前翻一页并前插重放。
 * 抽屉（AssistantDrawer）与全屏工作台（AssistantWorkspace）共用这一份。
 * 2026-12-03 合一：此前两处各一份逐字相同的 82 行，两轮多审的回修都改了两遍。
 * 宿主能力全部从 deps 注入，模块本身可以单测（守卫逐条钉在 useEarlierMessages.test.ts）。
 */
import { ref } from 'vue';
import { listMessages, type AssistantRunIssue } from '@/api/smartdock/assistant';
import { pushToast } from './toastStore';

export type HistoryRow = { id?: number | string; role: string; content: string; totalTokens?: number; endReason?: string | null };

/** 宿主要提供的东西：助手单例的 state 与三个历史方法、外加可换的拉取函数（测试注入） */
export interface EarlierMessagesDeps {
  /** 当前会话号 / 是否在生成 / 排队（助手单例的 state，保持同一引用） */
  state: { threadId: string; sending: boolean; queue: unknown[] };
  /** 翻页会丢的内存态：待回答的计划卡 / 已点但还没发出的决策（useAssistant.hasVolatilePlanState） */
  hasVolatilePlanState: () => boolean;
  /** 回放历史（useAssistant.rebuildFromHistory） */
  rebuildFromHistory: (list: HistoryRow[], threadId: string | undefined, issues: AssistantRunIssue[], convId?: string | null) => void;
  /** 当前历史镜像里最早一条的 id（useAssistant.earliestHistoryId） */
  earliestHistoryId: (convId?: string | null) => number | string | null;
  /** 把更早一页并到历史前部并整体重放（useAssistant.prependEarlierHistory） */
  prependEarlierHistory: (older: HistoryRow[], issues?: AssistantRunIssue[]) => void;
  /** 拉更早一页；默认走 listMessages（beforeId 游标） */
  fetchEarlier?: (convId: number | string, opts: { limit: number; beforeId: number | string }) => Promise<unknown>;
}

export function useEarlierMessages(deps: EarlierMessagesDeps) {
  const { state } = deps;
  const fetchEarlier = deps.fetchEarlier ?? listMessages;
  const curConvId = ref<number | string | null>(null);
  const earlierBusy = ref(false);
  const hasEarlier = ref(false);
  const lastIssues = ref<AssistantRunIssue[]>([]);
  /** 当前会话已经翻出来的更早几页（时间序）。同一会话重开时并回去，不让尾部重放把它们冲掉 */
  let mergedEarlier: HistoryRow[] = [];

  /** 新会话：清掉「更早」游标（新会话没有历史可翻） */
  function resetEarlierState() {
    curConvId.value = null;
    hasEarlier.value = false;
    lastIssues.value = [];
    mergedEarlier = [];
  }

  /** 回放历史并同步「更早」游标：首屏满 100 条且首行有 id 才认为可能还有更早的 */
  function applyHistory(list: HistoryRow[], threadId: string | undefined, issues: AssistantRunIssue[], convId: number | string | null) {
    // 2026-12-03（实验库量测抓到）：清单里再点一次当前会话，宿主会重拉尾部并整体重放——
    // 在途或已翻出的更早页被静默冲掉（量测脚本「按钮一出现就点」第一次就撞上）。
    // 同一会话重开时把已翻出的几页并回尾部前面：更早页的 id 全在旧尾部首条之前，而重开取的是最新 100 条，
    // 起点只会后移，两边不会重叠，直接拼接。
    const sameConv = convId !== null && curConvId.value !== null && String(curConvId.value) === String(convId);
    let rows = list;
    if (sameConv && mergedEarlier.length > 0) {
      rows = [...mergedEarlier, ...list];
    } else if (!sameConv) {
      mergedEarlier = [];
    }
    lastIssues.value = issues;
    curConvId.value = convId;
    hasEarlier.value = rows.length >= 100 && rows[0]?.id !== undefined && rows[0]?.id !== null;
    deps.rebuildFromHistory(rows, threadId, issues, convId === null ? null : String(convId));
    // G11（2026-12-02 多审 dsflash P2）：恰好 100 条时先探 1 条——没有更早的就收起入口
    const first = rows[0]?.id;
    if (hasEarlier.value && convId !== null && first !== undefined && first !== null) {
      void probeHasEarlier(convId, first);
    }
  }

  /** G11：探测「恰好一页」之外是否还有更早的消息，避免点出一个空回执 */
  async function probeHasEarlier(convId: number | string, firstId: number | string) {
    try {
      const res = await fetchEarlier(convId, { limit: 1, beforeId: firstId });
      const rows = ((res as unknown as { data?: HistoryRow[] })?.data ?? []) as HistoryRow[];
      // 代数守卫：期间切了会话或已翻过页（earliest 已变）就作废
      if (curConvId.value !== convId || String(deps.earliestHistoryId(String(convId))) !== String(firstId)) {
        return;
      }
      hasEarlier.value = rows.length > 0;
    } catch {
      /* 探测失败保持原判断，用户点了由 loadEarlier 的回执兜底 */
    }
  }

  /** G11（2026-12-01 多审 P1）：翻页会把整段历史重放一遍（重建回合、清队列/计划卡内存态）——
   *  有排队消息、待回答的计划卡、或点了确认还没发出去的决策时不许翻（这些会真被清掉）。
   *  2026-12-02 多审（dspro P1）：已确认/已取消的卡不再算「忙」——旧口径下确认过一次的计划卡
   *  会让「加载更早」永久提示忙。 */
  function hasLiveAssistantState(): boolean {
    if (state.queue.length > 0) {
      return true;
    }
    return deps.hasVolatilePlanState();
  }

  /** G11：向前翻一页（100 条）并前插重放；失败/翻空都有明确回执，不静默 */
  async function loadEarlier() {
    if (earlierBusy.value) {
      return;
    }
    const convId = curConvId.value;
    const tid = state.threadId;
    const firstId = deps.earliestHistoryId(convId === null ? null : String(convId));
    if (convId === null || firstId === null) {
      return;
    }
    if (state.sending) {
      pushToast('回答生成中，稍后再加载更早的消息', 'info');
      return;
    }
    if (hasLiveAssistantState()) {
      pushToast('先把计划卡处理完或等排队消息发完，再加载更早的消息', 'info');
      return;
    }
    earlierBusy.value = true;
    try {
      const res = await fetchEarlier(convId, { limit: 100, beforeId: firstId });
      // 2026-12-02 多审（glm54/dspro P1）：await 期间会话可能已切走/又开了一轮/又翻过页——
      // 旧会话的这一页绝不能并进当前画面（重放会按当前会话整体重写，旧会话内容就串进新会话）。
      if (
        state.threadId !== tid ||
        curConvId.value !== convId ||
        state.sending ||
        hasLiveAssistantState() ||
        String(deps.earliestHistoryId(String(convId))) !== String(firstId)
      ) {
        pushToast('会话状态已变化，这次加载更早的消息已丢弃', 'info');
        return;
      }
      const older = ((res as unknown as { data?: HistoryRow[] })?.data ?? []) as HistoryRow[];
      if (older.length === 0) {
        hasEarlier.value = false;
        pushToast('没有更早的消息了', 'info');
        return;
      }
      deps.prependEarlierHistory(older, lastIssues.value);
      mergedEarlier = [...older, ...mergedEarlier];
      hasEarlier.value = older.length >= 100;
    } catch {
      pushToast('更早的消息加载失败，稍后再试', 'err');
    } finally {
      earlierBusy.value = false;
    }
  }

  return { curConvId, earlierBusy, hasEarlier, lastIssues, resetEarlierState, applyHistory, probeHasEarlier, hasLiveAssistantState, loadEarlier };
}
