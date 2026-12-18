/**
 * 充值申请（Q4-1 商业化 P0：申请 → owner/平台确认入账）的表单校验与提交载荷。
 * 人话提示、不改接口路径；纯函数，node 环境可单测。
 */
export interface RechargeApplyForm {
  walletId?: number | string | null;
  amount?: number | string | null;
  channel?: string;
  voucherNo?: string;
  remark?: string;
}

export interface RechargeApplyPayload {
  /** 雪花 ID 超过 JS 安全整数（2^53），必须按字符串提交，避免被四舍五入成别人的钱包 */
  walletId: string;
  amount: number;
  channel: string;
  voucherNo: string;
  remark: string;
}

export function validateWalletId(value: unknown): string {
  const s = String(value ?? '').trim();
  if (!s) return '请填写要充值的目标钱包 ID';
  if (!/^[1-9]\d{0,19}$/.test(s)) return '钱包 ID 要填大于 0 的整数（不要带空格或符号）';
  return '';
}

export function validateApplyAmount(value: unknown): string {
  if (value === null || value === undefined || String(value).trim() === '') return '请填写充值金额';
  const n = Number(value);
  if (!Number.isFinite(n) || n <= 0) return '充值金额要大于 0 元';
  return '';
}

export function validateVoucherNo(value: unknown): string {
  const s = String(value ?? '').trim();
  if (!s) return '请填写付款凭证号（转账回单号或流水号）';
  if (s.length > 64) return '凭证号最多 64 个字，请只填单号或简短说明';
  return '';
}

export function validateRemark(value: unknown): string {
  const s = String(value ?? '').trim();
  if (s.length > 200) return '备注最多 200 个字，请精简一下';
  return '';
}

/** 提交载荷：去首尾空格、金额转数字、钱包 ID 保持字符串（雪花 ID 防精度丢失）、渠道缺省 MANUAL */
export function buildOrderApplyPayload(form: RechargeApplyForm): RechargeApplyPayload {
  return {
    walletId: String(form.walletId ?? '').trim(),
    amount: Number(form.amount),
    channel: String(form.channel || 'MANUAL').trim() || 'MANUAL',
    voucherNo: String(form.voucherNo ?? '').trim(),
    remark: String(form.remark ?? '').trim()
  };
}
