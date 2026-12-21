/**
 * 过程行时间线（2026-12-20 拍板 Q1-1）：正文分段纯函数。
 *
 * 新数据（存档带 textMark）按 textSegs 分段，正文插在它发生的位置；
 * 老数据（无 textSegs）合成单段排最后（seq=MAX），保持「过程在前、正文在后」。
 */
import type { TextSeg } from './useAssistant';

/** 老数据兜底段的位置：排在所有有 seq 的项之后 */
export const LEGACY_TEXT_SEQ = Number.MAX_SAFE_INTEGER;

export interface TextSegSource {
  textSegs?: TextSeg[] | null;
  bufText?: string;
  answerHtml?: string;
  /** 回合已收尾（停止/错误/断线/历史）：空正文段丢弃；未闭合段也按定稿渲染 */
  streamDone?: boolean;
}

/** 有分段用分段；没有就按老数据合成单段排最后（有正文或 answerHtml 才合成）。
 *  空正文段（START+END 没有字，或收尾时仍为空）不留在时间线。 */
export function normalizeTextSegs(src: TextSegSource): TextSeg[] {
  const raw = src.textSegs;
  if (raw && raw.length > 0) {
    const streamDone = !!src.streamDone;
    let kept = raw;
    if (raw.some((s) => s.text === '' && (s.done || streamDone))) {
      kept = raw.filter((s) => s.text !== '' || (!s.done && !streamDone));
    }
    if (kept.length > 0) {
      return kept;
    }
  }
  if (src.bufText || src.answerHtml) {
    return [
      {
        id: 'legacy-text',
        text: src.bufText || '',
        seq: LEGACY_TEXT_SEQ,
        done: true
      }
    ];
  }
  return [];
}

/** 一段在 shownLen 累计游标下的可见字数：前面段已占 offset，本段拿剩余 */
export function visibleLenForSeg(offset: number, shownLen: number, total: number): number {
  return Math.max(0, Math.min(total, shownLen - offset));
}

export interface TextSegView {
  seg: TextSeg;
  /** 前面段已占的字符数（不含分隔符） */
  offset: number;
  /** 本段可见字数（流式期用） */
  visible: number;
  /** 本段是否整段定稿（done 且 shownLen 已覆盖到段尾；老数据兜底段直接定稿） */
  full: boolean;
  /** 老数据兜底段（渲染层直接用聚合 answerHtml） */
  legacy: boolean;
  /** 时间线最后一段（中断徽标挂它后面） */
  isLast: boolean;
}

export interface TextSegBuildInput {
  textSegs?: TextSeg[] | null;
  bufText?: string;
  answerHtml?: string;
  shownLen: number;
  streamDone: boolean;
}

export function buildTextSegViews(src: TextSegBuildInput): TextSegView[] {
  const legacyList = !(src.textSegs && src.textSegs.some((s) => s.text !== '' || (!s.done && !src.streamDone)));
  const list = normalizeTextSegs(src);
  let offset = 0;
  return list.map((seg, i) => {
    const len = seg.text.length;
    const legacy = legacyList && seg.seq === LEGACY_TEXT_SEQ;
    const visible = legacy ? len : visibleLenForSeg(offset, src.shownLen, len);
    // 收尾（停止/错误/断线/历史）后未闭合的段也按定稿 md 渲染，不再永久停在流式分支
    const full = legacy || ((seg.done || src.streamDone) && offset + len <= src.shownLen);
    const view: TextSegView = {
      seg,
      offset,
      visible,
      full,
      legacy,
      isLast: i === list.length - 1
    };
    offset += len;
    return view;
  });
}
