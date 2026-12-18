/**
 * Q4-1 成本看板纯函数（「用量与成本」页）：
 * 缺价格只能显示 --，不能拿 ¥0.00 冒充；角色视角按权限分层；空操作人桶归「系统/未归属」。
 */
import { describe, expect, it } from 'vitest';
import type { AiUsageByOperatorRow } from '@/api/smartdock/ai/types';
import {
  formatCost,
  formatCount,
  formatTokens,
  initialUsageTenantId,
  operatorLabel,
  toOperatorViewRows,
  usageTenantParams,
  usageViewPermissions
} from './usage';

describe('严格金额显示（缺价格 → --）', () => {
  it('null / undefined / NaN / Infinity / costKnown=false 全部显示 --', () => {
    expect(formatCost(null)).toBe('--');
    expect(formatCost(undefined)).toBe('--');
    expect(formatCost(Number.NaN)).toBe('--');
    expect(formatCost(Number.POSITIVE_INFINITY)).toBe('--');
    expect(formatCost(12.3, false)).toBe('--');
    expect(formatCost(0, false)).toBe('--');
  });
  it('真实数字：0 显示 ¥0.00，≥1 分两位，更小保留四位', () => {
    expect(formatCost(0)).toBe('¥0.00');
    expect(formatCost(12.345)).toBe('¥12.35');
    expect(formatCost(0.0123)).toBe('¥0.01');
    expect(formatCost(0.001234)).toBe('¥0.0012');
  });
  it('非 CNY 币种保留原币种符号', () => {
    expect(formatCost(1.5, true, 'USD')).toBe('USD1.50');
  });
});

describe('数字人话格式', () => {
  it('tokens / 调用数带千分位；缺失或非数字 → --', () => {
    expect(formatTokens(1234567)).toBe('1,234,567');
    expect(formatTokens(0)).toBe('0');
    expect(formatTokens(null)).toBe('--');
    expect(formatTokens(undefined)).toBe('--');
    expect(formatTokens(Number.NaN)).toBe('--');
    expect(formatCount(1234)).toBe('1,234');
  });
});

describe('角色视图判定（普通成员只看本人）', () => {
  it('普通成员：只有 smartdock:usage:view（甚至旧 ai-config 权限）也看不到按人汇总与明细', () => {
    const v = usageViewPermissions(['smartdock:usage:view', 'smartdock:ai-config:query']);
    expect(v).toEqual({ canViewByOperator: false, canSelectTenant: false, canViewDetail: false });
  });
  it('租户管理员：能看本租户按人汇总与管理明细，不能切租户', () => {
    const v = usageViewPermissions(['smartdock:usage:view', 'smartdock:usage:tenant']);
    expect(v).toEqual({ canViewByOperator: true, canSelectTenant: false, canViewDetail: true });
  });
  it('平台管理员：能按选中租户看汇总、能切租户、能看明细', () => {
    const v = usageViewPermissions(['smartdock:usage:view', 'smartdock:usage:platform']);
    expect(v).toEqual({ canViewByOperator: true, canSelectTenant: true, canViewDetail: true });
  });
  it('通配权限 *:*:* 全部放行', () => {
    expect(usageViewPermissions(['*:*:*'])).toEqual({
      canViewByOperator: true,
      canSelectTenant: true,
      canViewDetail: true
    });
  });
  it('权限数组缺失时按普通成员处理', () => {
    expect(usageViewPermissions(undefined)).toEqual({ canViewByOperator: false, canSelectTenant: false, canViewDetail: false });
  });
});

describe('Q22 租户上下文：选中租户贯穿成本看板 7 接口', () => {
  it('平台管理员选中租户时返回 tenantId 参数；未选或空白不传', () => {
    expect(usageTenantParams(['smartdock:usage:platform'], 'B')).toEqual({ tenantId: 'B' });
    expect(usageTenantParams(['smartdock:usage:platform'], '  B  ')).toEqual({ tenantId: 'B' });
    expect(usageTenantParams(['smartdock:usage:platform'], '')).toEqual({});
    expect(usageTenantParams(['smartdock:usage:platform'], '   ')).toEqual({});
    expect(usageTenantParams(['smartdock:usage:platform'], undefined)).toEqual({});
    expect(usageTenantParams(['*:*:*'], 'B')).toEqual({ tenantId: 'B' });
  });
  it('非平台管理员（租户管理员 / 普通成员 / 无权限）强制本租户，不传所选租户', () => {
    expect(usageTenantParams(['smartdock:usage:tenant'], 'B')).toEqual({});
    expect(usageTenantParams(['smartdock:usage:view'], 'B')).toEqual({});
    expect(usageTenantParams(['smartdock:usage:tenant', 'smartdock:usage:view'], 'B')).toEqual({});
    expect(usageTenantParams(undefined, 'B')).toEqual({});
  });
});

describe('初始查看租户：全局切换单位镜像优先于登录租户', () => {
  it('镜像存在时优先取镜像（覆盖登录租户）', () => {
    expect(initialUsageTenantId('A', 'B')).toBe('B');
    expect(initialUsageTenantId('A', '  B  ')).toBe('B');
  });
  it('镜像为空 / 空白 / 缺失时回退登录租户', () => {
    expect(initialUsageTenantId('A', '')).toBe('A');
    expect(initialUsageTenantId('A', '   ')).toBe('A');
    expect(initialUsageTenantId('A', null)).toBe('A');
    expect(initialUsageTenantId('A', undefined)).toBe('A');
  });
  it('登录租户与镜像两端都 trim；都为空时返回空串', () => {
    expect(initialUsageTenantId('  A  ', '   ')).toBe('A');
    expect(initialUsageTenantId('', '')).toBe('');
    expect(initialUsageTenantId(undefined, undefined)).toBe('');
  });
});

describe('按人汇总（含空 operatorId 桶）', () => {
  const rows: AiUsageByOperatorRow[] = [
    { operatorId: '1001', operatorName: '张三', calls: 12, tokens: 3456, costAmount: 1.2345, costKnown: true },
    { operatorId: null, operatorName: '', calls: 3, tokens: 999, costAmount: null, costKnown: false },
    { operatorId: '1002', operatorName: '', calls: 0, tokens: 0, costAmount: 0, costKnown: true }
  ];

  it('operatorId 为空显示「系统/未归属」，不丢行', () => {
    expect(operatorLabel(rows[1])).toBe('系统/未归属');
    expect(operatorLabel({ operatorId: '', operatorName: 'x' })).toBe('系统/未归属');
    expect(operatorLabel(rows[0])).toBe('张三');
    expect(operatorLabel(rows[2])).toBe('用户 1002');
  });

  it('映射后保留原顺序与系统桶：调用数/tokens/成本各自格式化，缺价格显示 --', () => {
    const view = toOperatorViewRows(rows);
    expect(view).toHaveLength(3);
    expect(view[0]).toMatchObject({ label: '张三', callsText: '12', tokensText: '3,456', costText: '¥1.23', isSystem: false });
    expect(view[1]).toMatchObject({
      label: '系统/未归属',
      callsText: '3',
      tokensText: '999',
      costText: '--',
      isSystem: true
    });
    expect(view[2]).toMatchObject({ label: '用户 1002', callsText: '0', tokensText: '0', costText: '¥0.00' });
  });

  it('空响应 / 空数组返回空列表；空桶不会被丢弃', () => {
    expect(toOperatorViewRows(null)).toEqual([]);
    expect(toOperatorViewRows([])).toEqual([]);
    const onlySystem = toOperatorViewRows([{ operatorId: null, operatorName: '系统/未归属', calls: 1, tokens: 2, costAmount: 0.005, costKnown: true }]);
    expect(onlySystem).toHaveLength(1);
    expect(onlySystem[0].costText).toBe('¥0.0050');
  });
});
