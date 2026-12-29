/**
 * 积分定价简化 v3.0（2026-12-29 拍板 20261229-credit-pricing-simplify-board Q2-1 / Q3-1）：
 * 显式积分价即最终价 → 积分页显式价行不能再露手工倍率入口；模型弹窗显式定价时隐藏积分倍率行。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const ratePage = readFileSync(resolve(__dirname, 'index.vue'), 'utf8');
const rateApi = readFileSync(resolve(__dirname, '../../../api/smartdock/ai-credit/index.ts'), 'utf8');
const configPage = readFileSync(resolve(__dirname, '../ai-config/index.vue'), 'utf8');

describe('v3.0 Q3 积分页：显式价行只读、列头改为倍率', () => {
  it('第四列列头叫「倍率」，不再叫「来源」', () => {
    expect(ratePage).toContain('<span class="ta-r">倍率</span>');
    expect(ratePage).not.toContain('<span class="ta-r">来源</span>');
  });

  it('显式价 / 显式免费 / 缺价行不显示手工倍率编辑入口，按 manualAdjustable 分支', () => {
    const srcBlock = ratePage.slice(ratePage.indexOf('class="rate-gsrc"'), ratePage.indexOf('class="rate-gsrc"') + 2200);
    expect(srcBlock).toContain("row.manualAdjustable === false");
    expect(srcBlock).toContain('按积分价');
    expect(srcBlock).toContain('免费');
    // 旧人民币换算行仍保留自动/手工 + 改 / 恢复自动
    expect(srcBlock).toContain('恢复自动');
    expect(srcBlock).toContain('openRateEdit(row)');
  });

  it('ModelRateVO 下发 manualAdjustable 只读字段，source 可含 fixed', () => {
    expect(rateApi).toContain('manualAdjustable?: boolean');
    expect(rateApi).toContain("'auto' | 'manual' | 'fixed'");
  });

  it('前端打开手工倍率编辑前有显式价守卫', () => {
    expect(ratePage).toMatch(/const openRateEdit =[^}]*manualAdjustable === false/);
    expect(ratePage).toMatch(/const onResetRate = async[^}]*manualAdjustable === false/);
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
