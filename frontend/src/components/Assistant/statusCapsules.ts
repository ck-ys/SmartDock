import type { AssistantTodoItem } from '@/api/smartdock/assistant';
import type { AssistantTurn } from './useAssistant';
import { collectTurnFiles } from './turnFiles';

/**
 * 输入框上方状态胶囊行（ZCode 参考模仿 Q2-1）的数据派生。
 *
 * 顺序固定：待办 → 文件变更 → 待你确认 → 活跃；每一类「有真实数据才出现」，
 * 全部为空时整行不渲染（不画 0、不制造假状态）。
 * 2026-12-15 用户反馈：当前没有目标模式，跳过「目标」胶囊，避免把上一轮提问伪装成目标。
 * - 待办：直接读 state.todoItems（权威清单，不手工勾选）；
 * - 文件变更：只读回合里真实成功写入的文件（collectTurnFiles），不编造 +/− 数字；
 * - 待你确认：会话里 pending 的 HITL 卡 + 当前反问卡；
 * - 活跃：仍在思考 / 调工具 / 写回答的轮次（只有 sending 没轮次时显示一条进行中）。
 */
export type StatusCapsuleId = 'todo' | 'files' | 'hitl' | 'activity';

export type StatusCapsuleTone = 'default' | 'ok' | 'warn';

export interface StatusCapsuleDetail {
  key: string;
  label?: string;
  text: string;
  state?: 'pending' | 'active' | 'done';
  /** 文件类明细（路径 + 当前版本）：弹层据此画扩展名图标与版本 */
  path?: string;
  version?: number;
}

export interface StatusCapsuleItem {
  id: StatusCapsuleId;
  label: string;
  summary: string;
  tone: StatusCapsuleTone;
  title: string;
  details: StatusCapsuleDetail[];
  hint?: string;
}

export interface StatusCapsuleInput {
  turns: AssistantTurn[];
  todoItems: AssistantTodoItem[];
  sending: boolean;
  /** 当前悬挂的反问卡（ask_user）是否待处理 */
  askPending?: boolean;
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

export function buildStatusCapsules(input: StatusCapsuleInput): StatusCapsuleItem[] {
  const turns = input.turns ?? [];
  const todos = input.todoItems ?? [];
  const items: StatusCapsuleItem[] = [];

  const activeTurns = turns.filter(isActiveTurn);
  const pendingHitls = turns
    .map((t, idx) => ({ turn: t, idx: idx + 1 }))
    .filter(({ turn }) => turn.hitl?.cardState === 'pending');
  const pendingTotal = pendingHitls.length + (input.askPending ? 1 : 0);
  const activeCount = activeTurns.length + (input.sending && activeTurns.length === 0 ? 1 : 0);

  // 1) 待办：来自会话权威清单，无手动勾选框
  if (todos.length > 0) {
    const done = todos.filter((i) => i.status === 'completed').length;
    const current = todos.find((i) => i.status === 'in_progress')?.content ?? '';
    items.push({
      id: 'todo',
      label: '待办',
      summary: `${done}/${todos.length}`,
      tone: done === todos.length ? 'ok' : 'default',
      title: `待办：已完成 ${done} / 共 ${todos.length} 项`,
      hint: current ? `当前：${current}` : done === todos.length ? '清单已全部完成' : undefined,
      details: todos.map((i, idx) => ({
        key: `todo-${idx}`,
        label: i.status === 'completed' ? '已完成' : i.status === 'in_progress' ? '处理中' : '待处理',
        text: i.content,
        state: i.status === 'completed' ? 'done' : i.status === 'in_progress' ? 'active' : 'pending'
      }))
    });
  }

  // 2) 文件变更：来自回合真实成功写入的文件，按路径去重；行差数字不在这里编
  const fileMap = new Map<string, { writes: number; created: boolean | null; version?: number }>();
  for (const t of turns) {
    for (const f of collectTurnFiles(t.steps ?? []).files) {
      const prev = fileMap.get(f.path);
      fileMap.set(f.path, {
        writes: (prev?.writes ?? 0) + f.writes,
        created: prev?.created === true || f.created === true ? true : prev?.created === false || f.created === false ? false : null,
        version: f.last.version ?? prev?.version
      });
    }
  }
  if (fileMap.size > 0) {
    const created = [...fileMap.values()].filter((f) => f.created === true).length;
    items.push({
      id: 'files',
      label: '文件变更',
      summary: `${fileMap.size} 个`,
      tone: 'default',
      title: `会话改动 ${fileMap.size} 个文件`,
      hint: created > 0 ? `新建 ${created} 个文件` : undefined,
      details: [...fileMap.entries()].map(([path, f]) => ({
        key: `file-${path}`,
        label:
          (f.created === true ? '新建' : f.writes > 1 ? `写入 ${f.writes} 次` : '修改') +
          (typeof f.version === 'number' ? ` · 第 ${f.version} 版` : ''),
        text: path,
        state: 'done',
        path,
        version: f.version
      }))
    });
  }

  // 3) 待你确认：HITL 卡 + 当前反问卡
  if (pendingTotal > 0) {
    const details: StatusCapsuleDetail[] = pendingHitls.map(({ turn, idx }) => ({
      key: `hitl-${turn.id || idx}`,
      label: turn.hitl?.toolName || '待确认',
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
      hint: '请在输入框下方的卡片里处理',
      details
    });
  }

  // 4) 活跃：仍在进行的轮次 / 正在运行的工具
  if (activeCount > 0) {
    const details: StatusCapsuleDetail[] =
      activeTurns.length > 0
        ? activeTurns.map((t, idx) => {
            const running = (t.steps ?? [])
              .filter((s) => s.status === 'run')
              .map((s) => s.brief || s.verb || s.name)
              .filter(Boolean);
            const phase = phaseOf(t);
            const text = running.length > 0 ? `${phase} · ${running.join('、')}` : phase || '正在处理';
            return {
              key: `activity-${t.id || idx}`,
              label: `第 ${turns.indexOf(t) + 1} 轮`,
              text,
              state: 'active'
            };
          })
        : [{ key: 'activity-running', label: '正在处理', text: '助手正在处理这一轮', state: 'active' }];
    items.push({
      id: 'activity',
      label: '活跃',
      summary: `${activeCount} 项`,
      tone: 'default',
      title: `活跃 ${activeCount} 项`,
      details
    });
  }

  return items;
}
