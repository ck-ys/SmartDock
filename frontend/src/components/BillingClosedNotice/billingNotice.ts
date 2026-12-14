/**
 * 「计费已关闭」提示（平台转向 §3.4.5，STEP 3 壳层联动）：文案与判定都在这一个文件，各处共用。
 * 只算「显不显示、按钮给谁」，不发请求、不碰模块目录实例。
 */

/** 通栏上的一句话（计划 §3.4.4 原文） */
export const BILLING_CLOSED_TEXT = '计费已关闭：用量照记，不扣费，限额不生效。';

/** 悬停说明：把「重开之后会怎样」说清楚，免得用户以为关着的时候白用、重开被追扣 */
export const BILLING_CLOSED_HINT =
  '账户与账单模块已关闭：对话照常进行，用量照记，不扣费，限额不生效；重新开启后按新用量恢复限额，不追扣关闭期间的费用。';

/** 模块目录读出来了、且计费模块关着，才显示——读不出来时不能把「不知道」说成「已关闭」 */
export function shouldShowBillingNotice(input: { loaded: boolean; billingEnabled: boolean }): boolean {
  return input.loaded && !input.billingEnabled;
}

/** 通栏右端：能开关模块的人给入口，成员只说明由谁开 */
export function billingNoticeAction(canEdit: boolean): { kind: 'link' | 'hint'; text: string } {
  return canEdit ? { kind: 'link', text: '去开启' } : { kind: 'hint', text: '由 owner 或平台管理员开启' };
}
