/**
 * 过程行统计文案（Q6-B 拍板；2026-12-20 过程行 Q6-1/Q7-1 沿用；2026-12-27 Q9-05 修订）：
 * 已查阅 N 项，已执行 N 命令，已修改 N 文件，其中失败 M。
 * 进行中（running=true）去掉「已」字。
 *
 * 数据只来自回合真实的 steps：
 * - 查阅 / 执行：按 trace.ts 的类别（read / exec）计数（Q9-05：失败调用也计入总数）；
 * - 修改：只数真的落到文件上的路径（write_file / edit_file / doc_toolbox 的结果或入参 path），
 *   同一路径一轮写多次只算 1 个文件；发催办、存记忆这类非文件写操作不冒充「文件」；
 *   只认真正落盘的步骤：已拒绝 / 已停止 / 失败不算修改（也不叫失败）；运行中的写文件仍计入当前进度；
 * - 失败：status==='err' 的步数单独在「其中失败 M」列（拒绝 / 已停止不叫失败）。
 * 没有任何数据时 hasData=false，界面不渲染统计行。
 */
import { toolCategory } from './trace';
import {
  collectTurnFiles,
  isDocToolboxReadAction,
  isTurnFileWriteStep,
  parseTruncatedFileResult
} from './turnFiles';
import { parseFileResult } from './fileCard';

export interface TurnStats {
  read: number;
  exec: number;
  edit: number;
  fail: number;
  hasData: boolean;
  hasEdit: boolean;
}

interface StepLike {
  name?: string;
  status?: string;
  argsText?: string;
  resultFull?: unknown;
  brief?: unknown;
}

const FILE_TOOLS = new Set(['write_file', 'edit_file', 'doc_toolbox']);

function parseArgs(argsText: string | undefined): Record<string, unknown> | null {
  if (!argsText) {
    return null;
  }
  try {
    const parsed = JSON.parse(argsText) as unknown;
    return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? (parsed as Record<string, unknown>) : null;
  } catch {
    return null;
  }
}

function firstPath(o: Record<string, unknown> | null): string {
  if (!o) {
    return '';
  }
  for (const key of ['path', 'file_path', 'filePath', 'file', 'filename', 'name']) {
    const v = o[key];
    if (typeof v === 'string' && v.trim()) {
      return v.trim();
    }
  }
  return '';
}

/** 从工具步骤里取它操作/读取的文件路径（取不到返回空串，不猜） */
export function stepFilePath(step: StepLike): string {
  const name = step.name || '';
  if (!['read_file', 'write_file', 'edit_file', 'doc_toolbox'].includes(name)) {
    return '';
  }
  const raw = step.resultFull || step.brief;
  const parsed = parseFileResult(raw) ?? parseTruncatedFileResult(raw);
  // doc_toolbox 写入类：入参 path 是原件，结果 path 才是另存出来的新文件——
  // 先读结果，避免把只读的原件算成「已修改」
  if (name === 'doc_toolbox' && isTurnFileWriteStep(step)) {
    return parsed?.path || firstPath(parseArgs(step.argsText));
  }
  return firstPath(parseArgs(step.argsText)) || parsed?.path || '';
}

export function buildTurnStats(steps: StepLike[] | null | undefined): TurnStats {
  const list = steps ?? [];
  let read = 0;
  let exec = 0;
  let fail = 0;
  for (const s of list) {
    if (s.status === 'err') {
      fail += 1;
    }
    if (s.name === 'doc_toolbox' && isDocToolboxReadAction(s)) {
      read += 1;
      continue;
    }
    const cat = toolCategory(s.name || '');
    if (cat === 'read') {
      read += 1;
    } else if (cat === 'exec') {
      exec += 1;
    }
  }
  const paths = new Set<string>();
  for (const f of collectTurnFiles(list).files) {
    paths.add(f.path);
  }
  for (const s of list) {
    // 已拒绝 / 已停止 / 失败不算修改（同 turnFiles.collectTurnFiles 口径）；运行中的写文件仍计入当前进度
    if (
      !s.name ||
      !FILE_TOOLS.has(s.name) ||
      s.status === 'err' ||
      s.status === 'denied' ||
      s.status === 'stopped'
    ) {
      continue;
    }
    if (!isTurnFileWriteStep(s)) {
      continue;
    }
    const p = stepFilePath(s);
    if (p) {
      paths.add(p);
    }
  }
  const edit = paths.size;
  return {
    read,
    exec,
    edit,
    fail,
    hasData: read > 0 || exec > 0 || edit > 0 || fail > 0,
    hasEdit: edit > 0
  };
}

/** 统计行文案：只写有数的段，段间用中文逗号（与 ZCode 的「已查阅 N 项，已执行 N 命令，已修改 N 文件」同序）。
 *  Q6-1：进行中（running=true）去掉「已」字——「查阅 N 项，执行 N 命令，修改 N 文件」；
 *  Q9-05：有失败时追加「，其中失败 M」。 */
export function formatTurnStats(stats: TurnStats, opts?: { running?: boolean }): string {
  const pre = opts?.running ? '' : '已';
  const parts: string[] = [];
  if (stats.read > 0) {
    parts.push(`${pre}查阅 ${stats.read} 项`);
  }
  if (stats.exec > 0) {
    parts.push(`${pre}执行 ${stats.exec} 命令`);
  }
  if (stats.edit > 0) {
    parts.push(`${pre}修改 ${stats.edit} 文件`);
  }
  if (stats.fail > 0) {
    parts.push(`其中失败 ${stats.fail}`);
  }
  return parts.join('，');
}
