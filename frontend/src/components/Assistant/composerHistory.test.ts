import { describe, expect, it } from 'vitest';
import {
  PROMPT_HISTORY_MAX,
  appendPromptHistory,
  promptHistoryDown,
  promptHistoryUp,
  readPromptHistory
} from './composerHistory';

/** Q10-13 输入区 ↑↓ 多步提问历史：读取兼容 / 连续去重 / 上限 30 / 导航状态机 */
describe('composerHistory · 多步提问历史纯函数（Q10-13）', () => {
  it('读取：坏数据/非字符串项过滤，旧数据里的连续重复原样保留（读取不做迁移去重）', () => {
    expect(readPromptHistory(null)).toEqual([]);
    expect(readPromptHistory('')).toEqual([]);
    expect(readPromptHistory('not-json')).toEqual([]);
    expect(readPromptHistory('{"a":1}')).toEqual([]);
    expect(readPromptHistory(JSON.stringify(['A', 'A', 'B', 12, null, '  C  ']))).toEqual(['A', 'A', 'B', '  C  ']);
  });

  it('追加：只过滤与最后一条 trim 后相同的连续重复；内部空白/大小写不同照常追加', () => {
    const base = ['A'];
    expect(appendPromptHistory(base, '  A  ')).toBe(base);
    expect(appendPromptHistory(base, '')).toBe(base);
    expect(appendPromptHistory(base, '   ')).toBe(base);

    const diff = appendPromptHistory(['A B'], 'A  B');
    expect(diff).toEqual(['A B', 'A  B']);
    expect(appendPromptHistory(['A', 'B'], 'A')).toEqual(['A', 'B', 'A']);
    // 首尾空白存为 trim 后文本
    expect(appendPromptHistory(['A'], ' B ')).toEqual(['A', 'B']);
  });

  it('上限 30：超出丢掉最旧一条', () => {
    expect(PROMPT_HISTORY_MAX).toBe(30);
    const full = Array.from({ length: 30 }, (_, i) => `q${i + 1}`);
    const next = appendPromptHistory(full, 'q31');
    expect(next).toHaveLength(30);
    expect(next[0]).toBe('q2');
    expect(next[29]).toBe('q31');
    expect(full).toHaveLength(30);
  });

  it('↑ 从空草稿进入历史：召回最新一条并记住原草稿；继续 ↑ 逐步往前，到最旧停住', () => {
    const list = ['第一问', '第二问', '第三问'];
    let nav = { index: -1, savedDraft: '' };
    const up1 = promptHistoryUp(list, nav, '');
    expect(up1.text).toBe('第三问');
    nav = up1.nav;
    const up2 = promptHistoryUp(list, nav, '第三问');
    expect(up2.text).toBe('第二问');
    nav = up2.nav;
    const up3 = promptHistoryUp(list, nav, '第二问');
    expect(up3.text).toBe('第一问');
    nav = up3.nav;
    const up4 = promptHistoryUp(list, nav, '第一问');
    expect(up4.text).toBe('第一问');
    expect(up4.nav.index).toBe(0);
  });

  it('↓ 往回走（从旧到新）；在最新一条再 ↓ 恢复进入历史前的草稿并退出浏览态', () => {
    const list = ['A', 'B'];
    const entered = promptHistoryUp(list, { index: -1, savedDraft: '' }, '');
    expect(entered.text).toBe('B');
    expect(entered.nav).toEqual({ index: 1, savedDraft: '' });
    // 已是最新一条：再 ↓ 退出浏览并恢复进入前的草稿（空串）
    const exitAtNewest = promptHistoryDown(list, entered.nav, 'B');
    expect(exitAtNewest.text).toBe('');
    expect(exitAtNewest.nav).toEqual({ index: -1, savedDraft: '' });

    // 从最旧一条 ↑ 后再按两次 ↓：先回到较新一条，再退出恢复原草稿
    const upToOldest = promptHistoryUp(list, entered.nav, 'B');
    expect(upToOldest.text).toBe('A');
    expect(upToOldest.nav.index).toBe(0);
    const down = promptHistoryDown(list, upToOldest.nav, 'A');
    expect(down.text).toBe('B');
    expect(down.nav.index).toBe(1);
    const exit = promptHistoryDown(list, down.nav, 'B');
    expect(exit.text).toBe('');
    expect(exit.nav).toEqual({ index: -1, savedDraft: '' });
  });

  it('非空草稿且不在浏览态：↑ 不接管返回 null（保留光标导航）；浏览态 ↓ 到最后才恢复原草稿', () => {
    const list = ['A', 'B'];
    const ignored = promptHistoryUp(list, { index: -1, savedDraft: '' }, '正在写的话');
    expect(ignored.text).toBeNull();
    expect(ignored.nav).toEqual({ index: -1, savedDraft: '' });

    // 空列表不接管
    const empty = promptHistoryUp([], { index: -1, savedDraft: '' }, '');
    expect(empty.text).toBeNull();
    const emptyDown = promptHistoryDown([], { index: -1, savedDraft: '' }, '');
    expect(emptyDown.text).toBeNull();

    // 浏览态中按 ↓ 未到最新：继续在历史里走，不清空
    const nav = { index: 0, savedDraft: '原草稿' };
    const mid = promptHistoryDown(['A', 'B'], nav, 'A');
    expect(mid.text).toBe('B');
    expect(mid.nav).toEqual({ index: 1, savedDraft: '原草稿' });
  });
});
