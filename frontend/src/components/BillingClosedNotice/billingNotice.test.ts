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
  it('一句话与计划原文一字不差', () => {
    expect(BILLING_CLOSED_TEXT).toBe('计费已关闭：用量照记，不扣费，限额不生效。');
  });
  it('悬停说明交代重开后的口径', () => {
    expect(BILLING_CLOSED_HINT).toContain('重新开启后按新用量恢复限额');
    expect(BILLING_CLOSED_HINT).toContain('不追扣');
  });
});

describe('shouldShowBillingNotice', () => {
  it('目录没读出来时不显示（不能把「不知道」说成「已关闭」）', () => {
    expect(shouldShowBillingNotice({ loaded: false, billingEnabled: false })).toBe(false);
  });
  it('计费模块关着才显示', () => {
    expect(shouldShowBillingNotice({ loaded: true, billingEnabled: false })).toBe(true);
    expect(shouldShowBillingNotice({ loaded: true, billingEnabled: true })).toBe(false);
  });
});

describe('billingNoticeAction', () => {
  it('能开关模块的人：给「去开启」', () => {
    expect(billingNoticeAction(true)).toEqual({ kind: 'link', text: '去开启' });
  });
  it('成员：说明由谁开，不给点不动的按钮', () => {
    expect(billingNoticeAction(false)).toEqual({ kind: 'hint', text: '由 owner 或平台管理员开启' });
  });
});
