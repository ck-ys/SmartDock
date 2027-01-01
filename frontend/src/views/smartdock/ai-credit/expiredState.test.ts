// @vitest-environment jsdom
/**
 * Q7-1（D06）：套餐到期且未开自动扣余额时，扣费方式写「已暂停」，
 * 说明续费或购买套餐路径；已开启自动扣款仍走原有可用性判断；
 * 区分从未订阅 / 到期 / 到期已开；无购买权限只显示联系管理员的提示。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { billingModeView, expiredAlertText, expiredHeroHint, subscriptionMetricHint } from './index.vue';

const page = readFileSync(resolve(__dirname, 'index.vue'), 'utf8').replace(/\r\n/g, '\n');

describe('扣费方式（到期 / 从未订阅 / 自动扣余额）', () => {
  it('到期且未开自动扣余额：写「已暂停」，说明续费或购买套餐，不承诺按钱包扣费', () => {
    const view = billingModeView('expired', false);
    expect(view.value).toBe('已暂停');
    expect(view.hint).toContain('续费');
    expect(view.hint).toContain('购买套餐');
    expect(view.hint).not.toContain('按实际用量扣钱包');
  });

  it('到期、暂停且没有购买权限时，所有恢复提示都只引导联系管理员', () => {
    const messages = [
      billingModeView('expired', false, false).hint,
      expiredAlertText(false, false),
      expiredHeroHint(false, false),
      subscriptionMetricHint('expired', false, false)
    ];
    for (const message of messages) {
      expect(message).toContain('联系管理员');
      expect(message).not.toContain('购买');
    }
  });

  it('到期但已开自动扣余额：仍按钱包余额计费（原有可用性判断）', () => {
    const view = billingModeView('expired', true);
    expect(view.value).toBe('钱包余额');
    expect(view.hint).toBe('按实际用量扣钱包（元）');
  });

  it('从未订阅：区别于到期，仍按钱包余额计费，不写已暂停', () => {
    const view = billingModeView('none', false);
    expect(view.value).toBe('钱包余额');
    expect(view.value).not.toBe('已暂停');
    expect(view.hint).toBe('按实际用量扣钱包（元）');
  });

  it('生效中套餐保持原口径：未开自动扣余额=套餐积分，已开=套餐 + 余额', () => {
    expect(billingModeView('active', false)).toMatchObject({ value: '套餐积分' });
    expect(billingModeView('active', true)).toMatchObject({ value: '套餐 + 余额' });
  });
});

describe('到期提示文案', () => {
  it('到期未开自动扣余额：明示 AI 调用已暂停，指引续费或购买新套餐，不承诺扣钱包', () => {
    const alert = expiredAlertText(false);
    expect(alert).toContain('套餐已到期');
    expect(alert).toContain('已暂停');
    expect(alert).toContain('续费或购买新套餐');
    expect(alert).not.toContain('按钱包');
    expect(alert).not.toContain('按实际用量扣钱包');

    const hero = expiredHeroHint(false);
    expect(hero).toContain('续费或购买新套餐');
    expect(hero).not.toContain('按钱包');

    const metric = subscriptionMetricHint('expired', false);
    expect(metric).toContain('续费');
    expect(metric).not.toContain('按钱包');
    expect(metric).not.toContain('自行开启');
  });

  it('到期但已开自动扣余额：说明继续对话按钱包余额计费', () => {
    expect(expiredAlertText(true)).toContain('自动扣余额');
    expect(expiredAlertText(true)).toContain('按钱包余额计费');
    expect(expiredHeroHint(true)).toContain('按钱包余额计费');
    expect(subscriptionMetricHint('expired', true)).toContain('钱包余额');
  });

  it('未订阅提示不混用到期文案', () => {
    expect(subscriptionMetricHint('none', false)).toContain('钱包余额');
    expect(subscriptionMetricHint('none', false)).not.toContain('已到期');
  });
});

describe('页面接线守卫', () => {
  it('扣费方式与到期提示走纯函数，页面不再硬编码「到期也按钱包计费」', () => {
    expect(page).toContain('billingModeView(subscriptionState.value, fallbackEnabled.value, canSubscribe.value)');
    expect(page).toContain('expiredAlertText(fallbackEnabled, canSubscribe)');
    expect(page).toContain('expiredHeroHint(fallbackEnabled, canSubscribe)');
    expect(page).toContain('subscriptionMetricHint(subscriptionState.value, fallbackEnabled.value, canSubscribe.value)');
    expect(page).not.toContain('想继续使用请自行开启「自动扣余额」');
  });

  it('无购买权限只给联系管理员的提示，保留原 v-hasPermi 入口', () => {
    expect(page).toContain('smartdock:aicredit:subscribe');
    expect(page).toMatch(/const canSubscribe = computed\(\(\) => checkPermi\(\['smartdock:aicredit:subscribe'\]\)\)/);
    expect(page).toContain('v-if="!canSubscribe"');
    expect(page).toContain('请联系管理员');
  });
});
