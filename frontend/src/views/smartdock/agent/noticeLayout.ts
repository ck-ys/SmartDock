/**
 * 工作台顶部提示条高度（Q9 确认态 34px 也要占位）——纯函数，便于单测。
 * 每条提示条固定 34px：深链错误 / 默认密码（含点 × 后的确认态）/ 计费关闭，可叠加。
 * 演示环境提示条（演示模式板 Q7-1，2026-12-24）是 36px——拍板页定的细条高度，与其它三条不同。
 */
import { DEMO_NOTICE_HEIGHT_PX } from '@/components/DemoNotice/demoNotice';

export interface NoticeHeightInput {
  deepLinkError: boolean;
  pwdNotice: boolean;
  pwdConfirming?: boolean;
  billingNotice: boolean;
  /** 当前登录人是演示账号时为 true（与 DemoNotice 组件同一个判断） */
  demoNotice?: boolean;
}

export function noticeHeightPx(input: NoticeHeightInput): string {
  const pwd = input.pwdNotice || input.pwdConfirming === true;
  const thirtyFour = (input.deepLinkError ? 1 : 0) + (pwd ? 1 : 0) + (input.billingNotice ? 1 : 0);
  return `${thirtyFour * 34 + (input.demoNotice ? DEMO_NOTICE_HEIGHT_PX : 0)}px`;
}
