/**
 * 「计费已关闭」提示（平台转向 §3.4.5，STEP 3 壳层联动）。
 *
 * 后端 /assistant/status 早就下发 billingEnabled，模块目录里也有账户与账单的开合——
 * 但此前前端类型里没这个字段、页面上零消费：计费模块关了，状态弹窗照写「钱包按量」、
 * 「今日额度 0 / 1000000」，用量页也看不出「现在不扣费」。计划原文要求
 * 「设置页与首屏必须明示：计费已关闭：用量照记，不扣费，限额不生效」——文案在这里钉死，各处共用。
 */
import { describe, expect, it } from 'vitest';
import {
  BILLING_CLOSED_HINT,
  BILLING_CLOSED_TEXT,
  billingNoticeAction,
  shouldShowBillingNotice
} from './billingNotice';

describe('文案', () => {
  it('一句话说清哪些限额不生效、哪个仍然生效（Q4-1 统一口径）', () => {
    expect(BILLING_CLOSED_TEXT).toBe('不扣费、不执行回合/日预算/积分限额，用量照记；联网搜索每日限额仍生效');
    expect(BILLING_CLOSED_TEXT).not.toContain('账户与账单模块已关闭');
    expect(BILLING_CLOSED_TEXT).not.toBe('计费已关闭：用量照记，不扣费，限额不生效。');
  });
  it('悬停说明沿用统一口径并交代重开后的口径（计费类限额恢复，联网本来就照常）', () => {
    expect(BILLING_CLOSED_HINT).toContain(BILLING_CLOSED_TEXT);
    expect(BILLING_CLOSED_HINT).toContain('联网搜索每日限额仍生效');
    expect(BILLING_CLOSED_HINT).toContain('重新开启后计费类限额按新用量恢复');
    expect(BILLING_CLOSED_HINT).toContain('不追扣');
  });
});

describe('shouldShowBillingNotice', () => {
  it('目录没读出来时不显示（不能把「不知道」说成「已关闭」）', () => {
    expect(shouldShowBillingNotice({ loaded: false, moduleKeys: ['billing'], billingEnabled: false })).toBe(false);
  });
  it('目录里没有 billing 这个键（旧后端）时不显示（没有这个模块 ≠ 模块被关掉）', () => {
    expect(shouldShowBillingNotice({ loaded: true, moduleKeys: ['profile', 'risk'], billingEnabled: false })).toBe(false);
  });
  it('计费模块关着才显示', () => {
    expect(shouldShowBillingNotice({ loaded: true, moduleKeys: ['profile', 'billing'], billingEnabled: false })).toBe(true);
    expect(shouldShowBillingNotice({ loaded: true, moduleKeys: ['profile', 'billing'], billingEnabled: true })).toBe(false);
  });
});

describe('billingNoticeAction', () => {
  it('能开关模块且进得了工作台的人：给「去开启」', () => {
    expect(billingNoticeAction({ canEdit: true, canEnterWorkspace: true })).toEqual({ kind: 'link', text: '去开启' });
  });
  it('有模块写权限但没有工作台权限：只写文字，不给走不到目标的链接', () => {
    expect(billingNoticeAction({ canEdit: true, canEnterWorkspace: false })).toEqual({
      kind: 'hint',
      text: '由 owner 或平台管理员开启'
    });
  });
  it('成员：说明由谁开，不给点不动的按钮', () => {
    expect(billingNoticeAction({ canEdit: false, canEnterWorkspace: false })).toEqual({
      kind: 'hint',
      text: '由 owner 或平台管理员开启'
    });
  });
});
