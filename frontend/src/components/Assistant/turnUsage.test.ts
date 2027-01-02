import { describe, expect, it } from 'vitest';
import {
  formatExactTokens,
  formatUsageCount,
  hasUsageBreakdown,
  normalizeUsageAmount,
  normalizeUsageCount,
  usageButtonTitle,
  usageChipLabel,
  usageNote,
  usagePopupTitle
} from './turnUsage';

const usage = { tokens: 20706, costEstimated: false, costCredits: 0, costWalletYuan: null };

describe('cost_meta 数值归一', () => {
  it('计数只收有限非负安全整数，兼容严格数字字符串', () => {
    expect(normalizeUsageCount(20706)).toBe(20706);
    expect(normalizeUsageCount('20706')).toBe(20706);
    expect(normalizeUsageCount('0')).toBe(0);
    expect(normalizeUsageCount('')).toBeNull();
    expect(normalizeUsageCount('12px')).toBeNull();
    expect(normalizeUsageCount('0x10')).toBeNull();
    expect(normalizeUsageCount(-1)).toBeNull();
    expect(normalizeUsageCount(1.5)).toBeNull();
    expect(normalizeUsageCount(Infinity)).toBeNull();
    expect(normalizeUsageCount(Number.MAX_SAFE_INTEGER + 1)).toBeNull();
    expect(normalizeUsageCount(null)).toBeNull();
    expect(normalizeUsageCount(undefined)).toBeNull();
  });

  it('金额只收有限非负数字，兼容严格数字字符串', () => {
    expect(normalizeUsageAmount(0)).toBe(0);
    expect(normalizeUsageAmount(0.37)).toBe(0.37);
    expect(normalizeUsageAmount('0.0123')).toBe(0.0123);
    expect(normalizeUsageAmount('-1')).toBeNull();
    expect(normalizeUsageAmount('abc')).toBeNull();
    expect(normalizeUsageAmount('12px')).toBeNull();
    expect(normalizeUsageAmount(Infinity)).toBeNull();
    expect(normalizeUsageAmount(null)).toBeNull();
  });
});

describe('回答用量格式化', () => {
  it.each([
    [0, '0'],
    [9999, '9,999'],
    [10000, '1 万'],
    [20706, '2.1 万'],
    [99950, '10 万']
  ])('简写 %s 为 %s', (tokens, expected) => {
    expect(formatUsageCount(tokens)).toBe(expected);
  });

  it('明细显示精确千分位', () => {
    expect(formatExactTokens(20706)).toBe('20,706');
    expect(formatExactTokens(0)).toBe('0');
  });

  it.each([-1, NaN, Infinity])('非法用量 %s 格式化为 0', (tokens) => {
    expect(formatUsageCount(tokens)).toBe('0');
    expect(formatExactTokens(tokens)).toBe('0');
  });
});

describe('回答用量入口和明细文案', () => {
  it('主行区分估算与模型回传用量，拆出前缀、数值与单位', () => {
    expect(usageChipLabel({ ...usage, costEstimated: true })).toEqual({ prefix: '约', value: '2.1', unit: '万 tokens' });
    expect(usageChipLabel(usage)).toEqual({ prefix: '', value: '2.1', unit: '万 tokens' });
    expect(usageChipLabel({ ...usage, tokens: 4820 })).toEqual({ prefix: '', value: '4,820', unit: 'tokens' });
    expect(usageChipLabel({ ...usage, tokens: 4820, costEstimated: true })).toEqual({
      prefix: '约',
      value: '4,820',
      unit: 'tokens'
    });
    expect(usageChipLabel({ ...usage, tokens: 99950 })).toEqual({ prefix: '', value: '10', unit: '万 tokens' });
  });

  it('主行优先显示套餐积分，其次显示钱包余额', () => {
    expect(usageChipLabel({ ...usage, costCredits: 12, costWalletYuan: 0.125 })).toEqual({
      prefix: '已扣',
      value: '12',
      unit: '积分'
    });
    expect(usageChipLabel({ ...usage, costWalletYuan: 0.125 })).toEqual({
      prefix: '已扣',
      value: '¥0.125',
      unit: ''
    });
  });

  it.each([
    [0.32, '¥0.32'],
    [0.0036, '¥0.0036'],
    [0.125, '¥0.125'],
    [10, '¥10.00'],
    [0.1, '¥0.10'],
    [12345.6789, '¥12,345.6789']
  ])('钱包余额 %s 只去掉分位以后的尾零，与四位明细一致', (wallet, expected) => {
    expect(usageChipLabel({ ...usage, costWalletYuan: wallet })).toEqual({
      prefix: '已扣',
      value: expected,
      unit: ''
    });
  });

  it('无扣费或用量时返回兜底文案', () => {
    expect(usageChipLabel({ ...usage, tokens: 0, costEstimated: true })).toEqual({ prefix: '', value: '本轮明细', unit: '' });
    expect(usageChipLabel({ ...usage, tokens: null })).toEqual({ prefix: '', value: '本轮明细', unit: '' });
  });

  it('弹层标题随实际扣费变化', () => {
    expect(usagePopupTitle(usage)).toBe('本轮模型用量');
    expect(usagePopupTitle({ ...usage, costCredits: 12 })).toBe('本轮扣费明细');
    expect(usagePopupTitle({ ...usage, costWalletYuan: 0.125 })).toBe('本轮扣费明细');
  });

  it('按钮提示解释用量来源，扣费时优先说明账本口径', () => {
    expect(usageButtonTitle(usage)).toBe('本回合模型用量（输入 + 输出，含上下文）；点击看明细');
    expect(usageButtonTitle({ ...usage, costEstimated: true })).toBe('本回合估算用量（模型未回传用量）；点击看明细');
    expect(usageButtonTitle({ ...usage, costEstimated: true, costCredits: 12 })).toBe('本轮扣费明细（账本流水为准）');
    expect(usageButtonTitle({ ...usage, costWalletYuan: 0.125 })).toBe('本轮扣费明细（账本流水为准）');
  });

  it('输入、输出都有记录且合计等于总量时才显示拆分，零值也有效', () => {
    expect(hasUsageBreakdown({ tokens: 20706, costInputTokens: 20450, costOutputTokens: 256 })).toBe(true);
    expect(hasUsageBreakdown({ tokens: 20450, costInputTokens: 20450, costOutputTokens: 0 })).toBe(true);
    expect(hasUsageBreakdown({ tokens: 20450, costInputTokens: 20450, costOutputTokens: null })).toBe(false);
    expect(hasUsageBreakdown({ tokens: 20450, costInputTokens: null, costOutputTokens: 256 })).toBe(false);
    expect(hasUsageBreakdown({ tokens: 20450, costInputTokens: null, costOutputTokens: null })).toBe(false);
    expect(hasUsageBreakdown({ tokens: 3000, costInputTokens: 20450, costOutputTokens: 256 })).toBe(false);
    expect(hasUsageBreakdown({ tokens: -1, costInputTokens: -1, costOutputTokens: 0 })).toBe(false);
    expect(hasUsageBreakdown({ tokens: 0, costInputTokens: 0, costOutputTokens: 0 })).toBe(false);
  });

  it('按是否估算显示对应的统计说明', () => {
    expect(usageNote(usage)).toBe('用量为本回合各次模型调用合计（输入含上下文与知识库资料）。');
    expect(usageNote({ ...usage, costEstimated: true })).toBe('模型未回传用量，数字按字数估算，仅供大概参考。');
  });
});
