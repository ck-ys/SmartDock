/**
 * 审查页·回合聚合（答案区板 Q2-1，2026-12-17）。
 *
 * 纯函数：只从现有回合 steps 收集文件改动（复用 collectTurnFiles），不另造后端、不补默认值。
 * 口径：
 * - 每个回合一行（roundNo 从旧到新 1 起编），最后一轮标 current；
 * - 历史回合只有工具结果前 120 字摘要，解析不出路径 / 缺版本号如实标 incomplete（「记录不全」）；
 * - 界面文案「未记录到文件改动 · 记录不全」由这些字段驱动，不把缺失说成 0。
 */
import {
  collectTurnFiles,
  isDocToolboxReadAction,
  isTurnFileWriteStep,
  parseTruncatedFileResult,
  TURN_FILE_TOOLS
} from './turnFiles';
import { parseFileResult } from './fileCard';

export interface ReviewStepLike {
  name?: string;
  status?: string;
  argsText?: string;
  resultFull?: unknown;
  brief?: unknown;
}

export interface ReviewTurnLike {
  id?: string;
  question?: string;
  startedAt?: number;
  steps?: ReviewStepLike[] | null;
}

export interface ReviewFileRow {
  path: string;
  name: string;
  /** 本轮新建 true / 已有文件 false / 缺版本号 null */
  created: boolean | null;
  firstVersion: number | null;
  lastVersion: number | null;
  writes: number;
  /** 工具结果里的总行数（新建文件行差直接用它，不必再取内容） */
  lastLines: number | null;
  /** 缺版本号：行差算不出，界面显示「—」并标记录不全 */
  versionMissing: boolean;
}

export interface ReviewRound {
  key: string;
  turnId: string;
  /** 第几轮（1 起、从旧到新） */
  roundNo: number;
  current: boolean;
  files: ReviewFileRow[];
  failed: number;
  incomplete: boolean;
  incompleteNote: string;
}

export type ReviewScope = 'current' | 'all';

function lastSegment(path: string): string {
  return path.split('/').pop() || path;
}

function isTurnFileToolName(name: string | undefined): boolean {
  return !!name && (TURN_FILE_TOOLS as readonly string[]).includes(name);
}

/** 状态 ok 但结果认不出路径的写文件步骤数（历史摘要被截断的典型表现） */
function countUnparsedOkWriteSteps(steps: ReviewStepLike[]): number {
  let n = 0;
  for (const s of steps) {
    if (!isTurnFileToolName(s.name) || isDocToolboxReadAction(s)) {
      continue;
    }
    if (s.status !== 'ok') {
      continue;
    }
    const raw = s.resultFull || s.brief;
    const parsed = parseFileResult(raw) ?? parseTruncatedFileResult(raw);
    if (!parsed) {
      n++;
    }
  }
  return n;
}

export function buildReviewRound(turn: ReviewTurnLike, roundNo: number, current: boolean): ReviewRound {
  const steps = turn.steps ?? [];
  const { files, failed } = collectTurnFiles(steps);
  const rows: ReviewFileRow[] = files.map((f) => {
    const firstVersion = typeof f.first.version === 'number' ? f.first.version : null;
    const lastVersion = typeof f.last.version === 'number' ? f.last.version : null;
    const versionMissing = f.created === null || firstVersion == null || lastVersion == null;
    return {
      path: f.path,
      name: f.last.name ?? lastSegment(f.path),
      created: f.created,
      firstVersion,
      lastVersion,
      writes: f.writes,
      lastLines: typeof f.last.lines === 'number' ? f.last.lines : null,
      versionMissing
    };
  });
  const unparsed = countUnparsedOkWriteSteps(steps);
  const okWriteSteps = steps.filter(
    (s) => isTurnFileToolName(s.name) && !isDocToolboxReadAction(s) && s.status === 'ok'
  ).length;
  const versionMissing = rows.some((r) => r.versionMissing);
  let incomplete = false;
  let incompleteNote = '';
  if (versionMissing) {
    incomplete = true;
    incompleteNote = '部分文件缺版本号';
  } else if (unparsed > 0 || (!current && okWriteSteps > 0 && rows.length === 0)) {
    incomplete = true;
    incompleteNote = '工具结果只留前 120 字';
  }
  const turnId = turn.id ?? '';
  return {
    key: turnId || `round-${roundNo}`,
    turnId,
    roundNo,
    current,
    files: rows,
    failed,
    incomplete,
    incompleteNote
  };
}

/** 全部回合（从旧到新）；最后一轮 current=true */
export function collectReviewRounds(turns: ReviewTurnLike[] | null | undefined): ReviewRound[] {
  const list = turns ?? [];
  const out: ReviewRound[] = [];
  for (let i = 0; i < list.length; i++) {
    out.push(buildReviewRound(list[i], i + 1, i === list.length - 1));
  }
  return out;
}

/** 按页签范围取回合：current=只留最后一轮；all=有文件 / 记录不全 / 有写入失败的回合，新→旧 */
export function reviewRoundsFor(rounds: ReviewRound[], scope: ReviewScope): ReviewRound[] {
  if (scope === 'current') {
    return rounds.filter((r) => r.current);
  }
  return rounds
    .filter((r) => r.files.length > 0 || r.incomplete || r.failed > 0)
    .slice()
    .reverse();
}

/** 全部回合文件行条数（页签角标 / 「全部回合 N」口径） */
export function reviewFileCount(rounds: ReviewRound[]): number {
  return rounds.reduce((n, r) => n + r.files.length, 0);
}

/** 本轮文件行条数（「本轮改动 N」口径） */
export function currentReviewFileCount(rounds: ReviewRound[]): number {
  return rounds.find((r) => r.current)?.files.length ?? 0;
}

/** 行差统计缓存键：会话 + 回合 + 路径 + 首尾版本 + 新建标记 + 行数（同路径不同版本不串） */
export function reviewStatKey(
  threadId: string | null | undefined,
  round: ReviewRound,
  file: ReviewFileRow
): string {
  return [
    threadId ?? '',
    round.key,
    file.path,
    file.firstVersion ?? '-',
    file.lastVersion ?? '-',
    file.created === null ? '?' : file.created ? 'c' : 'm',
    file.lastLines ?? '-'
  ].join('|');
}

/** 回合标题：第 N 轮（本轮 / 历史） */
export function reviewRoundLabel(round: ReviewRound): string {
  return `第 ${round.roundNo} 轮${round.current ? ' · 本轮' : ' · 历史'}`;
}

export { isTurnFileWriteStep };
