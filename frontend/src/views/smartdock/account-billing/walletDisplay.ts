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
