/**
 * 接线守卫（Q4-1 自动化预算）：计费关闭时列表 / 编辑 / 试运行弹窗都说
 * 「计费关闭，不估算自动化预算」，隐藏假 0 的已用/预估/预算数字。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const api = readFileSync(resolve(__dirname, '../../../../api/smartdock/assistant/automation.ts'), 'utf8');
const listPage = readFileSync(resolve(__dirname, 'index.vue'), 'utf8');
const editPage = readFileSync(resolve(__dirname, 'edit.vue'), 'utf8');
const previewDialog = readFileSync(resolve(__dirname, 'BudgetPreviewDialog.vue'), 'utf8');

describe('automation API 类型', () => {
  it('AutomationRow 与 AutomationBudgetPreview 都带 billingEnabled', () => {
    const matches = api.match(/billingEnabled\?: boolean/g) ?? [];
    expect(matches.length).toBeGreaterThanOrEqual(2);
  });
});

describe('自动化列表卡片', () => {
  it('计费关闭时显示统一提示，假 0 的预算/已用数字进 else 分支', () => {
    expect(listPage).toContain("import { BILLING_OFF_BUDGET_TEXT, isBillingOff } from './budgetState'");
    expect(listPage).toMatch(/<div v-if="isBillingOff\(row\)" class="ac-budget">[\s\S]{0,160}\{\{ BILLING_OFF_BUDGET_TEXT \}\}/);
    expect(listPage).toMatch(/<div v-else-if="row\.budgetWeeklyCredits \|\| row\.budgetPerRunCredits \|\| row\.approverName" class="ac-budget">/);
    expect(listPage).toContain('本周预算');
  });
});

describe('自动化编辑页', () => {
  it('计费关闭时只给提示、隐藏预算输入与本周已用', () => {
    expect(editPage).toContain("import { BILLING_OFF_BUDGET_TEXT, isBillingOff } from './budgetState'");
    expect(editPage).toContain('const billingOff = ref(false)');
    expect(editPage).toContain('billingOff.value = isBillingOff(');
    expect(editPage).toMatch(/<template v-if="billingOff">[\s\S]{0,120}\{\{ BILLING_OFF_BUDGET_TEXT \}\}[\s\S]{0,80}<template v-else>/);
    expect(editPage).toContain('v-if="!billingOff && row?.weeklyUsedCredits != null"');
    expect(editPage).toMatch(/<template v-else>[\s\S]{0,2600}本周已用/);
  });
  it('新建页也能从列表响应取到计费状态', () => {
    expect(editPage).toMatch(/checkQuota[\s\S]{0,700}isBillingOff\(/);
  });
});

describe('试运行结果弹窗', () => {
  it('data.billingEnabled === false 时只显示提示，不渲染估算/预算行', () => {
    expect(previewDialog).toContain("import { BILLING_OFF_BUDGET_TEXT, isBillingOff } from './budgetState'");
    expect(previewDialog).toContain('const billingOff = computed(() => isBillingOff(props.data));');
    expect(previewDialog).toMatch(/<template v-if="billingOff">[\s\S]{0,120}\{\{ BILLING_OFF_BUDGET_TEXT \}\}[\s\S]{0,80}<template v-else>/);
    expect(previewDialog).toContain('本周已用 / 预算');
  });
});
