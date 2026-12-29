/**
 * 价格目录展示口径（Q4.20 / Q5.11）：
 * - 租户列不再裸出 000000：优先显示租户名称 + 编号；
 * - 币种 CNY 显示人民币；
 * - 非人民币模型不参与钱包结算，状态列如实标注。
 */
export function currencyLabel(currency?: string | null): string {
  const raw = String(currency ?? '').trim().toUpperCase();
  if (!raw || raw === 'CNY') return '人民币';
  if (raw === 'USD') return '美元';
  return raw;
}

export function isSettlementCurrency(currency?: string | null): boolean {
  const raw = String(currency ?? '').trim().toUpperCase();
  return !raw || raw === 'CNY';
}

export function priceTenantLabel(tenantId?: string | null, tenantName?: string | null, myTenantId?: string | null): string {
  const id = String(tenantId ?? '').trim();
  if (!id) return '—';
  const name = String(tenantName ?? '').trim();
  if (name && name !== id) return `${name}（${id}）`;
  if (myTenantId && id === String(myTenantId).trim()) return `当前租户（${id}）`;
  if (id === '000000') return `平台默认（${id}）`;
  return id;
}

export interface PriceStatusMeta {
  label: string;
  tone: 'pos' | 'muted';
}

export function priceStatusMeta(row: { currency?: string | null; enabled?: string | null }): PriceStatusMeta {
  if (!isSettlementCurrency(row?.currency)) return { label: '不参与结算', tone: 'muted' };
  return row?.enabled === '1' ? { label: '启用', tone: 'pos' } : { label: '停用', tone: 'muted' };
}
