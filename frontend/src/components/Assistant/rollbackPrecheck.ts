/**
 * 回滚预检（三张板并行 Q4 ★ 案 1 / 契约 §1.6，2026-12-17）：只读计算 / 三组分类。
 *
 * 不发请求、不碰 Vue：调用方（TurnBlock）先只调只读 listWorkspaceFileVersions 取每路径历史版本，
 * 再把结果连同「被整理过的原路径」（filePanel.blockedPaths）一起传进来分类。
 *
 * 三组口径（板上写死，别改）：
 * - 可安全撤销：本轮改过的旧文件（created===false），当前最新版本严格等于 f.last.version，
 *   基线版 f.first.version - 1 仍在版本列表里，且不在 blockedPaths；
 * - 不能安全撤销：本轮之后又被改过 / 基线被清理（只保留最近 5 版）/ 本轮结果缺版本号（版本未知）/
 *   查版本失败 / 文件被改名·移动·删除（blockedPaths）/ 其它预检失败；版本未知归这一组，不藏进已忽略；
 * - 已忽略：本轮新建文件（created===true，不随回滚删除，需要手动删除）。
 *
 * 只要「不能安全撤销」非空，整批不写（canConfirm=false）。
 */
import type { TurnFileEntry } from './turnFiles';

export type RollbackPrecheckGroup = 'safe' | 'unsafe' | 'ignored';

export interface RollbackPrecheckItem {
  path: string;
  group: RollbackPrecheckGroup;
  /** 人话原因（弹窗原样显示） */
  reason: string;
  /** 本轮写入次数（成功步骤数） */
  writes: number;
  /** 本轮之后又被改了几版（能算则算；null=不知道/不相关） */
  laterVersions: number | null;
  /** 本轮开始前的基线版（= first.version - 1）；识别不出来为 null */
  baseVersion: number | null;
  /** 本轮最后一次写入的版本（restore 的 expectedVersion）；未知为 null */
  lastVersion: number | null;
  /** 本轮第一次写入的版本；未知为 null */
  firstVersion: number | null;
}

export interface RollbackPrecheckResult {
  safe: RollbackPrecheckItem[];
  unsafe: RollbackPrecheckItem[];
  ignored: RollbackPrecheckItem[];
  hasUnsafe: boolean;
  /** 仅当有可安全撤销项且没有不能安全撤销项时为 true */
  canConfirm: boolean;
}

export interface RollbackPrecheckInput {
  entries: TurnFileEntry[];
  /** 每个路径查到的历史版本；null=查版本失败；undefined=没查（按查版本失败处理） */
  versionsByPath?: Record<string, Array<{ version: number }> | null | undefined> | null;
  /** 被整理过的原路径 → 人话原因（已改名 / 已移动 / 已删除，无法回滚） */
  blockedPaths?: Record<string, string> | null;
}

function blockedReasonOf(path: string, blockedPaths?: Record<string, string> | null): string {
  const raw = blockedPaths?.[path];
  return typeof raw === 'string' && raw.trim() ? raw.trim() : '';
}

function versionNumber(v: unknown): number | null {
  const n = Number((v as { version?: unknown } | null)?.version);
  return Number.isFinite(n) && n > 0 ? n : null;
}

function latestVersionOf(versions: Array<{ version: number }> | null | undefined): number | null {
  if (!Array.isArray(versions) || versions.length === 0) {
    return null;
  }
  let latest: number | null = null;
  for (const v of versions) {
    const n = versionNumber(v);
    if (n !== null && (latest === null || n > latest)) {
      latest = n;
    }
  }
  return latest;
}

function hasVersion(versions: Array<{ version: number }>, target: number): boolean {
  return versions.some((v) => versionNumber(v) === target);
}

/**
 * 这个条目是否需要在预检阶段调用 listWorkspaceFileVersions：
 * 新建文件（已忽略）、被 blocked 的路径（原因优先，避免查不到版本盖掉人话原因）、
 * 版本未知的条目（直接归不能安全撤销）、基线版号异常的条目都不必查。
 */
export function rollbackPrecheckNeedsVersions(entry: TurnFileEntry, blockedPaths?: Record<string, string> | null): boolean {
  if (entry.created === true) {
    return false;
  }
  if (blockedReasonOf(entry.path, blockedPaths)) {
    return false;
  }
  if (entry.created === null) {
    return false;
  }
  const first = entry.first?.version;
  const last = entry.last?.version;
  if (typeof first !== 'number' || typeof last !== 'number') {
    return false;
  }
  if (first - 1 < 1) {
    return false;
  }
  return true;
}

function classifyEntry(
  entry: TurnFileEntry,
  versions: Array<{ version: number }> | null | undefined,
  blockedPaths?: Record<string, string> | null
): RollbackPrecheckItem {
  const path = entry.path;
  const firstVersion = typeof entry.first?.version === 'number' ? entry.first.version : null;
  const lastVersion = typeof entry.last?.version === 'number' ? entry.last.version : null;
  const baseVersion = firstVersion !== null ? firstVersion - 1 : null;
  const base = {
    path,
    writes: entry.writes ?? 0,
    laterVersions: null as number | null,
    baseVersion,
    lastVersion,
    firstVersion
  };

  // 已忽略：本轮新建文件不随回滚删除，需要手动删除
  if (entry.created === true) {
    return { ...base, group: 'ignored', reason: '本轮新建，不随回滚删除，需要手动删除' };
  }

  // 被改名 / 移动 / 删除（filePanel.blockedPaths 的直接原因）
  const blockedReason = blockedReasonOf(path, blockedPaths);
  if (blockedReason) {
    return { ...base, group: 'unsafe', reason: blockedReason };
  }

  // 本轮结果缺版本号 / 版本未知 → 不能安全撤销（不藏进已忽略）
  if (entry.created === null || firstVersion === null || lastVersion === null) {
    return {
      ...base,
      group: 'unsafe',
      reason: '本轮结果缺版本号，版本未知，无法安全撤销'
    };
  }

  // 基线版号异常（理论上 created===false 时 firstVersion>=2，这里兜底）
  if (baseVersion === null || baseVersion < 1) {
    return {
      ...base,
      group: 'unsafe',
      reason: `本轮开始前的版本号异常（第 ${firstVersion} 版），无法安全撤销`
    };
  }

  // 查版本失败
  if (versions === null || versions === undefined) {
    return { ...base, group: 'unsafe', reason: '查版本失败，无法确认最新版本' };
  }

  const latest = latestVersionOf(versions);
  if (latest === null) {
    return { ...base, group: 'unsafe', reason: '查不到版本记录（文件可能已被删除或清理）' };
  }

  // 本轮之后又被改过
  if (latest !== lastVersion) {
    if (latest > lastVersion) {
      const later = latest - lastVersion;
      return {
        ...base,
        group: 'unsafe',
        laterVersions: later,
        reason: `本轮之后又改了 ${later} 版`
      };
    }
    return {
      ...base,
      group: 'unsafe',
      reason: `当前最新是第 ${latest} 版，与本轮写入的第 ${lastVersion} 版不一致`
    };
  }

  // 基线版已被清理（只保留最近 5 版）
  if (!hasVersion(versions, baseVersion)) {
    return {
      ...base,
      group: 'unsafe',
      reason: `本轮开始前的第 ${baseVersion} 版已被清理（只保留最近 5 版）`
    };
  }

  return {
    ...base,
    group: 'safe',
    reason: `可回到本轮开始前的第 ${baseVersion} 版`
  };
}

/** 逐文件分类成三组；分组顺序保持 entries 的顺序，方便界面稳定显示 */
export function buildRollbackPrecheck(input: RollbackPrecheckInput): RollbackPrecheckResult {
  const entries = input.entries ?? [];
  const versionsByPath = input.versionsByPath ?? {};
  const blockedPaths = input.blockedPaths ?? {};
  const safe: RollbackPrecheckItem[] = [];
  const unsafe: RollbackPrecheckItem[] = [];
  const ignored: RollbackPrecheckItem[] = [];
  for (const entry of entries) {
    const item = classifyEntry(entry, versionsByPath[entry.path], blockedPaths);
    if (item.group === 'safe') {
      safe.push(item);
    } else if (item.group === 'ignored') {
      ignored.push(item);
    } else {
      unsafe.push(item);
    }
  }
  const hasUnsafe = unsafe.length > 0;
  return {
    safe,
    unsafe,
    ignored,
    hasUnsafe,
    canConfirm: safe.length > 0 && !hasUnsafe
  };
}
