/**
 * Q7-1（D06）：账户总览的套餐层区分已到期与从未订阅；
 * 到期且未开自动扣余额时显示已暂停并指引续费或购买套餐，不宣称按钱包计费。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { creditStandbyCopy } from './walletDisplay';

const overview = readFileSync(resolve(__dirname, 'components/OverviewTab.vue'), 'utf8').replace(/\r\n/g, '\n');

describe('账户总览套餐层文案', () => {
  it('已到期且未开自动扣余额：显示已到期而不是未订阅，说明已暂停与续费/购套餐', () => {
    const copy = creditStandbyCopy({ expired: true, fallbackEnabled: false, canSubscribe: true });
    expect(copy.value).toBe('已到期');
    expect(copy.note).toContain('已暂停');
    expect(copy.note).toContain('续费或购买套餐');
    expect(copy.fallbackNote).toContain('已暂停');
    expect(copy.fallbackNote).not.toContain('按钱包余额计费');
  });

  it('到期暂停且没有购买权限时，两处恢复提示都只引导联系管理员', () => {
    const copy = creditStandbyCopy({ expired: true, fallbackEnabled: false, canSubscribe: false });
    for (const note of [copy.note, copy.fallbackNote]) {
      expect(note).toContain('AI 调用已暂停');
      expect(note).toContain('请联系管理员');
      expect(note).not.toMatch(/续费|购买|按钱包余额计费/);
    }
  });

  it('已到期但已开自动扣余额：说明继续按钱包余额计费', () => {
    const copy = creditStandbyCopy({ expired: true, fallbackEnabled: true, canSubscribe: false });
    expect(copy.value).toBe('已到期');
    expect(copy.note).toContain('自动扣余额');
    expect(copy.note).toContain('按钱包余额计费');
    expect(copy.fallbackNote).toContain('按钱包余额计费');
  });

  it('从未订阅：保持未订阅与钱包计费口径，不混用已到期文案', () => {
    const copy = creditStandbyCopy({ expired: false, fallbackEnabled: false, canSubscribe: false });
    expect(copy.value).toBe('未订阅');
    expect(copy.note).toContain('当前按钱包余额计费');
    expect(copy.note).not.toContain('已暂停');
    expect(copy.fallbackNote).toBe('当前没有生效套餐，按钱包余额计费；余额是唯一扣费来源。');
  });
});

describe('账户总览接线守卫', () => {
  it('只有套餐查看权限时，用套餐返回的实际开关状态判断是否暂停', () => {
    const load = overview.slice(overview.indexOf('const getCreditState ='), overview.indexOf('if (!permFallback) return;'));
    expect(load).toContain('fallbackEnabled.value = res.data?.walletFallbackEnabled === true');
  });

  it('读取 subscriptionExpired 并用 creditStandbyCopy 渲染套餐层与自动扣余额说明', () => {
    expect(overview).toContain('subscriptionExpired');
    expect(overview).toContain('res.data?.subscriptionExpired === true');
    expect(overview).toContain("const canSubscribe = checkPermi(['smartdock:aicredit:subscribe'])");
    expect(overview).toMatch(/creditStandbyCopy\(\{[^}]*\bcanSubscribe\b/);
    expect(overview).toContain('standbyCopy');
    expect(overview).toContain('standbyCopy.value');
    expect(overview).toContain('standbyCopy.note');
    expect(overview).toContain('standbyCopy.value.fallbackNote');
  });
});
