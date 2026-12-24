/**
 * 右栏顶层页签模型（WP-E，独立于 filePanel.ts）。
 *
 * 主页签：文件 / 审查（内部仍由 FilePanel 负责）→ 子智能体目录（≥768px）→
 * 每个打开的子会话一个只读页签（同一 run 只开一个、可关闭、不做最近关闭）。
 * 打开的子会话 runId 存在 subagentStore.state.openedRunIds；本模块只管理激活键与标签，
 * 并且打开的 run 失效时由 store 剪枝通知本模块回落激活页签。
 */
import { reactive } from 'vue';
import { subagentStore } from './subagentStore';
import type { SidePaneTab } from './subagentTypes';

export type SideTabKind = 'files' | 'review' | 'directory' | 'child';

export interface SidePaneTabState {
  /** 激活页签键：files / review / directory / child:<runId> */
  active: string;
  /** 子会话页签显示名（runId → 名称） */
  labels: Record<string, string>;
  /** 专家团（第三期 W4）：目录只显示本次开团记录的成员（teamRunId）；null = 不过滤（普通会话） */
  teamFilter: string | null;
}

export interface BuildSideTabsOptions {
  /** 是否显示「子智能体目录」页签（<768px 隐藏） */
  showDirectory?: boolean;
  labels?: Record<string, string>;
}

export function buildSideTabs(openedRunIds: string[], opts?: BuildSideTabsOptions): SidePaneTab[] {
  const showDirectory = opts?.showDirectory !== false;
  const labels = opts?.labels ?? {};
  const tabs: SidePaneTab[] = [
    { key: 'files', kind: 'files', label: '文件', closable: false },
    { key: 'review', kind: 'review', label: '审查', closable: false }
  ];
  if (showDirectory) {
    tabs.push({ key: 'directory', kind: 'directory', label: '子智能体目录', closable: false });
  }
  const seen = new Set<string>();
  for (const id of openedRunIds ?? []) {
    if (!id || seen.has(id)) {
      continue;
    }
    seen.add(id);
    tabs.push({
      key: `child:${id}`,
      kind: 'child',
      label: labels[id] || '子智能体',
      closable: true,
      runId: id
    });
  }
  return tabs;
}

/** 关闭子体页签后的激活回落：前一个相邻子体页签，没有则回文件页签 */
export function nextActiveAfterClose(activeKey: string, closedRunId: string, order: string[]): string {
  if (activeKey !== `child:${closedRunId}`) {
    return activeKey;
  }
  const idx = order.indexOf(closedRunId);
  if (idx > 0) {
    return `child:${order[idx - 1]}`;
  }
  return 'files';
}

/** 目录页签隐藏（<768px）且当前正停在目录页签时回落到文件页签 */
export function replaceActiveIfHidden(activeKey: string, showDirectory: boolean): string {
  return activeKey === 'directory' && !showDirectory ? 'files' : activeKey;
}

function createSiderTabs() {
  const state = reactive<SidePaneTabState>({ active: 'files', labels: {}, teamFilter: null });

  function reset(): void {
    state.active = 'files';
    state.labels = {};
    state.teamFilter = null;
  }

  /** 专家团会话：目录只显示该开团记录的成员；传空清掉过滤（普通会话恢复全量） */
  function setTeamFilter(teamRunId: string | null | undefined): void {
    state.teamFilter = teamRunId ? String(teamRunId) : null;
  }

  function show(key: string): void {
    state.active = key || 'files';
  }

  function openChild(runId: string, opts?: { label?: string }): void {
    if (!runId) {
      return;
    }
    subagentStore.openChildTab(runId);
    if (opts?.label) {
      state.labels = { ...state.labels, [runId]: opts.label };
    }
    state.active = `child:${runId}`;
  }

  function showChild(runId: string, opts?: { label?: string }): void {
    openChild(runId, opts);
  }

  function closeChild(runId: string): void {
    if (!runId) {
      return;
    }
    if (state.active === `child:${runId}`) {
      state.active = nextActiveAfterClose(state.active, runId, subagentStore.state.openedRunIds.slice());
    }
    subagentStore.closeChildTab(runId);
    if (state.labels[runId] !== undefined) {
      const next = { ...state.labels };
      delete next[runId];
      state.labels = next;
    }
  }

  /** 打开列表变化后校验激活页签：已失效的子体页签回落到文件页签 */
  function pruneTo(openedRunIds: string[]): void {
    if (!state.active.startsWith('child:')) {
      return;
    }
    const id = state.active.slice('child:'.length);
    if (!(openedRunIds ?? []).includes(id)) {
      state.active = 'files';
    }
  }

  return { state, reset, show, openChild, showChild, closeChild, pruneTo, setTeamFilter };
}

export const siderTabs = createSiderTabs();

// store 剪枝 / 切线程清空 openedRunIds 时同步回落激活页签
subagentStore.subscribeOpenedRunIds((opened) => {
  siderTabs.pruneTo(opened);
});
