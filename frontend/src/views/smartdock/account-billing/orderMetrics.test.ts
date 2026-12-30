import { describe, expect, it } from 'vitest';
import { buildOrderMetrics } from './orderMetrics';

describe('Q3.4 充值订单 0 数据不出 4 张 0 指标卡', () => {
  it('0 条订单不返回指标卡', () => {
    expect(buildOrderMetrics(0, [])).toEqual([]);
  });

  it('有订单时保持 4 格指标', () => {
    const metrics = buildOrderMetrics(3, [
      { status: 'PENDING', amount: 100 },
      { status: 'PAID', amount: 200 },
      { status: 'PENDING', amount: 50 }
    ]);
    expect(metrics.map((m) => m.label)).toEqual(['订单总数', '待支付', '已支付', '当前页金额']);
    expect(metrics[0].value).toBe(3);
    expect(metrics[1].value).toBe(2);
    expect(metrics[2].value).toBe(1);
    expect(metrics[3].value).toBe('¥350.00');
  });
});
