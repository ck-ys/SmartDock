/**
 * 自托管默认不展示套餐/充值/购买入口（Q1-1 / Q4-1）：
 * 三种现有部署形态（Solo/Shared/Org）都是自托管；部署形态未知也按默认隐藏，避免闪出购买入口。
 */
import { describe, expect, it } from 'vitest';
import { canShowCommercialEntry, isSelfHostedDeployment } from './commercialEntry';

describe('自托管商用入口可见性', () => {
  it('Solo / Shared / Org 都是自托管', () => {
    expect(isSelfHostedDeployment('solo')).toBe(true);
    expect(isSelfHostedDeployment('shared')).toBe(true);
    expect(isSelfHostedDeployment('org')).toBe(true);
  });
  it('形态未读到按默认自托管处理（不先露出购买入口）', () => {
    expect(isSelfHostedDeployment(null)).toBe(true);
    expect(isSelfHostedDeployment(undefined)).toBe(true);
  });
  it('自托管下即使有通配权限也不展示商用入口', () => {
    for (const mode of ['solo', 'shared', 'org'] as const) {
      expect(canShowCommercialEntry(mode, ['*:*:*'])).toBe(false);
      expect(canShowCommercialEntry(mode, ['smartdock:wallet:recharge', 'smartdock:aicredit:subscribe'])).toBe(false);
    }
    expect(canShowCommercialEntry(null, ['*:*:*'])).toBe(false);
  });
  it('将来只有非自托管形态且具备对应权限才放行', () => {
    expect(canShowCommercialEntry('commercial' as any, ['*:*:*'])).toBe(true);
    expect(canShowCommercialEntry('commercial' as any, ['smartdock:usage:view'])).toBe(false);
  });
});
