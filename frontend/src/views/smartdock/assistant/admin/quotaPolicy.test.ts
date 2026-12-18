import { describe, expect, it } from 'vitest';
import { QUOTA_POLICY_COPY } from './quotaPolicy';

/**
 * Q21-1 页面口径：计费关闭只是不扣钱（须自带钥匙）/安全刹车永远生效/
 * 「无限」仅 owner 或平台管理员可指定成员、只免按人回合积分上限、照常记账扣费。
 */
describe('Q21-1 额度与安全刹车文案', () => {
  it('三句核心口径逐字具备', () => {
    expect(QUOTA_POLICY_COPY.billingOff).toBe('计费关闭只是不扣钱（须自带钥匙）');
    expect(QUOTA_POLICY_COPY.safetyBrake).toBe('安全刹车永远生效');
    expect(QUOTA_POLICY_COPY.noPersonalCap).toContain('个人 / 团队·公司不设按人上限');
    expect(QUOTA_POLICY_COPY.unlimited).toContain('仅 owner 或平台管理员可指定成员');
    expect(QUOTA_POLICY_COPY.unlimited).toContain('只免按人回合/积分上限');
    expect(QUOTA_POLICY_COPY.unlimited).toContain('照常记账扣费');
  });
});
