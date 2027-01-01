/**
 * Q10-26 会话内查找纯逻辑：在已加载的回合里找文本（问题 / 回答正文 / 思考 / 步骤摘要 / 报错），
 * 以及计数与循环索引。不碰 DOM、不发请求。
 *
 * 查找范围口径：
 * - current：当前会话已加载的回合（见 findTurnMatches）；
 * - all：全部会话（后端没有消息全文检索接口，走 listConversations({ keyword }) 的标题模糊检索，见工作台）。
 */
import type { AssistantTurn } from './useAssistant';

export type FindScope = 'current' | 'all';

export type FindMatchField = 'question' | 'answer' | 'think' | 'step' | 'error';

export interface FindMatch {
  turnId: string;
  /** 1-based 轮次序号（展示/定位提示用） */
  turnIndex: number;
  field: FindMatchField;
  snippet: string;
  /** 命中位置在字段文本内的下标（测试/高亮扩展用） */
  offset: number;
}

export function stripHtmlText(raw: string): string {
  return (raw ?? '')
    .replace(/<[^>]*>/g, ' ')
    .replace(/&nbsp;/gi, ' ')
    .replace(/&lt;/gi, '<')
    .replace(/&gt;/gi, '>')
    .replace(/&amp;/gi, '&')
    .replace(/\s+/g, ' ');
}

/** 命中点居中截一小段，两端有截断时加省略号 */
export function findMatchSnippet(text: string, index: number, length: number, radius = 24): string {
  const src = text ?? '';
  const start = Math.max(0, index - radius);
  const end = Math.min(src.length, index + Math.max(0, length) + radius);
  const prefix = start > 0 ? '…' : '';
  const suffix = end < src.length ? '…' : '';
  return `${prefix}${src.slice(start, end).replace(/\s+/g, ' ').trim()}${suffix}`;
}

function turnFields(turn: AssistantTurn): Array<{ field: FindMatchField; text: string }> {
  const out: Array<{ field: FindMatchField; text: string }> = [];
  if (turn.question) {
    out.push({ field: 'question', text: turn.question });
  }
  const answerRaw = turn.answerHtml || turn.bufText || '';
  const answer = stripHtmlText(answerRaw);
  if (answer) {
    out.push({ field: 'answer', text: answer });
  }
  if (turn.thinkText) {
    out.push({ field: 'think', text: turn.thinkText });
  }
  for (const step of turn.steps ?? []) {
    const stepText = [step.brief, step.verb, step.name].filter((x) => typeof x === 'string' && x.trim()).join(' ');
    if (stepText) {
      out.push({ field: 'step', text: stepText });
    }
  }
  if (turn.errorMsg) {
    out.push({ field: 'error', text: turn.errorMsg });
  }
  return out;
}

/** 在给定回合列表里做大小写不敏感的文本匹配；同一字段多处命中分别计数 */
export function findTurnMatches(turns: readonly AssistantTurn[] | null | undefined, query: string): FindMatch[] {
  const needle = String(query ?? '').trim().toLowerCase();
  if (!needle) {
    return [];
  }
  const out: FindMatch[] = [];
  (turns ?? []).forEach((turn, ti) => {
    for (const { field, text } of turnFields(turn)) {
      const lower = text.toLowerCase();
      let from = 0;
      while (from <= lower.length - needle.length) {
        const idx = lower.indexOf(needle, from);
        if (idx < 0) {
          break;
        }
        out.push({
          turnId: turn.id,
          turnIndex: ti + 1,
          field,
          snippet: findMatchSnippet(text, idx, needle.length),
          offset: idx
        });
        from = idx + needle.length;
      }
    }
  });
  return out;
}

/** 循环推进匹配下标（到边界回绕）；没有匹配返回 -1 */
export function cycleFindIndex(current: number, total: number, delta: number): number {
  if (!Number.isFinite(total) || total <= 0) {
    return -1;
  }
  const cur = Number.isFinite(current) ? Math.trunc(current) : 0;
  const step = Number.isFinite(delta) ? Math.trunc(delta) : 0;
  return (((cur + step) % total) + total) % total;
}

/**
 * Q5-1 D15：查找条步进。
 * 首次确认（applied=false）落在当前展示的首项（index 0），不先跳过首项；
 * 已确认后按 delta 前后移动并回绕（Enter 向下 / Shift+Enter 向上）。没有匹配不进入已确认态。
 */
export function advanceFindIndex(current: number, total: number, delta: number, applied: boolean): { index: number; applied: boolean } {
  if (!Number.isFinite(total) || total <= 0) {
    return { index: 0, applied: false };
  }
  if (!applied) {
    return { index: 0, applied: true };
  }
  const cur = Number.isFinite(current) ? Math.min(Math.max(Math.trunc(current), 0), total - 1) : 0;
  return { index: cycleFindIndex(cur, total, delta), applied: true };
}

/** Q5-1 D12：任务列表「在已加载的任务中查找」开关。收起立即清空过滤词（恢复已加载列表），重新展开是空框 */
export function nextTaskSearchState(open: boolean, kw: string): { open: boolean; kw: string } {
  const next = !open;
  return { open: next, kw: next ? kw : '' };
}

/** 计数文案：当前第几个/共几个；没有匹配显示 0/0 */
export function findCountText(index: number, total: number): string {
  if (!Number.isFinite(total) || total <= 0) {
    return '0/0';
  }
  const safe = Math.min(Math.max(Number.isFinite(index) ? Math.trunc(index) : 0, 0), total - 1);
  return `${safe + 1}/${total}`;
}
