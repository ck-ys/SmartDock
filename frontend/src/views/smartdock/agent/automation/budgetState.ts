/**
 * 自动化预算的计费开关口径（Q4-1）。
 *
 * 后端在 AutomationVo / AutomationBudgetPreviewVo 下发 billingEnabled：
 * 只有明确 false 才算计费关闭（缺字段 = 旧后端 / 开着，按开着算，不误报）；
 * 关闭时界面只写「计费关闭，不估算自动化预算」，不摆假 0 的已用/预估/预算数字。
 */
export const BILLING_OFF_BUDGET_TEXT = '计费关闭，不估算自动化预算';

export function isBillingOff(source?: { billingEnabled?: boolean } | null): boolean {
  return source?.billingEnabled === false;
}

export function shouldShowBudgetNumbers(source?: { billingEnabled?: boolean } | null): boolean {
  return !isBillingOff(source);
}
