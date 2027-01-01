/**
 * 账户与账单显示口径（工单 2 · 2026-12-27 BILL-01）：
 * 钱包备注里混进的初始化/演示过程话不上卡片；正常业务备注原样保留。
 */
const PROCESS_REMARK_RE = /自动初始化主钱包|板\s*Q4|演示租户|基线初始化/;

export function walletRemarkText(remark?: string | null): string {
  const text = String(remark ?? '').trim();
  if (!text) return '';
  if (PROCESS_REMARK_RE.test(text)) return '';
  return text;
}

export interface CreditStandbyInput {
  /** 套餐已到期（区别于从未订阅） */
  expired: boolean;
  /** 自动扣余额开关是否开启 */
  fallbackEnabled: boolean;
  canSubscribe: boolean;
}

export interface CreditStandbyCopy {
  /** 套餐层状态值：生效中由模板单独分支，这里只给「已到期 / 未订阅」 */
  value: string;
  /** 套餐层说明 */
  note: string;
  /** 自动扣余额卡说明 */
  fallbackNote: string;
}

/**
 * Q7-1（D06）：账户总览的套餐层 / 自动扣余额说明。
 * 到期且未开自动扣余额时，真实状态是已暂停（续费或购买套餐后恢复），不能继续写「按钱包余额计费」；
 * 到期但已开自动扣余额时仍按钱包余额计费；从未订阅保持原口径。
 */
export function creditStandbyCopy(input: CreditStandbyInput): CreditStandbyCopy {
  if (input.expired) {
    if (input.fallbackEnabled) {
      return {
        value: '已到期',
        note: '套餐已到期，已暂停套餐积分；已开启「自动扣余额」，继续对话按钱包余额计费。',
        fallbackNote: '套餐已到期，已开启「自动扣余额」：继续按钱包余额计费。'
      };
    }
    const recovery = input.canSubscribe ? '续费或购买套餐后恢复。' : '请联系管理员。';
    return {
      value: '已到期',
      note: `套餐已到期，AI 调用已暂停。${recovery}`,
      fallbackNote: `套餐已到期且未开启「自动扣余额」，AI 调用已暂停。${recovery}`
    };
  }
  return {
    value: '未订阅',
    note: '当前按钱包余额计费；订阅套餐后，对话先扣套餐积分，用完再按下面的开关决定是否扣余额。',
    fallbackNote: '当前没有生效套餐，按钱包余额计费；余额是唯一扣费来源。'
  };
}
