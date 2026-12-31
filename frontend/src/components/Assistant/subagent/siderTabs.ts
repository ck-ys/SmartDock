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

/** Q10-10/11：在原有 files/review/directory/child 之外，增加多开文件页签、计划目录与计划详情页签 */
export type SideTabKind = 'files' | 'review' | 'directory' | 'child' | 'file' | 'plans' | 'plan';

export interface OpenFileTab {
  path: string;
  version: number | null;
  label: string;
}

export interface OpenPlanTab {
  planKey: string;
  label: string;
}

/** 右栏页签条目（subagentTypes.SidePaneTab 不在本批改动边界内，这里用扩展类型承载新页签字段） */
export interface SideTabEntry {
  key: string;
  kind: SideTabKind;
  runId?: string;
  label: string;
  closable: boolean;
  path?: string;
  version?: number | null;
  planKey?: string;
}

export interface SidePaneTabState {
  /** 激活页签键：files / review / directory / plans / file:<path> / plan:<planKey> / child:<runId> */
  active: string;
  /** 子会话页签显示名（runId → 名称） */
  labels: Record<string, string>;
  /** 专家团（第三期 W4）：目录只显示本次开团记录的成员（teamRunId）；null = 不过滤（普通会话） */
  teamFilter: string | null;
  /** 多开的文件页签（按打开顺序；同路径只开一个） */
  fileTabs: OpenFileTab[];
  /** 打开的计划详情页签（同 planKey 只开一个） */
  planTabs: OpenPlanTab[];
  /** 进入子会话/计划详情前用户正在看的非子会话页签（Q10-23 关闭回落用） */
  lastNonChildActive: string;
}

export interface BuildSideTabsOptions {
  /** 是否显示「子智能体目录」页签（<768px 隐藏） */
  showDirectory?: boolean;
  labels?: Record<string, string>;
  /** 会话里有计划时显示「计划」目录页签 */
  showPlans?: boolean;
  fileTabs?: OpenFileTab[];
  planTabs?: OpenPlanTab[];
}

/** 文件页签显示名：取路径最后一段，空路径兜底 */
export function fileTabLabel(path: string): string {
  const raw = String(path || '').trim();
  if (!raw) return '文件';
  const parts = raw.split(/[\\/]/).filter(Boolean);
  return parts[parts.length - 1] || raw;
}

export function buildSideTabs(openedRunIds: string[], opts?: BuildSideTabsOptions): SideTabEntry[] {
  const showDirectory = opts?.showDirectory !== false;
  const labels = opts?.labels ?? {};
  const tabs: SideTabEntry[] = [
    { key: 'files', kind: 'files', label: '文件', closable: false }
  ];
  for (const f of opts?.fileTabs ?? []) {
    if (!f?.path) continue;
    tabs.push({
      key: `file:${f.path}`,
      kind: 'file',
      label: f.label || fileTabLabel(f.path),
      closable: true,
      path: f.path,
      version: f.version ?? null
    });
  }
  tabs.push({ key: 'review', kind: 'review', label: '审查', closable: false });
  if (opts?.showPlans) {
    tabs.push({ key: 'plans', kind: 'plans', label: '计划', closable: false });
  }
  for (const p of opts?.planTabs ?? []) {
    if (!p?.planKey) continue;
    tabs.push({
      key: `plan:${p.planKey}`,
      kind: 'plan',
      label: p.label || '计划',
      closable: true,
      planKey: p.planKey
    });
  }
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

/**
 * 关闭子体页签后的激活回落：
 * - 用户先看过某个非子会话页签（审查/文件/计划/目录…）则回落到那里（Q10-23）；
 * - 否则沿用旧行为：前一个相邻子体页签，没有则回文件页签。
 */
export function nextActiveAfterClose(
  activeKey: string,
  closedRunId: string,
  order: string[],
  lastNonChild?: string
): string {
  if (activeKey !== `child:${closedRunId}`) {
    return activeKey;
  }
  if (lastNonChild && !lastNonChild.startsWith('child:')) {
    return lastNonChild;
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
  const state = reactive<SidePaneTabState>({
    active: 'files',
    labels: {},
    teamFilter: null,
    fileTabs: [],
    planTabs: [],
    lastNonChildActive: ''
  });

  function reset(): void {
    state.active = 'files';
    state.labels = {};
    state.teamFilter = null;
    state.fileTabs = [];
    state.planTabs = [];
    state.lastNonChildActive = '';
  }

  /** 专家团会话：目录只显示该开团记录的成员；传空清掉过滤（普通会话恢复全量） */
  function setTeamFilter(teamRunId: string | null | undefined): void {
    state.teamFilter = teamRunId ? String(teamRunId) : null;
  }

  function show(key: string): void {
    const next = key || 'files';
    state.active = next;
    if (next !== 'child:' && !next.startsWith('child:')) {
      state.lastNonChildActive = next;
    }
  }

  /** Q10-10：打开/聚焦文件页签（同路径复用，不顶掉其它文件页签） */
  function openFile(path: string, opts?: { version?: number | null; label?: string }): string {
    const p = String(path || '').trim();
    if (!p) return state.active;
    const key = `file:${p}`;
    const idx = state.fileTabs.findIndex((t) => t.path === p);
    const version = opts && opts.version !== undefined ? opts.version : idx >= 0 ? state.fileTabs[idx].version : null;
    const label = opts?.label?.trim() || (idx >= 0 ? state.fileTabs[idx].label : '') || fileTabLabel(p);
    if (idx >= 0) {
      state.fileTabs[idx] = { ...state.fileTabs[idx], version, label };
    } else {
      state.fileTabs.push({ path: p, version, label });
    }
    state.active = key;
    return key;
  }

  /** Q10-10：关闭文件页签；当前页签被关时先回落相邻文件页签，没有则回之前看的非子会话页签/文件 */
  function closeFileTab(keyOrPath: string): void {
    const raw = String(keyOrPath || '');
    const p = raw.startsWith('file:') ? raw.slice(5) : raw;
    const idx = state.fileTabs.findIndex((t) => t.path === p);
    if (idx < 0) return;
    const key = `file:${p}`;
    const wasActive = state.active === key;
    state.fileTabs.splice(idx, 1);
    if (!wasActive) return;
    if (state.fileTabs.length > 0) {
      const fallback = state.fileTabs[Math.max(0, idx - 1)] || state.fileTabs[0];
      state.active = `file:${fallback.path}`;
      return;
    }
    const prev = state.lastNonChildActive;
    state.active = prev && !prev.startsWith('file:') && !prev.startsWith('child:') ? prev : 'files';
  }

  /** Q10-11：打开/聚焦计划详情页签（同 planKey 复用） */
  function openPlan(planKey: string, opts?: { label?: string }): string {
    const pk = String(planKey || '').trim();
    if (!pk) return state.active;
    const key = `plan:${pk}`;
    const idx = state.planTabs.findIndex((t) => t.planKey === pk);
    const label = opts?.label?.trim() || (idx >= 0 ? state.planTabs[idx].label : '') || '计划';
    if (idx >= 0) {
      state.planTabs[idx] = { ...state.planTabs[idx], label };
    } else {
      state.planTabs.push({ planKey: pk, label });
    }
    state.active = key;
    return key;
  }

  /** Q10-11：关闭计划详情页签；当前页签被关时回落之前看的页签（通常是计划目录） */
  function closePlanTab(keyOrPlanKey: string): void {
    const raw = String(keyOrPlanKey || '');
    const pk = raw.startsWith('plan:') ? raw.slice(5) : raw;
    const idx = state.planTabs.findIndex((t) => t.planKey === pk);
    if (idx < 0) return;
    const key = `plan:${pk}`;
    const wasActive = state.active === key;
    state.planTabs.splice(idx, 1);
    if (!wasActive) return;
    const prev = state.lastNonChildActive;
    state.active = prev && !prev.startsWith('plan:') && !prev.startsWith('child:') ? prev : 'plans';
  }

  function openChild(runId: string, opts?: { label?: string }): void {
    if (!runId) {
      return;
    }
    if (state.active.startsWith('file:') || state.active.startsWith('plan:')) {
      state.lastNonChildActive = state.active;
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
      state.active = nextActiveAfterClose(
        state.active,
        runId,
        subagentStore.state.openedRunIds.slice(),
        state.lastNonChildActive
      );
    }
    subagentStore.closeChildTab(runId);
    if (state.labels[runId] !== undefined) {
      const next = { ...state.labels };
      delete next[runId];
      state.labels = next;
    }
  }

  /** 打开列表变化后校验激活页签：已失效的子体页签回落到之前看的页签/文件页签 */
  function pruneTo(openedRunIds: string[]): void {
    if (!state.active.startsWith('child:')) {
      return;
    }
    const id = state.active.slice('child:'.length);
    if (!(openedRunIds ?? []).includes(id)) {
      const prev = state.lastNonChildActive;
      state.active = prev && !prev.startsWith('child:') ? prev : 'files';
    }
  }

  return {
    state,
    reset,
    show,
    openFile,
    closeFileTab,
    openPlan,
    closePlanTab,
    openChild,
    showChild,
    closeChild,
    pruneTo,
    setTeamFilter
  };
}

export const siderTabs = createSiderTabs();

// store 剪枝 / 切线程清空 openedRunIds 时同步回落激活页签
subagentStore.subscribeOpenedRunIds((opened) => {
  siderTabs.pruneTo(opened);
});
