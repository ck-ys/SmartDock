/**
 * 自动化「因模块关闭暂停」的前端口径（平台转向 STEP 3 · B2 联动）。
 *
 * 后端事实（AssistantAutomationService）：引用了已关模块的自动化，只会在**到点那一刻**
 * 被标上 pausedByModule（排程跳过、不计失败、通知 owner 一次）；enabled 仍是用户的原设置。
 * 模块重开后由每分钟一次的扫描清掉标记（手动「立即运行」也会顺手清）。
 *
 * 所以前端不能只认那个标记——关了模块到下次到点之间可能隔一整天，这段时间卡片照写
 * 「下次 …」是在骗人。这里的口径：**它用过的模块里有一个现在关着，就按「已暂停」显示**，
 * 不管后端标没标；标记有、模块也已重开，是「恢复中」（等扫描，一分钟内）。
 * 只算「卡片该怎么说、按钮能不能点、筛选怎么归档」，不发请求。
 */
import type { AutomationRow } from '@/api/smartdock/assistant/automation';
import { MODULE_LABELS } from '@/api/smartdock/module/moduleMeta';

export interface ScheduleLine {
  text: string;
  /** 悬停说明；没有就空串 */
  title: string;
  /** 需要提醒注意的（模块还关着） */
  warn: boolean;
}

/** 某个模块现在开没开（页面传模块目录的现判，别的标签页刚改过也跟得上） */
export type ModuleOpen = (moduleKey: string) => boolean;

/**
 * 把模块目录的 store 包成「某个模块现在开没开」的现判函数。
 *
 * 目录还没读到时（首屏、或接口失败），store 里一条模块都没有，isEnabled 对谁都是 false——
 * 照它判就等于把所有用到模块的自动化都写成「已暂停」、还把「立即运行」禁掉。
 * 「不知道模块开没开」不等于「模块关着」：没读到之前一律按开着算，读到以后按目录现判
 * （真关着的，后端到点照样不跑，目录读到后卡片也会跟着改口）。
 */
export function moduleOpenOf(store: { loaded: boolean; isEnabled: (moduleKey: string) => boolean }): ModuleOpen {
  return (key) => store.loaded !== true || store.isEnabled(key);
}

/**
 * 现在挡住这条自动化的是哪个模块；null = 没被模块挡住。
 * 先认后端的标记，再看它用过的模块里有没有现在关着的（后端要到点才标，不能等它）。
 */
export function blockedModule(row: Pick<AutomationRow, 'pausedByModule' | 'usedModules'>, moduleOpen: ModuleOpen): string | null {
  const marked = row.pausedByModule;
  if (marked && !moduleOpen(marked)) return marked;
  const used = row.usedModules ?? [];
  return used.find((key) => !!key && !moduleOpen(key)) ?? null;
}

/** 后端标着暂停、模块却已重开：等每分钟一次的扫描清标记（这段时间值得继续静默刷新） */
export function resumePending(row: Pick<AutomationRow, 'pausedByModule'>, moduleOpen: ModuleOpen): boolean {
  return !!row.pausedByModule && moduleOpen(row.pausedByModule);
}

function labelOf(moduleKey: string): string {
  return (MODULE_LABELS as Record<string, string>)[moduleKey] ?? moduleKey;
}

/** 卡片「下次」那一行 */
export function scheduleLine(row: AutomationRow, moduleOpen: ModuleOpen): ScheduleLine {
  const blocked = blockedModule(row, moduleOpen);
  if (blocked) {
    const label = labelOf(blocked);
    return {
      text: `已暂停 · ${label}未开启`,
      title: `下次到点不会运行；在「业务模块」里打开「${label}」后自动恢复`,
      warn: true
    };
  }
  if (resumePending(row, moduleOpen)) {
    return {
      text: `${labelOf(row.pausedByModule as string)}已重开，一分钟内自动恢复`,
      title: '系统每分钟检查一次；点「立即运行」可以马上继续',
      warn: false
    };
  }
  if (row.enabled === '1' && row.nextRunAt) return { text: `下次 ${row.nextRunAt}`, title: '', warn: false };
  if (row.enabled !== '1') return { text: '已暂停', title: '', warn: false };
  return { text: '', title: '', warn: false };
}

/**
 * 五筛选互斥：ALL 全收；其余四个状态档按卡片徽标同优先级归档——
 * 暂停（用户关闭或被模块挡住）> 最近运行失败 / 成功 > 进行中（开着且未失败、未完成）。
 * 内置项与自建项同一优先级，一个任务只归一个状态筛选，徽标文字与所在筛选一致。
 */
export function matchesAutomationFilter(
  row: AutomationRow,
  key: 'ALL' | 'ENABLED' | 'SUCCESS' | 'PAUSED' | 'FAILED',
  moduleOpen: ModuleOpen
): boolean {
  if (key === 'ALL') return true;
  // 暂停优先级最高：一个任务只归一个状态筛选（关闭 / 被模块挡住时不再同时进已完成或失败）
  const paused = row.enabled !== '1' || blockedModule(row, moduleOpen) !== null;
  if (key === 'PAUSED') return paused;
  if (paused) return false;
  if (key === 'ENABLED') return row.lastStatus !== 'SUCCESS' && row.lastStatus !== 'FAILED';
  if (key === 'SUCCESS') return row.lastStatus === 'SUCCESS';
  if (key === 'FAILED') return row.lastStatus === 'FAILED';
  return true;
}

/** 状态徽标：被模块挡住或用户关闭的归「已暂停」（内置任务同样先判 enabled，关闭后不再写「已完成」） */
export function badgeOf(row: AutomationRow, moduleOpen: ModuleOpen): { text: string; cls: string } {
  if (blockedModule(row, moduleOpen) || row.enabled !== '1') return { text: '已暂停', cls: 'st-paused' };
  if (row.lastStatus === 'SUCCESS') return { text: '上次成功', cls: 'st-ok' };
  if (row.lastStatus === 'FAILED') return { text: '上次失败', cls: 'st-bad' };
  if (row.lastStatus === 'RUNNING') return { text: '运行中', cls: 'st-live' };
  if (row.lastStatus === 'MISSED') return { text: '错过', cls: 'st-warn' };
  return { text: '还没跑过', cls: 'st-none' };
}

/** 「立即运行」的前置闸：模块还关着就别让用户点了再吃一个报错 */
export function canRunNow(row: AutomationRow, moduleOpen: ModuleOpen): { ok: boolean; reason: string } {
  const blocked = blockedModule(row, moduleOpen);
  if (blocked) {
    return { ok: false, reason: `「${labelOf(blocked)}」模块未开启，打开后才能运行` };
  }
  return { ok: true, reason: '' };
}

/**
 * 下面两个给能力中心「自动化」节用：那边是清单不是卡片，徽标只分开着 / 停着。
 * 同一批数据的第二个出口——卡片说「已暂停 · X未开启」、这里还写「开着 · 下次 …」就是在骗人。
 */
export function capsBadgeOf(
  row: Pick<AutomationRow, 'enabled' | 'pausedByModule' | 'usedModules'>,
  moduleOpen: ModuleOpen
): { text: string; cls: 'on' | 'off' } {
  if (blockedModule(row, moduleOpen)) return { text: '已暂停', cls: 'off' };
  return row.enabled === '1' ? { text: '开着', cls: 'on' } : { text: '停着', cls: 'off' };
}

/** 那一行「下次」：口径同 scheduleLine；卡片留空的情况这里回退到清单原来的「内置任务 / 未排期」 */
export function capsNextOf(row: AutomationRow, moduleOpen: ModuleOpen): ScheduleLine {
  const line = scheduleLine(row, moduleOpen);
  if (line.text) return line;
  return { text: row.builtin === '1' ? '内置任务' : '未排期', title: '', warn: false };
}
