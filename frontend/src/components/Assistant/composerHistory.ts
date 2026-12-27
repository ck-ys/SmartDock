/**
 * Q10-13 输入区提问历史纯函数（↑↓ 多步召回）。
 * 口径对齐 ZCode：
 * - 读取旧数据不合并不去重（保持原顺序与重复项）；
 * - 新提交只在 trim() 后与最后一条相同才跳过，否则追加并只留最近 30 条；
 * - 空草稿或已在浏览态才接管 ↑；↓ 走到最新再按一次恢复进入历史前的草稿。
 */
export const PROMPT_HISTORY_MAX = 30;

export interface PromptHistoryNav {
  /** -1 = 未在浏览历史；>=0 指向当前展示的历史下标（0=最旧） */
  index: number;
  /** 进入历史前输入框里的原草稿（通常为空串） */
  savedDraft: string;
}

export function readPromptHistory(raw: string | null | undefined): string[] {
  if (!raw) return [];
  try {
    const parsed = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    return parsed.filter((x): x is string => typeof x === 'string');
  } catch {
    return [];
  }
}

export function appendPromptHistory(list: string[], text: string): string[] {
  const trimmed = String(text ?? '').trim();
  if (!trimmed) return list;
  const cur = Array.isArray(list) ? list : [];
  const last = cur[cur.length - 1];
  if (last !== undefined && String(last).trim() === trimmed) {
    return cur;
  }
  const next = [...cur, trimmed];
  return next.length > PROMPT_HISTORY_MAX ? next.slice(next.length - PROMPT_HISTORY_MAX) : next;
}

export interface PromptHistoryStep {
  nav: PromptHistoryNav;
  /** null = 本次按键不接管（保留输入框默认行为） */
  text: string | null;
}

/** ↑：空草稿时进入历史取最新；已在浏览态则逐步往前（到最旧停住）；其它情况不接管 */
export function promptHistoryUp(list: string[], nav: PromptHistoryNav, draft: string): PromptHistoryStep {
  const items = Array.isArray(list) ? list : [];
  if (!items.length) {
    return { nav, text: null };
  }
  if (nav.index < 0) {
    if (String(draft ?? '') !== '') {
      return { nav, text: null };
    }
    const idx = items.length - 1;
    return { nav: { index: idx, savedDraft: String(draft ?? '') }, text: items[idx] };
  }
  const idx = Math.max(0, Math.min(nav.index, items.length - 1));
  const nextIdx = Math.max(0, idx - 1);
  return { nav: { ...nav, index: nextIdx }, text: items[nextIdx] };
}

/** ↓：仅在浏览态接管；逐步往后，过了最新一条则退出浏览并恢复进入前的草稿 */
export function promptHistoryDown(list: string[], nav: PromptHistoryNav, draft: string): PromptHistoryStep {
  const items = Array.isArray(list) ? list : [];
  if (nav.index < 0 || !items.length) {
    return { nav, text: null };
  }
  if (nav.index >= items.length - 1) {
    return { nav: { index: -1, savedDraft: '' }, text: nav.savedDraft };
  }
  const nextIdx = nav.index + 1;
  return { nav: { ...nav, index: nextIdx }, text: items[nextIdx] };
}

export function resetPromptHistoryNav(): PromptHistoryNav {
  return { index: -1, savedDraft: '' };
}
