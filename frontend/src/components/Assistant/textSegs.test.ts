import { describe, expect, it } from 'vitest';
import { buildTextSegViews, normalizeTextSegs, visibleLenForSeg } from './textSegs';
import type { TextSeg } from './useAssistant';

/**
 * 过程行时间线（2026-12-20 拍板 Q1-1）：正文分段纯函数。
 * 判据：新数据按 textSegs 分段；老数据无分段合成单段排最后；流式可见字数按累计偏移折算；
 * 整段是否定稿看「本段完成且 shownLen 覆盖到本段末尾」（streamOutput 关时等 streamDone 才整段出）。
 */
function seg(id: string, text: string, seq: number, done = true): TextSeg {
  return { id, text, seq, done };
}

describe('textSegs 正文分段纯函数', () => {
  it('新数据：有 textSegs 直接用，不再合成兜底段', () => {
    const list = [seg('tx1', '第一段', 2), seg('tx2', '第二段', 8)];
    const out = normalizeTextSegs({ textSegs: list, bufText: '第一段第二段', answerHtml: '<p>x</p>' });
    expect(out).toBe(list);
  });

  it('老数据：没有 textSegs 但有正文/answerHtml → 合成单段排最后', () => {
    const out = normalizeTextSegs({ textSegs: [], bufText: '旧回答', answerHtml: '<p>旧回答</p>' });
    expect(out).toHaveLength(1);
    // 期望值写死 Number.MAX_SAFE_INTEGER（不从被测源码 import 常量，防常量改错时测试跟着变绿）
    expect(out[0]).toMatchObject({ id: 'legacy-text', text: '旧回答', seq: Number.MAX_SAFE_INTEGER, done: true });
    expect(normalizeTextSegs({ textSegs: [], bufText: '', answerHtml: '' })).toEqual([]);
  });

  it('流式可见字数：按累计偏移折算，不越界', () => {
    expect(visibleLenForSeg(0, 3, 5)).toBe(3);
    expect(visibleLenForSeg(4, 3, 5)).toBe(0);
    expect(visibleLenForSeg(4, 6, 5)).toBe(2);
    expect(visibleLenForSeg(4, 100, 5)).toBe(5);
  });

  it('分段视图：done 且 shownLen 覆盖到段尾才算整段定稿', () => {
    const views = buildTextSegViews({
      textSegs: [seg('tx1', '第一段', 2), seg('tx2', '第二段', 8)],
      shownLen: 4,
      streamDone: false
    });
    expect(views.map((v) => v.full)).toEqual([true, false]);
    expect(views.map((v) => v.visible)).toEqual([3, 1]);
    expect(views[1].isLast).toBe(true);
  });

  it('streamOutput 关：段已 done 但 shownLen 还没追上 → 不算定稿（先不出 md）', () => {
    const views = buildTextSegViews({
      textSegs: [seg('tx1', '第一段', 2)],
      shownLen: 0,
      streamDone: false
    });
    expect(views[0].full).toBe(false);
    expect(views[0].visible).toBe(0);
  });

  it('段未 done 且回合未收尾：即使 shownLen 已覆盖全文也不算定稿（流式分支）', () => {
    const views = buildTextSegViews({
      textSegs: [seg('tx1', '第一段', 2, false)],
      shownLen: 100,
      streamDone: false
    });
    expect(views[0].full).toBe(false);
    expect(views[0].visible).toBe(3);
  });

  it('老数据有 answerHtml：单段直接定稿（历史回放/固定夹具）', () => {
    const views = buildTextSegViews({ textSegs: [], bufText: '', answerHtml: '<p>好</p>', shownLen: 0, streamDone: true });
    expect(views).toHaveLength(1);
    expect(views[0].legacy).toBe(true);
    expect(views[0].full).toBe(true);
  });

  it('停止/错误/断线收尾（streamDone=true 但没收到 TEXT_MESSAGE_END）也按定稿 md 渲染', () => {
    const views = buildTextSegViews({
      textSegs: [seg('tx1', '半截回答', 2, false)],
      shownLen: 4,
      streamDone: true
    });
    expect(views[0].full).toBe(true);
    expect(views[0].visible).toBe(4);
  });

  it('空正文段（START+END 没有字）不留在时间线；全部为空且无正文时返回空', () => {
    expect(normalizeTextSegs({ textSegs: [seg('tx1', '', 2, true)], bufText: '', answerHtml: '' })).toEqual([]);
    const views = buildTextSegViews({
      textSegs: [seg('tx1', '', 2, true), seg('tx2', '有字', 3, true)],
      shownLen: 2,
      streamDone: true
    });
    expect(views.map((v) => v.seg.text)).toEqual(['有字']);
  });
});
