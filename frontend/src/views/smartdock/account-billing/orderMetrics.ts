/**
 * 充值订单页头指标（Q3.4）：0 条订单时不出 4 张 0 指标卡，只留表格区空态。
 */
import type { OperationsMetric } from '@/components/OperationsPageHeader/index.vue';

export interface OrderMetricRow {
  status?: string;
  amount?: number | string | null;
}

const money = (value?: number | string | null) =>
  `¥${Number(value || 0).toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;

export function buildOrderMetrics(total: number, rows: OrderMetricRow[]): OperationsMetric[] {
  if (!Number.isFinite(total) || total <= 0) return [];
  return [
    { label: '订单总数', value: total, hint: '符合当前筛选条件', tone: 'primary' },
    { label: '待支付', value: rows.filter((i) => i.status === 'PENDING').length, hint: '当前页待处理订单', tone: 'warning' },
    { label: '已支付', value: rows.filter((i) => i.status === 'PAID').length, hint: '当前页已完成订单', tone: 'success' },
    {
      label: '当前页金额',
      value: money(rows.reduce((s, i) => s + Number(i.amount || 0), 0)),
      hint: '当前页订单金额合计',
      tone: 'neutral'
    }
  ];
}
