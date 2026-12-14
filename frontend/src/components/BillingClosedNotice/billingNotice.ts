/**
 * 「计费已关闭」提示（平台转向 §3.4.5，STEP 3 壳层联动）：文案与判定都在这一个文件，各处共用。
 * 只算「显不显示、按钮给谁」，不发请求、不碰模块目录实例。
 */

/** 通栏上的一句话（计划 §3.4.4 口径；联网搜索日限额不跟计费闸旁路，必须单独说清） */
export const BILLING_CLOSED_TEXT = '计费已关闭：用量照记，不扣费；回合、日预算、积分限额不生效，联网搜索每日限额仍生效。';

/** 悬停说明：把「重开之后会怎样」说清楚，免得用户以为关着的时候白用、重开被追扣；
 *  联网搜索日限额在关闭期间也照常计数/拦截，所以只有计费类限额「重新开启后恢复」 */
export const BILLING_CLOSED_HINT =
  '账户与账单模块已关闭：对话照常进行，用量照记，不扣费；回合、日预算与积分限额不生效，联网搜索每日限额仍按原配置生效。重新开启后计费类限额按新用量恢复，不追扣关闭期间的费用。';

/** 模块目录里有没有「账户与账单」这个键：旧后端目录里没有该键 ≠ 模块被关掉 */
export function hasBillingModule(keys: readonly string[] | null | undefined): boolean {
  return (keys ?? []).includes('billing');
}

/** 模块目录读出来了、目录里有 billing 这个键、且计费模块关着，才显示——读不出来 / 没有这个键时
 *  不能把「不知道」说成「已关闭」 */
export function shouldShowBillingNotice(input: {
  loaded: boolean;
  moduleKeys: readonly string[];
  billingEnabled: boolean;
}): boolean {
  return input.loaded && hasBillingModule(input.moduleKeys) && !input.billingEnabled;
}

/** 通栏右端：能开关模块、且进得了工作台的人给入口；成员 / 进不了工作台的人只说明由谁开 */
export function billingNoticeAction(input: { canEdit: boolean; canEnterWorkspace: boolean }): {
  kind: 'link' | 'hint';
  text: string;
} {
  return input.canEdit && input.canEnterWorkspace
    ? { kind: 'link', text: '去开启' }
    : { kind: 'hint', text: '由 owner 或平台管理员开启' };
}
