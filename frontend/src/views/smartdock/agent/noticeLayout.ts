/**
 * 工作台顶部提示条高度（Q9 确认态 34px 也要占位）——纯函数，便于单测。
 * 每条提示条固定 34px：深链错误 / 默认密码（含点 × 后的确认态）/ 计费关闭，可叠加。
 */
export interface NoticeHeightInput {
  deepLinkError: boolean;
  pwdNotice: boolean;
  pwdConfirming?: boolean;
  billingNotice: boolean;
}

export function noticeHeightPx(input: NoticeHeightInput): string {
  const pwd = input.pwdNotice || input.pwdConfirming === true;
  return `${((input.deepLinkError ? 1 : 0) + (pwd ? 1 : 0) + (input.billingNotice ? 1 : 0)) * 34}px`;
}
