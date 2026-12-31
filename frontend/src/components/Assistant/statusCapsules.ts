import type { AssistantTodoItem } from '@/api/smartdock/assistant';
import type { AssistantTurn } from './useAssistant';
import { collectTurnFiles, lineDiff } from './turnFiles';
import { stepFilePath } from './turnStats';
import { toolVerb } from './toolVerbs';
import { canStopRun, isActiveStatus, runElapsedMs, runSummaryText, statusLabel } from './subagent/subagentStore';
import type { RunVo } from './subagent/subagentTypes';

/**
 * 输入框上方状态胶囊行（ZCode 参考模仿 Q2-1）的数据派生。
 *
 * 顺序固定：待办 → 文件变更 → 待你确认 → 活跃中 / 子智能体；每一类「有真实数据才出现」，
 * 全部为空时整行不渲染（不画 0、不制造假状态）。
 * 2026-12-15 用户反馈：当前没有目标模式，跳过「目标」胶囊，避免把上一轮提问伪装成目标。
 * - 待办：直接读 state.todoItems（权威清单，不手工勾选）；
 * - 文件变更：只读回合里真实成功写入的文件（collectTurnFiles），不编造 +/− 数字；
 * - 待你确认：会话里 pending 的 HITL 卡 + 当前反问卡；
 * - 活跃中：父回合仍在思考 / 调工具 / 写回答（sending 占位）+ 子智能体 running/waiting/blocked；
 * - 子智能体：父回合与子体都不活跃、但本会话有子体记录时出现（保证结束后仍能到达目录）。
 */
export type StatusCapsuleId = 'todo' | 'files' | 'hitl' | 'activity' | 'subagents';

export type StatusCapsuleTone = 'default' | 'ok' | 'warn';

export interface StatusCapsuleDetail {
  key: string;
  label?: string;
  text: string;
  state?: 'pending' | 'active' | 'done' | 'failed' | 'cancelled' | 'lost';
  /** 文件类明细（路径 + 当前版本）：弹层据此画扩展名图标与版本 */
  path?: string;
  version?: number;
  /** Q10-15：真实行差（新建行数 + 编辑入参行差）；任一文件算不出时该文件不填，界面不编数字 */
  added?: number;
  removed?: number;
  /** 子体明细：点击整行 emit open-subagent（runId 必填） */
  action?: 'open' | 'stop';
  runId?: string;
  /** 运行中耗时（毫秒）；行内每秒重算时用 startedAt */
  elapsedMs?: number;
  startedAt?: string | number | null;
  /** 行尾停止按钮（仅父会话、仅活跃子体） */
  canStop?: boolean;
}

export interface StatusCapsuleItem {
  id: StatusCapsuleId;
  label: string;
  summary: string;
  tone: StatusCapsuleTone;
  title: string;
  details: StatusCapsuleDetail[];
  hint?: string;
  /** 有任意子体时给弹层底部「子智能体目录 · N ›」入口 */
  directoryCount?: number;
}

export interface StatusCapsuleInput {
  turns: AssistantTurn[];
  todoItems: AssistantTodoItem[];
  sending: boolean;
  /** 当前悬挂的反问卡（ask_user）是否待处理 */
  askPending?: boolean;
  /** 本会话的子智能体 run（运行中 + 已结束） */
  subagentRuns: RunVo[];
}

const PHASE_TEXT: Record<string, string> = {
  thinking: '正在思考',
  acting: '正在调用工具',
  writing: '正在写回答',
  waiting: '等待确认'
};

function phaseOf(t: AssistantTurn): string {
  return PHASE_TEXT[t.phase] ?? '';
}

function isActiveTurn(t: AssistantTurn): boolean {
  return t.phase === 'thinking' || t.phase === 'acting' || t.phase === 'writing';
}

/** Q9-12：ask_user 在飞挂起时回合仍是 acting、sending 也没落——此时在等用户回答，不算「活跃中」 */
function hasPendingAsk(t: AssistantTurn): boolean {
  return Array.isArray(t.askUsers) && t.askUsers.length > 0;
}

/** HITL 浮层标题：走中文动词表，未知工具统一兜底「调用工具」，不把英文工具名直出给用户 */
function hitlDetailLabel(toolName?: string): string {
  const raw = String(toolName ?? '').trim();
  return raw ? toolVerb(raw) : '待确认';
}

interface FileDiffStat {
  added: number;
  removed: number;
}

/**
 * Q10-15：按回合步骤算每个文件真实增删行（与 TurnBlock 同口径：只认成功步骤 + 步骤入参）。
 * - write_file 新建（version=1）按工具返回总行数记新增；
 * - edit_file 按入参 old_text/new_text 的 lineDiff 累加；
 * - 覆盖写（version>1）、doc_toolbox 写入、参数截断/超大文件算不出 → null（不知道就说不知道，不填 0）。
 */
function collectFileStats(turns: AssistantTurn[]): Map<string, FileDiffStat | null> {
  const stats = new Map<string, FileDiffStat | null>();
  const addKnown = (path: string, added: number, removed: number) => {
    if (stats.get(path) === null) {
      return;
    }
    const prev = stats.get(path);
    if (!prev) {
      stats.set(path, { added, removed });
      return;
    }
    prev.added += added;
    prev.removed += removed;
  };
  const markUnknown = (path: string) => {
    stats.set(path, null);
  };
  for (const t of turns) {
    for (const step of t.steps ?? []) {
      if (step.status !== 'ok' || !step.name) {
        continue;
      }
      if (step.name === 'edit_file') {
        const path = stepFilePath(step);
        if (!path) {
          continue;
        }
        let counted = false;
        try {
          const a = JSON.parse(step.argsText || '{}') as { old_text?: unknown; new_text?: unknown };
          if (typeof a.old_text === 'string' && typeof a.new_text === 'string') {
            const d = lineDiff(a.old_text, a.new_text);
            if (d.added !== null && d.removed !== null) {
              addKnown(path, d.added, d.removed);
              counted = true;
            }
          }
        } catch {
          /* 入参不可解析：按未知处理 */
        }
        if (!counted) {
          markUnknown(path);
        }
        continue;
      }
      if (step.name === 'write_file' || step.name === 'doc_toolbox') {
        const file = collectTurnFiles([step]).files[0];
        if (!file) {
          continue;
        }
        if (step.name === 'write_file' && file.created === true && typeof file.last.lines === 'number') {
          addKnown(file.path, file.last.lines, 0);
        } else {
          markUnknown(file.path);
        }
      }
    }
  }
  return stats;
}

function subagentDetailState(
  active: boolean,
  status: string
): 'active' | 'done' | 'failed' | 'cancelled' | 'lost' | 'pending' {
  if (active) {
    return 'active';
  }
  switch (status) {
    case 'completed':
      return 'done';
    case 'failed':
      return 'failed';
    case 'cancelled':
      return 'cancelled';
    case 'lost':
      return 'lost';
    default:
      return 'pending';
  }
}

function todoDetailLabel(status: AssistantTodoItem['status']): string {
  if (status === 'completed') {
    return '已完成';
  }
  if (status === 'in_progress') {
    return '处理中';
  }
  return '待处理';
}

function todoDetailState(status: AssistantTodoItem['status']): 'pending' | 'active' | 'done' {
  if (status === 'completed') {
    return 'done';
  }
  if (status === 'in_progress') {
    return 'active';
  }
  return 'pending';
}

function mergeCreatedFlag(prev: boolean | null | undefined, next: boolean | null): boolean | null {
  if (prev === true || next === true) {
    return true;
  }
  if (prev === false || next === false) {
    return false;
  }
  return null;
}

function fileDetailLabel(f: { created: boolean | null; writes: number; version?: number }): string {
  let label = '修改';
  if (f.created === true) {
    label = '新建';
  } else if (f.writes > 1) {
    label = `写入 ${f.writes} 次`;
  }
  if (typeof f.version === 'number') {
    label += ` · 第 ${f.version} 版`;
  }
  return label;
}

function subagentDetail(run: RunVo, now: number, active: boolean): StatusCapsuleDetail {
  const text = runSummaryText(run) || statusLabel(run.status);
  return {
    key: `sub-${run.runId}`,
    label: run.name || '子智能体',
    text,
    state: subagentDetailState(active, run.status),
    action: 'open',
    runId: run.runId,
    elapsedMs: runElapsedMs(run, now),
    startedAt: active ? run.startedAt : null,
    canStop: active ? canStopRun(run) : false
  };
}

export function buildStatusCapsules(input: StatusCapsuleInput): StatusCapsuleItem[] {
  const turns = input.turns ?? [];
  const todos = input.todoItems ?? [];
  const subagentRuns = input.subagentRuns ?? [];
  const items: StatusCapsuleItem[] = [];
  const now = Date.now();

  const activeTurns = turns.filter((t) => isActiveTurn(t) && !hasPendingAsk(t));
  const pendingHitls = turns
    .map((t, idx) => ({ turn: t, idx: idx + 1 }))
    .filter(({ turn }) => turn.hitl?.cardState === 'pending');
  const pendingTotal = pendingHitls.length + (input.askPending ? 1 : 0);
  const parentActiveCount =
    activeTurns.length + (input.sending && !input.askPending && activeTurns.length === 0 ? 1 : 0);
  const activeSubs = subagentRuns.filter((r) => r && isActiveStatus(r.status));
  const endedSubs = subagentRuns.filter((r) => r && !isActiveStatus(r.status));
  const activeCount = parentActiveCount + activeSubs.length;
  const hasAnySubagent = subagentRuns.length > 0;

  // 1) 待办：来自会话权威清单，无手动勾选框
  if (todos.length > 0) {
    const done = todos.filter((i) => i.status === 'completed').length;
    const current = todos.find((i) => i.status === 'in_progress')?.content ?? '';
    let todoHint: string | undefined;
    if (current) {
      todoHint = `当前：${current}`;
    } else if (done === todos.length) {
      todoHint = '清单已全部完成';
    }
    items.push({
      id: 'todo',
      label: '待办',
      summary: `${done}/${todos.length}`,
      tone: done === todos.length ? 'ok' : 'default',
      title: `待办：已完成 ${done} / 共 ${todos.length} 项`,
      hint: todoHint,
      details: todos.map((i, idx) => ({
        key: `todo-${idx}`,
        label: todoDetailLabel(i.status),
        text: i.content,
        state: todoDetailState(i.status)
      }))
    });
  }

  // 2) 文件变更：来自回合真实成功写入的文件，按路径去重；+N −M 走真实步骤入参（算不出就只报文件数）
  const fileMap = new Map<string, { writes: number; created: boolean | null; version?: number }>();
  for (const t of turns) {
    for (const f of collectTurnFiles(t.steps ?? []).files) {
      const prev = fileMap.get(f.path);
      fileMap.set(f.path, {
        writes: (prev?.writes ?? 0) + f.writes,
        created: mergeCreatedFlag(prev?.created, f.created),
        version: f.last.version ?? prev?.version
      });
    }
  }
  if (fileMap.size > 0) {
    const created = [...fileMap.values()].filter((f) => f.created === true).length;
    const fileStats = collectFileStats(turns);
    let addedTotal = 0;
    let removedTotal = 0;
    let unknown = 0;
    const fileDetails: StatusCapsuleDetail[] = [...fileMap.entries()].map(([path, f]) => {
      const st = fileStats.get(path);
      if (st) {
        addedTotal += st.added;
        removedTotal += st.removed;
      } else {
        unknown += 1;
      }
      return {
        key: `file-${path}`,
        label: fileDetailLabel(f),
        text: path,
        state: 'done',
        path,
        version: f.version,
        ...(st ? { added: st.added, removed: st.removed } : {})
      };
    });
    items.push({
      id: 'files',
      label: '文件变更',
      summary: unknown === 0 ? `${fileMap.size} 个 · +${addedTotal} −${removedTotal}` : `${fileMap.size} 个`,
      tone: 'default',
      title: `会话改动 ${fileMap.size} 个文件`,
      hint: created > 0 ? `新建 ${created} 个文件` : undefined,
      details: fileDetails
    });
  }

  // 3) 待你确认：HITL 卡 + 当前反问卡
  if (pendingTotal > 0) {
    const details: StatusCapsuleDetail[] = pendingHitls.map(({ turn, idx }) => ({
      key: `hitl-${turn.id || idx}`,
      label: hitlDetailLabel(turn.hitl?.toolName),
      text: turn.hitl?.reason || turn.hitl?.message || '这一步需要你确认',
      state: 'pending'
    }));
    if (input.askPending) {
      details.push({ key: 'ask', label: '追问', text: '助手有一个问题需要你回答', state: 'pending' });
    }
    items.push({
      id: 'hitl',
      label: '待你确认',
      summary: `${pendingTotal} 项`,
      tone: 'warn',
      title: `有 ${pendingTotal} 项需要你确认`,
      hint: '请在下方卡片里处理',
      details
    });
  }

  // 4) 活跃中：仍在进行的轮次 / 正在运行的工具 + 活跃子智能体
  if (activeCount > 0) {
    const details: StatusCapsuleDetail[] = [];
    if (activeTurns.length > 0) {
      activeTurns.forEach((t, idx) => {
        const running = (t.steps ?? [])
          .filter((s) => s.status === 'run')
          .map((s) => s.brief || s.verb || s.name)
          .filter(Boolean);
        const phase = phaseOf(t);
        const text = running.length > 0 ? `${phase} · ${running.join('、')}` : phase || '正在处理';
        details.push({
          key: `activity-${t.id || idx}`,
          label: `第 ${turns.indexOf(t) + 1} 轮`,
          text,
          state: 'active'
        });
      });
    } else if (input.sending) {
      details.push({ key: 'activity-running', label: '正在处理', text: '助手正在处理这一轮', state: 'active' });
    }
    for (const run of activeSubs) {
      details.push(subagentDetail(run, now, true));
    }
    items.push({
      id: 'activity',
      label: '活跃中',
      summary: `${activeCount} 项`,
      tone: 'default',
      title: `活跃中 ${activeCount} 项`,
      details,
      directoryCount: hasAnySubagent ? subagentRuns.length : undefined
    });
  } else if (hasAnySubagent) {
    // 5) 子智能体：父回合与子体都不活跃、但本会话有子体记录（全部结束仍能到达目录）
    const endedList = endedSubs.length > 0 ? endedSubs : subagentRuns;
    items.push({
      id: 'subagents',
      label: '子智能体',
      summary: `${endedList.length} 个`,
      tone: 'default',
      title: `子智能体：${endedList.length} 个`,
      details: endedList.map((run) => subagentDetail(run, now, false)),
      directoryCount: subagentRuns.length
    });
  }

  return items;
}
