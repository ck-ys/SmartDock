import { describe, expect, it } from 'vitest';
import type { AssistantTurn } from './useAssistant';
import { advanceFindIndex, cycleFindIndex, findCountText, findMatchSnippet, findTurnMatches, nextTaskSearchState } from './conversationFind';

const turn = (over: Partial<AssistantTurn>): AssistantTurn =>
  ({
    id: over.id ?? 't1',
    question: over.question ?? '',
    answerHtml: over.answerHtml ?? '',
    bufText: over.bufText ?? '',
    thinkText: over.thinkText ?? '',
    errorMsg: over.errorMsg ?? '',
    steps: over.steps ?? [],
    phase: over.phase ?? 'done'
  }) as AssistantTurn;

describe('conversationFind · 会话内查找纯逻辑（Q10-26）', () => {
  it('空查询/纯空白不产生匹配', () => {
    const turns = [turn({ id: 'a', question: '周报怎么写', answerHtml: '先写结论' })];
    expect(findTurnMatches(turns, '')).toEqual([]);
    expect(findTurnMatches(turns, '   ')).toEqual([]);
    expect(findTurnMatches([], '周报')).toEqual([]);
  });

  it('在问题、回答正文（去 HTML 标签）、思考、步骤名与报错里查找；大小写不敏感；同一字段多次出现都算', () => {
    const turns = [
      turn({ id: 't1', question: '周报周报怎么写' }),
      turn({
        id: 't2',
        answerHtml: '<p>先写 <b>周报</b> 的结论</p>',
        thinkText: '考虑周报结构',
        steps: [{ id: 's1', name: 'query', verb: '查询', brief: '查周报数据', argsText: '', resultFull: '', status: 'ok', startedAt: 0, durMs: 0 }] as never
      }),
      turn({ id: 't3', errorMsg: '周报接口超时' })
    ];
    const matches = findTurnMatches(turns, '周报');
    expect(matches.map((m) => m.turnId)).toEqual(['t1', 't1', 't2', 't2', 't2', 't3']);
    expect(matches[0]).toMatchObject({ turnId: 't1', turnIndex: 1, field: 'question' });
    expect(matches[2]).toMatchObject({ turnId: 't2', turnIndex: 2, field: 'answer' });
    expect(matches[2].snippet).toContain('周报');
    expect(matches[2].snippet).not.toContain('<b>');
    // 大小写不敏感（英文）
    const en = [turn({ id: 'e1', question: 'Deploy CheckList', answerHtml: 'checklist done' })];
    expect(findTurnMatches(en, 'checkLIST')).toHaveLength(2);
  });

  it('片段截取：命中点居中且两端省略，短文本原样', () => {
    expect(findMatchSnippet('hello world', 0, 5)).toBe('hello world');
    const long = 'a'.repeat(60) + 'needle' + 'b'.repeat(60);
    const snip = findMatchSnippet(long, 60, 6);
    expect(snip.startsWith('…')).toBe(true);
    expect(snip.endsWith('…')).toBe(true);
    expect(snip).toContain('needle');
  });

  it('循环索引：上一个/下一个到边界回绕；没有匹配返回 -1；计数文案', () => {
    expect(cycleFindIndex(0, 3, 1)).toBe(1);
    expect(cycleFindIndex(2, 3, 1)).toBe(0);
    expect(cycleFindIndex(0, 3, -1)).toBe(2);
    expect(cycleFindIndex(1, 1, 1)).toBe(0);
    expect(cycleFindIndex(0, 0, 1)).toBe(-1);
    expect(findCountText(0, 3)).toBe('1/3');
    expect(findCountText(2, 3)).toBe('3/3');
    expect(findCountText(-1, 0)).toBe('0/0');
  });

  it('Q5-1 D15：查找首次确认从首项开始，之后回车向下、Shift+回车向上并回绕', () => {
    // 首次确认前计数已显示 1/2（index 0），但还没打开任何一条 → 首次回车必须落在首项
    expect(advanceFindIndex(0, 2, 1, false)).toEqual({ index: 0, applied: true });
    // 首次就算按 Shift+Enter（向上）也从首项开始
    expect(advanceFindIndex(0, 2, -1, false)).toEqual({ index: 0, applied: true });
    // 已确认后：回车下一条，到末尾回绕
    expect(advanceFindIndex(0, 2, 1, true)).toEqual({ index: 1, applied: true });
    expect(advanceFindIndex(1, 2, 1, true)).toEqual({ index: 0, applied: true });
    // Shift+Enter 上一条，到开头回绕
    expect(advanceFindIndex(0, 2, -1, true)).toEqual({ index: 1, applied: true });
    expect(advanceFindIndex(1, 2, -1, true)).toEqual({ index: 0, applied: true });
    // 没有匹配：不进入已确认态
    expect(advanceFindIndex(0, 0, 1, false)).toEqual({ index: 0, applied: false });
    expect(advanceFindIndex(0, 0, 1, true)).toEqual({ index: 0, applied: false });
    expect(advanceFindIndex(9, 3, 1, true)).toEqual({ index: 0, applied: true });
  });

  it('Q5-1 D12：任务列表搜索收起时立即清空过滤词，重新展开是空框', () => {
    expect(nextTaskSearchState(true, '其他季度盘点')).toEqual({ open: false, kw: '' });
    expect(nextTaskSearchState(false, '')).toEqual({ open: true, kw: '' });
    expect(nextTaskSearchState(false, '')).toEqual({ open: true, kw: '' });
  });
});
