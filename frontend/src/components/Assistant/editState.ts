/**
 * Q8 消息编辑（底栏编辑态）纯逻辑：动作入口判定 / 可提交判定 / 同时重置文件预检门 /
 * 回退本地切片 / 错误提示。只处理数据，不碰请求与 DOM，便于单测。
 */
export type EditWorkspaceMode = 'preserve' | 'rewind';

export interface RewindPreflightFile {
  path: string;
  safe: boolean;
  reason?: string;
}

export interface RewindPreflight {
  supported: boolean;
  reason?: string;
  blocked: boolean;
  files: RewindPreflightFile[];
}

export interface EditLoadedConfig {
  modelConfigId?: string;
  /** 回合记录里当时的模型名（消息表 model 列） */
  modelName?: string;
  thinkTier?: string;
  autoLevel?: 'ask' | 'self' | 'plan' | 'full';
  planEnabled?: boolean;
}

/** 底栏编辑态会话（挂到 AssistantState.editing；null = 普通输入） */
export interface EditSession {
  turnId: string;
  question: string;
  messageId: string | number | null;
  conversationId: string | number | null;
  /** 原消息已带附件数量（live 回合有；历史回放无记录） */
  existingAttachments: number;
  /** 原消息附件卡片（进入编辑时载入输入区、可逐个移除；历史回放无记录） */
  originalAttachments: Array<{ name: string; size?: number }>;
  /** 进入编辑那一刻输入框里的草稿（板上口径：取消或提交成功后恢复，字永远不丢） */
  draftStash: string;
  workspaceMode: EditWorkspaceMode;
  preflight: RewindPreflight | null;
  preflightLoading: boolean;
  preflightError: string;
  submitting: boolean;
  submitError: string;
  /** 仅当回合数据里有记录时才有值（当前消息表只落模型名一列；思考档位 / 权限模式 / Plan 无列，缺省 null） */
  loadedConfig: EditLoadedConfig | null;
}

export interface UserMessageActions {
  canCopy: boolean;
  canEdit: boolean;
  /** 正在下方编辑：原气泡不变、编辑入口隐藏 */
  editingHere: boolean;
}

/** 只有最后一条用户消息有「编辑」；正在编辑的那条隐藏编辑入口 */
export function userMessageActions(input: {
  index: number;
  total: number;
  turnId: string;
  editingTurnId?: string | null;
  /** GLM54 P2-8：补跑轮（HITL 确认/取消后的隐藏轮）不是用户消息，不出编辑入口 */
  confirmResume?: boolean;
}): UserMessageActions {
  const ed = input.editingTurnId ?? null;
  return {
    canCopy: true,
    canEdit: !input.confirmResume && input.total > 0 && input.index === input.total - 1 && ed !== input.turnId,
    editingHere: ed === input.turnId
  };
}

/** GLM54 P2-8：可见用户回合里的位置（跳过 confirmResume 补跑轮——它不渲染用户气泡也不占用户消息序号） */
export function visibleUserTurnPosition<T extends { id: string; confirmResume?: boolean }>(
  turns: T[],
  turnId: string
): { index: number; total: number } {
  let index = -1;
  let total = 0;
  for (const t of turns) {
    if (t.confirmResume) continue;
    if (t.id === turnId) index = total;
    total += 1;
  }
  return { index, total };
}

/** 空文本且无附件（也无文件引用）不能发送 */
export function canSubmitEdit(input: { text: string; attachmentCount?: number; quoteCount?: number }): boolean {
  if (String(input.text ?? '').trim().length > 0) {
    return true;
  }
  return (input.attachmentCount ?? 0) > 0 || (input.quoteCount ?? 0) > 0;
}

export interface WorkspaceRewindOption {
  disabled: boolean;
  reason: string;
  supported: boolean;
}

/** 「同时重置文件」是否可勾选：只在后端声明支持且没有不安全文件时放行 */
export function workspaceRewindOption(input: {
  preflight: RewindPreflight | null;
  loading?: boolean;
  error?: string;
}): WorkspaceRewindOption {
  if (input.loading) {
    return { disabled: true, reason: '正在检查文件能否安全回退…', supported: false };
  }
  const err = String(input.error ?? '').trim();
  if (err) {
    return { disabled: true, reason: err, supported: false };
  }
  const pf = input.preflight;
  if (!pf) {
    return { disabled: true, reason: '暂时无法检查文件能否安全回退', supported: false };
  }
  if (!pf.supported) {
    return { disabled: true, reason: (pf.reason || '').trim() || '当前环境暂不支持同时重置文件', supported: false };
  }
  const unsafe = (pf.files ?? []).find((f) => !f.safe);
  if (unsafe) {
    const why = (unsafe.reason || '').trim();
    return {
      disabled: true,
      reason: `文件「${unsafe.path}」无法安全回退${why ? '：' + why : ''}`,
      supported: true
    };
  }
  if (pf.blocked) {
    return { disabled: true, reason: (pf.reason || '').trim() || '存在无法安全回退的文件', supported: true };
  }
  return { disabled: false, reason: '', supported: true };
}

/** 仅保留目标之前的数据；目标必须是最后一条真实用户轮（GLM54 P2-8：其后只允许跟 confirmResume
 *  补跑轮——它们不渲染用户气泡，一并移除；补跑轮本身不可切。否则返回 null 不给提交） */
export function cutTurnsForEdit<T extends { id: string; confirmResume?: boolean }>(
  turns: T[],
  turnId: string
): { kept: T[]; removed: T[] } | null {
  const idx = turns.findIndex((t) => t.id === turnId);
  if (idx < 0 || turns[idx]?.confirmResume) {
    return null;
  }
  const after = turns.slice(idx + 1);
  if (after.some((t) => !t.confirmResume)) {
    return null;
  }
  return { kept: turns.slice(0, idx), removed: turns.slice(idx) };
}

/** 本地 history 镜像从最后一条 user 消息起截断（旧回答退出当前对话，不再随重跑上行） */
export function cutHistoryForEdit<T extends { role: string }>(history: T[]): { kept: T[]; removed: T[] } {
  for (let i = history.length - 1; i >= 0; i -= 1) {
    if (history[i]?.role === 'user') {
      return { kept: history.slice(0, i), removed: history.slice(i) };
    }
  }
  return { kept: [...history], removed: [] };
}

/** 回合数据里若记录了当时的配置才取出；没有记录/非法值一律 null（调用方保留当前设置） */
export function loadedConfigFields(config?: EditLoadedConfig | null): {
  modelConfigId: string | null;
  modelName: string | null;
  thinkTier: string | null;
  autoLevel: 'ask' | 'self' | 'plan' | 'full' | null;
  planEnabled: boolean | null;
} {
  const c = config ?? {};
  const model = typeof c.modelConfigId === 'string' ? c.modelConfigId.trim() : '';
  const modelName = typeof c.modelName === 'string' ? c.modelName.trim() : '';
  const tier = typeof c.thinkTier === 'string' ? c.thinkTier.trim() : '';
  const tierOk = /^(fast|balanced|deep)$/.test(tier) ? tier : null;
  const autoOk =
    c.autoLevel === 'ask' || c.autoLevel === 'self' || c.autoLevel === 'plan' || c.autoLevel === 'full'
      ? c.autoLevel
      : null;
  return {
    modelConfigId: model || null,
    modelName: modelName || null,
    thinkTier: tierOk,
    autoLevel: autoOk,
    planEnabled: typeof c.planEnabled === 'boolean' ? c.planEnabled : null
  };
}

/** 从回合记录取可载入的配置（当前消息表只落模型名一列；没有记录返回 null） */
export function loadedConfigOfTurn(turn: { model?: string | null }): EditLoadedConfig | null {
  const modelName = typeof turn?.model === 'string' ? turn.model.trim() : '';
  return modelName ? { modelName } : null;
}

/** 错误对象 → 给用户看的一句原因（优先后端 msg） */
export function editErrorMessage(err: unknown): string {
  if (err && typeof err === 'object') {
    const e = err as { msg?: unknown; message?: unknown };
    if (typeof e.msg === 'string' && e.msg.trim()) return e.msg.trim();
    if (typeof e.message === 'string' && e.message.trim()) return e.message.trim();
  }
  if (typeof err === 'string' && err.trim()) return err.trim();
  return '提交失败，请稍后重试';
}

export type EditTargetMatch =
  | { ok: true; messageId: string | number }
  | { ok: false; reason: string };

/** 核对「要编辑的这条」是不是数据库里该会话最后一条用户消息（后端按 messageId 回退，认错就退错轮）。
 *  回合记录了消息行 id 时按 id 对；没记录（本次页面里刚发出、没刷新过）按原文对。对不上都不给提交。 */
export function matchEditTarget<
  T extends { id?: string | number; role: string; content: string }
>(messages: T[], turn: { msgId?: string | number | null; question: string }): EditTargetMatch {
  let last: T | null = null;
  for (let i = messages.length - 1; i >= 0; i -= 1) {
    if (messages[i]?.role === 'user') {
      last = messages[i];
      break;
    }
  }
  if (!last || last.id === undefined || last.id === null || last.id === '') {
    return { ok: false, reason: '没找到这条消息，请刷新页面后再编辑' };
  }
  const sameText = String(last.content ?? '').trim() === String(turn.question ?? '').trim();
  if (turn.msgId !== null && turn.msgId !== undefined && turn.msgId !== '') {
    if (String(last.id) !== String(turn.msgId)) {
      return { ok: false, reason: '这段对话里有了新消息，请刷新后再编辑' };
    }
    return { ok: true, messageId: last.id };
  }
  if (!sameText) {
    return { ok: false, reason: '这段对话里有了新消息，请刷新后再编辑' };
  }
  return { ok: true, messageId: last.id };
}
