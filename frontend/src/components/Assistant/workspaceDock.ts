/**
 * Q7-B：输入框上方错误/限流/空回答/停止横幅的状态派生（纯函数，便于单测）。
 *
 * 只认最后一轮的真实状态，不猜、不编：
 * - 429 限流（rateLimited / issueCode=rate）才走等待态与倒计时；
 * - 每日额度、企业预算、个人积分、管理员暂停等同为 429 的前置拦截保留原文，
 *   不冒充「限流」、不设倒计时；
 * - 空回答（done 且零正文零工具）按 issueCode 给下一步；quota 可重问，auth 不给重试；
 * - 停止轮给「继续说完」，挂起中断给「恢复挂起的确认 / 新建会话」。
 */
export type DockActionKey = 'retry' | 'resume' | 'recover' | 'new-session';

export interface DockAction {
  key: DockActionKey;
  label: string;
}

export interface DockTurnLike {
  id: string;
  question?: string;
  phase: string;
  errorMsg?: string;
  errorCode?: string;
  retryAfterAt?: number;
  rateLimited?: boolean;
  issueCode?: string;
  bufText?: string;
  answerHtml?: string;
  toolCalls?: number;
  /** 审慎专家系统先查结果（OK/EMPTY/DEGRADED/BLOCKED）；BLOCKED 由红卡独立提示 */
  knowledgeStatus?: string;
}

export interface DockState {
  id: string;
  question: string;
  kind: 'rate' | 'empty' | 'error' | 'stopped' | 'interrupt';
  text: string;
  isRate: boolean;
  actions: DockAction[];
  retryAfterAt?: number;
}

export interface DockIssueCopy {
  text: string;
  action: 'retry' | 'wait' | 'quota' | 'admin' | 'quotaDaily';
}

const EMPTY_FALLBACK = '模型结束时一个字都没返回（可能中途停住，或服务商返回了空回答）。';

function isInterruptError(t: DockTurnLike): boolean {
  return (
    t.errorCode === 'AGUI_INTERRUPT_CONTRACT_ERROR' ||
    /unresolved interrupts|must (address|cover) all/i.test(t.errorMsg || '')
  );
}

function emptyTurn(t: DockTurnLike): boolean {
  return !t.bufText && !t.answerHtml && (t.toolCalls ?? 0) === 0;
}

function rateText(t: DockTurnLike, copy?: Record<string, DockIssueCopy>): string {
  return copy?.rate?.text ?? t.errorMsg ?? '请求太频繁，被限流了';
}

function emptyState(t: DockTurnLike, copy?: Record<string, DockIssueCopy>): DockState | null {
  const q = t.question || '';
  if (t.rateLimited || t.issueCode === 'rate') {
    const hasCountdown = typeof t.retryAfterAt === 'number';
    return {
      id: t.id,
      question: q,
      kind: 'rate',
      text: rateText(t, copy),
      isRate: true,
      actions: hasCountdown && q ? [{ key: 'retry', label: '再问一次' }] : [],
      retryAfterAt: t.retryAfterAt
    };
  }
  const info = t.issueCode ? copy?.[t.issueCode] : undefined;
  const action = info?.action ?? 'retry';
  const base = info?.text ?? EMPTY_FALLBACK;
  if (action === 'admin') {
    return { id: t.id, question: q, kind: 'empty', text: `${base}，请联系管理员更换钥匙`, isRate: false, actions: [] };
  }
  if (action === 'wait') {
    return { id: t.id, question: q, kind: 'empty', text: `${base}，等几秒再试就好`, isRate: false, actions: [] };
  }
  if (action === 'quotaDaily') {
    return null;
  }
  const actions: DockAction[] = q ? [{ key: 'retry', label: '再问一次' }] : [];
  return { id: t.id, question: q, kind: 'empty', text: base, isRate: false, actions };
}

export function buildDockState(turn: DockTurnLike | null | undefined, copy?: Record<string, DockIssueCopy>): DockState | null {
  if (!turn) {
    return null;
  }
  const q = turn.question || '';
  if (turn.phase === 'waiting') {
    return null;
  }
  // Q1 审查回修：知识库阻断轮由正文区红色拒答卡承担提示，底部不再重复出空回答横幅
  if (turn.knowledgeStatus === 'BLOCKED') {
    return null;
  }
  // Q4：当天免费额度用完只在消息流出专属提示卡，不在底部重复出横幅
  if (turn.issueCode === 'quota_daily') {
    return null;
  }
  if (turn.phase === 'stopped') {
    return {
      id: turn.id,
      question: q,
      kind: 'stopped',
      text: '已请求停止——上面是已生成的部分。',
      isRate: false,
      actions: [{ key: 'resume', label: '继续说完' }]
    };
  }
  if (turn.phase === 'error') {
    if (turn.rateLimited || turn.issueCode === 'rate') {
      return emptyState(turn, copy);
    }
    if (turn.issueCode) {
      return emptyState(turn, copy);
    }
    if (isInterruptError(turn)) {
      const actions: DockAction[] = [{ key: 'recover', label: '恢复挂起的确认' }];
      if (q) {
        actions.push({ key: 'new-session', label: '新建会话' });
      }
      return {
        id: turn.id,
        question: q,
        kind: 'interrupt',
        text: turn.errorMsg || '上一次的确认已失效，再发一遍就好',
        isRate: false,
        actions
      };
    }
    return {
      id: turn.id,
      question: q,
      kind: 'error',
      text: turn.errorMsg || '请求失败',
      isRate: false,
      actions: q ? [{ key: 'retry', label: '再问一次' }] : []
    };
  }
  if (turn.phase === 'done' && emptyTurn(turn)) {
    return emptyState(turn, copy);
  }
  return null;
}
