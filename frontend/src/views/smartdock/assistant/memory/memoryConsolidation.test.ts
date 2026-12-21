import { describe, expect, it } from 'vitest';
import type {
  AssistantMemoryConsolidationBatch,
  AssistantMemoryConsolidationMerge,
  AssistantMemoryConsolidationRuleDedup
} from '@/api/smartdock/assistant';
import {
  consolidationAbsorbed,
  consolidationAfterText,
  consolidationArchived,
  consolidationCardTime,
  consolidationGone,
  consolidationGoneText,
  consolidationLastText,
  consolidationMemoryTitle,
  consolidationMerges,
  consolidationReasonLabel,
  consolidationRuleDedup,
  consolidationStatusLabel,
  consolidationSummaryFallback,
  consolidationVisibleActions,
  hasConsolidationChanges,
  memoryConsolidateModeOf,
  normalizeConsolidationBatches
} from './memoryView';

/** 测试基准「现在」：本地时间 2026-12-20 15:30（不传 Z，避免测试机时区差异） */
const NOW = new Date(2026, 11, 20, 15, 30, 0);

describe('memoryView P3：租户自动整理模式读取', () => {
  it('只有 consolidate 严格等于 auto 才是 auto，缺键 / 其它值 / 非法值默认 preview', () => {
    expect(memoryConsolidateModeOf(undefined)).toBe('preview');
    expect(memoryConsolidateModeOf(null)).toBe('preview');
    expect(memoryConsolidateModeOf({})).toBe('preview');
    expect(memoryConsolidateModeOf({ consolidate: 'preview' })).toBe('preview');
    expect(memoryConsolidateModeOf({ consolidate: 'auto' })).toBe('auto');
    expect(memoryConsolidateModeOf({ consolidate: 'AUTO' })).toBe('preview');
    expect(memoryConsolidateModeOf({ consolidate: ' auto ' })).toBe('preview');
    expect(memoryConsolidateModeOf({ consolidate: 'yes' })).toBe('preview');
  });
});

describe('memoryView P3：「上次整理」时间文案', () => {
  it('今天 → 今天 HH:mm；昨天 → 昨天 HH:mm；更早 → M 月 D 日 HH:mm', () => {
    expect(consolidationLastText('2026-12-20T09:10:00', NOW)).toBe('今天 09:10');
    expect(consolidationLastText('2026-12-20T00:00:00', NOW)).toBe('今天 00:00');
    expect(consolidationLastText('2026-12-19T23:05:00', NOW)).toBe('昨天 23:05');
    expect(consolidationLastText('2026-12-18T08:03:00', NOW)).toBe('12 月 18 日 08:03');
    expect(consolidationLastText('2025-01-02T03:04:00', NOW)).toBe('1 月 2 日 03:04');
  });

  it('now 支持字符串 / Date；跨月跨年的昨天也认得出', () => {
    const newYear = new Date(2026, 0, 1, 8, 0, 0);
    expect(consolidationLastText('2025-12-31T22:15:00', newYear)).toBe('昨天 22:15');
    expect(consolidationLastText('2026-12-20T09:10:00', '2026-12-20T12:00:00')).toBe('今天 09:10');
  });

  it('空值 / 坏日期返回空串（不显示这段）', () => {
    expect(consolidationLastText(null, NOW)).toBe('');
    expect(consolidationLastText(undefined, NOW)).toBe('');
    expect(consolidationLastText('', NOW)).toBe('');
    expect(consolidationLastText('   ', NOW)).toBe('');
    expect(consolidationLastText('not a date', NOW)).toBe('');
    expect(consolidationLastText('2026-13-45T99:99:99', NOW)).toBe('');
  });

  it('consolidationCardTime 与 lastText 同口径；坏日期 / 空返回空串', () => {
    expect(consolidationCardTime('2026-12-20T09:10:00', NOW)).toBe('今天 09:10');
    expect(consolidationCardTime('2026-12-19T09:10:00', NOW)).toBe('昨天 09:10');
    expect(consolidationCardTime('2026-12-01T09:10:00', NOW)).toBe('12 月 1 日 09:10');
    expect(consolidationCardTime(null, NOW)).toBe('');
    expect(consolidationCardTime('bad', NOW)).toBe('');
  });
});

describe('memoryView P3：状态与触发原因文案', () => {
  it('七种状态各有文字徽章文案；认不出的原样返回；空值返回空串', () => {
    expect(consolidationStatusLabel('PLANNED')).toBe('计划中');
    expect(consolidationStatusLabel('PREVIEW')).toBe('待你看');
    expect(consolidationStatusLabel('APPLIED')).toBe('已应用');
    expect(consolidationStatusLabel('DISCARDED')).toBe('已丢弃');
    expect(consolidationStatusLabel('RESTORED')).toBe('已还原');
    expect(consolidationStatusLabel('FAILED')).toBe('失败');
    expect(consolidationStatusLabel('PARTIAL')).toBe('部分成功');
    expect(consolidationStatusLabel('MYSTERY')).toBe('MYSTERY');
    expect(consolidationStatusLabel(null)).toBe('');
    expect(consolidationStatusLabel(undefined)).toBe('');
  });

  it('触发原因：COUNT_40 / DAILY_5 转人话，认不出的原样返回，空值返回空串', () => {
    expect(consolidationReasonLabel('COUNT_40')).toBe('记多了（到 40 条）');
    expect(consolidationReasonLabel('DAILY_5')).toBe('隔久了 · 聊了 5 段');
    expect(consolidationReasonLabel('CUSTOM_REASON')).toBe('CUSTOM_REASON');
    expect(consolidationReasonLabel(null)).toBe('');
    expect(consolidationReasonLabel(undefined)).toBe('');
  });
});

describe('memoryView P3：摘要兜底与可见动作', () => {
  const batch = (partial: Partial<AssistantMemoryConsolidationBatch>): AssistantMemoryConsolidationBatch => ({
    id: '7202',
    ...partial
  });

  it('优先用 summaryText；为空按 merges / archived / ruleDedup 条数兜底拼一句', () => {
    expect(consolidationSummaryFallback(batch({ summaryText: '  后端写的摘要  ' }))).toBe('后端写的摘要');
    expect(
      consolidationSummaryFallback(
        batch({
          summaryText: '   ',
          merges: [{ keeperId: '1', keeperTitle: '甲' }, { keeperId: '2', keeperTitle: '乙' }],
          archived: [{ id: '3', title: '丙' }],
          ruleDedup: [
            { keeperId: '4', keeperTitle: '丁', gone: [] },
            { keeperId: '5', keeperTitle: '戊', gone: [] },
            { keeperId: '6', keeperTitle: '己', gone: [] }
          ]
        })
      )
    ).toBe('合并 2 组、归档 1 条、去重 3 条');
    expect(consolidationSummaryFallback(batch({ summaryText: null, merges: [], archived: null, ruleDedup: [] }))).toBe('');
    expect(consolidationSummaryFallback(batch({} as Partial<AssistantMemoryConsolidationBatch>))).toBe('');
    expect(consolidationSummaryFallback(batch({ summaryText: null, merges: undefined, archived: undefined, ruleDedup: undefined }))).toBe('');
    expect(consolidationSummaryFallback(null)).toBe('');
    expect(consolidationSummaryFallback(undefined)).toBe('');
  });

  it('按状态算可见动作：PREVIEW 应用/丢弃，APPLIED 撤销，其它没有按钮', () => {
    expect(consolidationVisibleActions('PREVIEW')).toEqual(['apply', 'discard']);
    expect(consolidationVisibleActions('APPLIED')).toEqual(['restore']);
    for (const s of ['PLANNED', 'DISCARDED', 'RESTORED', 'FAILED', 'PARTIAL', 'UNKNOWN', '', null, undefined]) {
      expect(consolidationVisibleActions(s)).toEqual([]);
    }
  });
});

describe('memoryView P3：列表与子数组归一（缺失 / null 当空数组）', () => {
  const valid: AssistantMemoryConsolidationBatch[] = [
    { id: '7202', status: 'PREVIEW' },
    { id: 7203, status: 'APPLIED' }
  ];

  it('列表：null / undefined / 非数组 → 空数组；数组过滤非对象项', () => {
    expect(normalizeConsolidationBatches(null)).toEqual([]);
    expect(normalizeConsolidationBatches(undefined)).toEqual([]);
    expect(normalizeConsolidationBatches({})).toEqual([]);
    expect(normalizeConsolidationBatches('bad')).toEqual([]);
    expect(normalizeConsolidationBatches([])).toEqual([]);
    expect(normalizeConsolidationBatches(valid)).toEqual(valid);
    expect(normalizeConsolidationBatches([valid[0], null, 'x', 1, valid[1]])).toEqual(valid);
  });

  it('merges / archived / ruleDedup 缺失或 null → 空数组；数组原样返回', () => {
    const empty = { id: '1' } as AssistantMemoryConsolidationBatch;
    const missing = { id: '1', merges: null, archived: undefined, ruleDedup: null } as AssistantMemoryConsolidationBatch;
    for (const b of [empty, missing, null, undefined]) {
      expect(consolidationMerges(b)).toEqual([]);
      expect(consolidationArchived(b)).toEqual([]);
      expect(consolidationRuleDedup(b)).toEqual([]);
      expect(hasConsolidationChanges(b)).toBe(false);
    }
    const m: AssistantMemoryConsolidationMerge[] = [{ keeperId: '1', absorbed: [] }];
    const a = [{ id: '2', title: '归档' }];
    const r: AssistantMemoryConsolidationRuleDedup[] = [{ keeperId: '3', gone: [] }];
    const full = { id: '1', merges: m, archived: a, ruleDedup: r } as AssistantMemoryConsolidationBatch;
    expect(consolidationMerges(full)).toEqual(m);
    expect(consolidationArchived(full)).toEqual(a);
    expect(consolidationRuleDedup(full)).toEqual(r);
    expect(hasConsolidationChanges(full)).toBe(true);
    expect(hasConsolidationChanges({ id: '1', merges: [], archived: a, ruleDedup: [] } as AssistantMemoryConsolidationBatch)).toBe(true);
  });

  it('merge.absorbed / ruleDedup.gone 缺失或 null → 空数组', () => {
    expect(consolidationAbsorbed({ keeperId: '1' })).toEqual([]);
    expect(consolidationAbsorbed({ keeperId: '1', absorbed: null })).toEqual([]);
    expect(consolidationAbsorbed({ keeperId: '1', absorbed: [{ id: '2', title: '被并入' }] })).toEqual([
      { id: '2', title: '被并入' }
    ]);
    expect(consolidationAbsorbed(null)).toEqual([]);
    expect(consolidationGone({ keeperId: '1' })).toEqual([]);
    expect(consolidationGone({ keeperId: '1', gone: null })).toEqual([]);
    expect(consolidationGone({ keeperId: '1', gone: [{ id: '2', content: '重复内容' }] })).toEqual([
      { id: '2', content: '重复内容' }
    ]);
    expect(consolidationGone(null)).toEqual([]);
  });
});

describe('memoryView P3：卡片展示文案（标题 / 改成 / 去重正文截断）', () => {
  it('consolidationMemoryTitle：有标题用标题（去空白），没有标题用 #编号，都没有返回空串', () => {
    expect(consolidationMemoryTitle('  标题  ', '7202')).toBe('标题');
    expect(consolidationMemoryTitle('', '7202')).toBe('#7202');
    expect(consolidationMemoryTitle(null, 7202)).toBe('#7202');
    expect(consolidationMemoryTitle(null, null)).toBe('');
    expect(consolidationMemoryTitle(undefined, '')).toBe('');
  });

  it('consolidationAfterText：优先 content，再 title / summary / why / appliesWhen；全空返回空串', () => {
    expect(consolidationAfterText({ content: '新正文', title: '新标题' })).toBe('新正文');
    expect(consolidationAfterText({ content: '  ', title: '新标题' })).toBe('新标题');
    expect(consolidationAfterText({ summary: '新摘要' })).toBe('新摘要');
    expect(consolidationAfterText({ why: '新理由' })).toBe('新理由');
    expect(consolidationAfterText({ appliesWhen: '新场景' })).toBe('新场景');
    expect(consolidationAfterText({})).toBe('');
    expect(consolidationAfterText(null)).toBe('');
    expect(consolidationAfterText(undefined)).toBe('');
  });

  it('consolidationGoneText：只取前 60 字，超长加省略号；较短原样；空值返回空串', () => {
    const long = '一'.repeat(60) + '二三四';
    expect(consolidationGoneText(long)).toBe('一'.repeat(60) + '…');
    expect(consolidationGoneText('一'.repeat(60))).toBe('一'.repeat(60));
    expect(consolidationGoneText('  重复内容  ')).toBe('重复内容');
    expect(consolidationGoneText(long, 10)).toBe('一'.repeat(10) + '…');
    expect(consolidationGoneText(null)).toBe('');
    expect(consolidationGoneText(undefined)).toBe('');
  });
});
