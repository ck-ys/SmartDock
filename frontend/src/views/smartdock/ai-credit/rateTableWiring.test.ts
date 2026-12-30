/**
 * 定价中心批（20261230）：模型倍率表原在客户页，现迁到定价中心；
 * 客户页「套餐与加油包」不再暴露倍率表 / 手工倍率编辑，API 旧导出保留兼容。
 * （2026-12-29 简化 v3.0 的显式价只读规则随之由定价中心承接。）
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const ratePage = readFileSync(resolve(__dirname, 'index.vue'), 'utf8');
const rateApi = readFileSync(resolve(__dirname, '../../../api/smartdock/ai-credit/index.ts'), 'utf8');
const configPage = readFileSync(resolve(__dirname, '../ai-config/index.vue'), 'utf8');

describe('定价中心批 客户页：倍率表与手工倍率编辑已迁走', () => {
  it('客户页不再渲染模型倍率表与列头', () => {
    expect(ratePage).not.toContain('class="rate-gsrc"');
    expect(ratePage).not.toContain('模型倍率');
    expect(ratePage).not.toContain('class="rate-groups"');
  });

  it('客户页不再提供手工倍率编辑入口与对应 API 调用', () => {
    expect(ratePage).not.toContain('openRateEdit');
    expect(ratePage).not.toContain('onResetRate');
    expect(ratePage).not.toContain('updateModelMultiplier');
    expect(ratePage).not.toContain('updateStandardRoundCost');
    expect(ratePage).not.toContain('getModelRates');
  });

  it('API 保留 ModelRateVO 旧导出兼容（manualAdjustable / source fixed）', () => {
    expect(rateApi).toContain('manualAdjustable?: boolean');
    expect(rateApi).toContain("'auto' | 'manual' | 'fixed'");
  });
});

describe('v3.0 Q2 模型弹窗：显式定价隐藏积分倍率、写最终价说明', () => {
  it('积分倍率表单项按 !hasExplicitCreditPricing 条件渲染', () => {
    const idx = configPage.indexOf('label="积分倍率"');
    expect(idx).toBeGreaterThanOrEqual(0);
    const multBlock = configPage.slice(Math.max(0, configPage.lastIndexOf('<el-col', idx)), idx + 400);
    expect(multBlock).toContain('v-if="!hasExplicitCreditPricing"');
  });

  it('积分定价卡片有最终价说明与 computed 判定三态', () => {
    expect(configPage).toContain('积分价就是最终扣分，不再乘平台系数或手工倍率');
    expect(configPage).toMatch(/const hasExplicitCreditPricing = computed\([\s\S]{0,260}TOKEN[\s\S]{0,120}PER_CALL[\s\S]{0,80}FREE/);
  });
});
