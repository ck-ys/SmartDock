/**
 * 自动化预算 · 计费关闭分支（Q4-1）：
 * 后端 AutomationVo / AutomationBudgetPreviewVo 新增 billingEnabled；
 * 只有明确下发 billingEnabled === false 才算关闭（缺字段=旧后端，按开着算，不误报）。
 */
import { describe, expect, it } from 'vitest';
import { BILLING_OFF_BUDGET_TEXT, isBillingOff, shouldShowBudgetNumbers } from './budgetState';

describe('计费关闭判定', () => {
  it('只有 billingEnabled === false 才算关闭', () => {
    expect(isBillingOff({ billingEnabled: false })).toBe(true);
    expect(isBillingOff({ billingEnabled: true })).toBe(false);
    expect(isBillingOff({})).toBe(false);
    expect(isBillingOff(null)).toBe(false);
    expect(isBillingOff(undefined)).toBe(false);
  });
  it('关闭时不展示估算数字，开着时照旧', () => {
    expect(shouldShowBudgetNumbers({ billingEnabled: false })).toBe(false);
    expect(shouldShowBudgetNumbers({ billingEnabled: true })).toBe(true);
  });
  it('提示文案统一', () => {
    expect(BILLING_OFF_BUDGET_TEXT).toBe('计费关闭，不估算自动化预算');
  });
});
