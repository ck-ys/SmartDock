import { describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 定价中心页（计划 §5.1 / §5.3 / §7.2）：
 * 1. 纯函数：三层倍率只取一层、积分价四舍五入、套餐双利润/折扣、金额格式化、订阅等效成本、草稿校验；
 * 2. 接线守卫：页面源码含三层倍率提示 / 参考利润 / 保底利润 / 保存并发布 / 授权元素，不含未授权模块；
 *    样式无渐变辉光、宽表走容器内横滚（页面不横向溢出）。
 *
 * node 环境：只读源码 + 静态导入 SFC 的纯函数导出（API / 权限 / 页头组件在测试里替换为替身）。
 */
vi.mock('@/api/pricing/center', () => ({
  getPricingOverview: vi.fn(),
  previewPricingChange: vi.fn(),
  savePricingChange: vi.fn(),
  publishCurrentTenant: vi.fn(),
  getPricingChangeLogs: vi.fn(),
  cancelPendingChange: vi.fn(),
  savePricingPlan: vi.fn(),
  changePricingPlanStatus: vi.fn()
}));
vi.mock('@/utils/permission', () => ({ checkPermi: () => true }));
vi.mock('@/components/OperationsPageHeader/index.vue', () => ({ default: { template: '<div />' } }));

import {
  PLAN_TEMPLATES,
  computeCreditPrice,
  computeDiscountRatio,
  computeEquivalentCost,
  computePlanMetrics,
  computePlanProfit,
  draftChanged,
  formatChangeValue,
  formatCostSmart,
  formatCostTriple,
  formatCreditValue,
  formatDateTime,
  formatDiscount,
  formatDiscountRatio,
  formatMultiplier,
  formatPercentSmart,
  formatPlanPrice,
  formatProfitPct,
  formatThousands,
  grossMarginOf,
  parseMultiplierDraft,
  profitLevelLabel,
  profitLevelOf,
  resolveEffectiveMultiplier,
  scopeTargetText,
  standardRoundCredits
} from './center.vue';
import type { PricingCostVo } from '@/api/pricing/center';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => fs.readFileSync(path.resolve(HERE, rel), 'utf8').replace(/\r\n/g, '\n');

const GLM_53: PricingCostVo = { input: 8.485636, cachedInput: 2.121409, output: 29.699726 };
const DEEPSEEK_FLASH: PricingCostVo = { input: 2, cachedInput: 0.04, output: 8 };
const KIMI_K26: PricingCostVo = { input: 6.89481, cachedInput: 1.16653, output: 28.63927 };
const SONNET_55: PricingCostVo = { input: 14.2, cachedInput: 0.71, output: 71 };
const OPUS_55: PricingCostVo = { input: 28.4, cachedInput: 1.42, output: 142 };

describe('三层倍率只取一层（模型 > 厂商 > 默认，绝不相乘）', () => {
  it('模型有值取模型层，忽略厂商与默认', () => {
    expect(resolveEffectiveMultiplier(1.5, 1.3, 1.666667)).toEqual({ value: 1.5, source: 'MODEL' });
  });

  it('模型留空取厂商层，忽略默认', () => {
    expect(resolveEffectiveMultiplier(null, 1.3, 1.666667)).toEqual({ value: 1.3, source: 'PROVIDER' });
    expect(resolveEffectiveMultiplier(undefined, 1.4, 1.666667)).toEqual({ value: 1.4, source: 'PROVIDER' });
  });

  it('模型与厂商都留空取默认 K', () => {
    expect(resolveEffectiveMultiplier(null, null, 1.666667)).toEqual({ value: 1.666667, source: 'DEFAULT' });
  });
});

describe('积分价 = ROUND_HALF_UP(未取整成本 × 生效倍率 × 100)', () => {
  it('glm-5.3 继承 ZHIPU 1.30 → 1,103 / 276 / 3,861', () => {
    const p = computeCreditPrice(GLM_53, 1.3)!;
    expect(p.input).toBe(1103);
    expect(p.cachedInput).toBe(276);
    expect(p.output).toBe(3861);
    expect(p.roundCredits).toBe(standardRoundCredits(p.input, p.output));
  });

  it('deepseek-v4-flash 模型倍率 1.50 → 300 / 6 / 1,200', () => {
    const p = computeCreditPrice(DEEPSEEK_FLASH, 1.5)!;
    expect([p.input, p.cachedInput, p.output]).toEqual([300, 6, 1200]);
  });

  it('kimi-k2.6 默认 K 1.666667 → 1,149 / 194 / 4,773', () => {
    const p = computeCreditPrice(KIMI_K26, 1.666667)!;
    expect([p.input, p.cachedInput, p.output]).toEqual([1149, 194, 4773]);
  });

  it('claude-sonnet-5-5 / claude-opus-5-5 厂商倍率 1.40 → 1,988 / 99 / 9,940 与 3,976 / 199 / 19,880', () => {
    const sonnet = computeCreditPrice(SONNET_55, 1.4)!;
    expect([sonnet.input, sonnet.cachedInput, sonnet.output]).toEqual([1988, 99, 9940]);
    const opus = computeCreditPrice(OPUS_55, 1.4)!;
    expect([opus.input, opus.cachedInput, opus.output]).toEqual([3976, 199, 19880]);
  });

  it('缺成本返回 null；成本全 0 时积分价全 0', () => {
    expect(computeCreditPrice(null, 1.5)).toBeNull();
    expect(computeCreditPrice({ input: 0, cachedInput: 0, output: 0 }, 1.5)).toEqual({
      input: 0,
      cachedInput: 0,
      output: 0,
      roundCredits: 0
    });
  });

  it('标准轮积分按输入 2 万 + 输出 800 token 折算', () => {
    expect(standardRoundCredits(300, 1200)).toBe(7);
    expect(standardRoundCredits(1103, 3861)).toBe(25);
  });
});

describe('套餐按量折扣与双利润（参考利润 / 保底利润）', () => {
  it('折扣 = 整期价 × 100 ÷ 一期积分：原价 / 9.1 折（91%）/ 7.5 折（75%）（D04）', () => {
    expect(computeDiscountRatio(200, 20000)).toBeCloseTo(1, 10);
    expect(formatDiscount(200, 20000)).toBe('按量原价');
    expect(formatDiscount(200, 22000)).toBe('9.1 折（91%）');
    expect(formatDiscount(200, 26667)).toBe('7.5 折（75%）');
    expect(formatDiscountRatio(null)).toBe('—');
  });

  it('标准版 ¥200 / 20,000：参考利润 40.0%、保底利润 23.1%（绿）', () => {
    const m = computePlanMetrics({
      priceYuan: 200,
      totalCredits: 20000,
      durationWeeks: 4,
      defaultMultiplier: 1.666667,
      minMultiplier: 1.3
    });
    expect(m.referenceProfit).toBeCloseTo(0.4, 4);
    expect(m.floorProfit).toBeCloseTo(0.230769, 5);
    expect(m.profitLevel).toBe('GREEN');
    expect(m.discountLabel).toBe('按量原价');
    expect(m.weeklyCredits).toBe(5000);
    expect(m.windowCredits).toBe(1000);
    expect(m.windowHours).toBe(5);
    expect(formatProfitPct(m.referenceProfit)).toBe('40.0%');
    expect(formatProfitPct(m.floorProfit)).toBe('23.1%');
  });

  it('促销版 ¥200 / 22,000：参考 34.0%、保底 15.4%（黄，需确认）', () => {
    const m = computePlanMetrics({
      priceYuan: 200,
      totalCredits: 22000,
      durationWeeks: 4,
      defaultMultiplier: 1.666667,
      minMultiplier: 1.3
    });
    expect(m.discountLabel).toBe('9.1 折（91%）');
    expect(formatProfitPct(m.referenceProfit)).toBe('34.0%');
    expect(formatProfitPct(m.floorProfit)).toBe('15.4%');
    expect(m.profitLevel).toBe('YELLOW');
    expect(m.weeklyCredits).toBe(5500);
    expect(m.windowCredits).toBe(1100);
  });

  it('亏本版 ¥200 / 26,667：参考 20.0%、保底 -2.6%（红，不能发布）', () => {
    const m = computePlanMetrics({
      priceYuan: 200,
      totalCredits: 26667,
      durationWeeks: 4,
      defaultMultiplier: 1.666667,
      minMultiplier: 1.3
    });
    expect(m.discountLabel).toBe('7.5 折（75%）');
    expect(formatProfitPct(m.referenceProfit)).toBe('20.0%');
    expect(formatProfitPct(m.floorProfit)).toBe('-2.6%');
    expect(m.profitLevel).toBe('RED');
    expect(profitLevelLabel(m.profitLevel)).toBe('不能发布');
    expect(profitLevelLabel(m.profitLevel, true)).toBe('不能发布');
  });

  it('利润等级边界：<0 红、0–20% 黄、≥20% 绿；无效输入按红处理', () => {
    expect(profitLevelOf(-0.001)).toBe('RED');
    expect(profitLevelOf(0)).toBe('YELLOW');
    expect(profitLevelOf(0.19999)).toBe('YELLOW');
    expect(profitLevelOf(0.2)).toBe('GREEN');
    expect(profitLevelOf(null)).toBe('RED');
    expect(profitLevelLabel('GREEN')).toBe('≥ 20%');
    expect(profitLevelLabel('YELLOW')).toBe('需确认');
    expect(profitLevelLabel('RED')).toBe('不能发布');
  });

  it('后端 BigDecimal 以字符串下发时同样可格式化（防止参考利润显示 — 与预览误标不能发布）', () => {
    expect(formatProfitPct('0.4000001200')).toBe('40.0%');
    expect(formatProfitPct('0.2307692308')).toBe('23.1%');
    expect(formatProfitPct('-0.026')).toBe('-2.6%');
    expect(formatProfitPct('')).toBe('—');
    expect(formatDiscountRatio('1.0000')).toBe('按量原价');
    expect(formatDiscountRatio('0.9100')).toBe('9.1 折（91%）');
    expect(profitLevelOf('0.2307692308')).toBe('GREEN');
    expect(profitLevelOf('0.1')).toBe('YELLOW');
    expect(profitLevelOf('-0.02')).toBe('RED');
    expect(profitLevelOf('')).toBe('RED');
    expect(formatPercentSmart('0.0625')).toBe('6.25%');
  });

  it('保底利润公式：Kp_min = 整期价 × 100 × 最低倍率 ÷ 一期积分，利润 = 1 − 1/Kp', () => {
    // 改 glm-5.3-flash 倍率 1.30 → 0.90：保底利润 -11.1%
    const profit = computePlanProfit(200, 20000, 0.9)!;
    expect(formatProfitPct(profit)).toBe('-11.1%');
    expect(computePlanProfit(0, 20000, 1.3)).toBeNull();
    expect(computePlanProfit(200, 0, 1.3)).toBeNull();
  });

  it('模板常量：LITE4 40/4,000、PRO4 200/20,000、MAX4 680/68,000，周期 4 周', () => {
    expect(PLAN_TEMPLATES.map((t) => [t.planCode, t.priceYuan, t.totalCredits, t.durationWeeks])).toEqual([
      ['LITE4', 40, 4000, 4],
      ['PRO4', 200, 20000, 4],
      ['MAX4', 680, 68000, 4]
    ]);
  });
});

describe('格式化与纯函数工具', () => {
  it('千分位与金额格式', () => {
    expect(formatThousands(1103)).toBe('1,103');
    expect(formatThousands(null)).toBe('—');
    expect(formatPlanPrice(200)).toBe('200');
    expect(formatPlanPrice(199.5)).toBe('199.5');
    expect(formatCostSmart(0.06)).toBe('0.06');
    expect(formatCostSmart(0.015)).toBe('0.015');
    expect(formatCostSmart(0.209)).toBe('0.209');
    expect(formatCostSmart(0.1065)).toBe('0.1065');
    expect(formatCostTriple(GLM_53)).toBe('8.49 / 2.12 / 29.70');
    expect(formatCostTriple(null)).toBe('—');
    expect(formatMultiplier(1.666667)).toBe('1.67');
    expect(formatMultiplier(1.3)).toBe('1.30');
    expect(formatMultiplier(null)).toBe('—');
    expect(formatPercentSmart(0.05)).toBe('5%');
    expect(formatPercentSmart(0.0625)).toBe('6.25%');
  });

  it('积分价展示：整数千分位；缺价显示 —', () => {
    const p = computeCreditPrice(DEEPSEEK_FLASH, 1.5)!;
    expect(formatCreditValue(p)).toBe('300 / 6 / 1,200');
    expect(formatCreditValue(null)).toBe('—');
  });

  it('倍率草稿校验：留空=继承，>=1 合法，<1 / 非数字非法', () => {
    expect(parseMultiplierDraft('')).toEqual({ empty: true, value: null, valid: true });
    expect(parseMultiplierDraft(' 1.3 ')).toEqual({ empty: false, value: 1.3, valid: true });
    expect(parseMultiplierDraft('0.9')).toEqual({ empty: false, value: null, valid: false });
    expect(parseMultiplierDraft('abc')).toEqual({ empty: false, value: null, valid: false });
    expect(parseMultiplierDraft('-1')).toEqual({ empty: false, value: null, valid: false });
    expect(parseMultiplierDraft('1')).toEqual({ empty: false, value: 1, valid: true });
  });

  it('草稿变更判定：数值相同不算改动，空与有值互转算改动', () => {
    expect(draftChanged('1.30', '1.3')).toBe(false);
    expect(draftChanged('', '')).toBe(false);
    expect(draftChanged('  ', '')).toBe(false);
    expect(draftChanged('', '1.3')).toBe(true);
    expect(draftChanged('1.4', '1.3')).toBe(true);
    expect(draftChanged('1.3', '')).toBe(true);
  });

  it('订阅等效成本：月费 ÷ 月额度 × 牌价（缓存读缺省同输入），不写库', () => {
    const r = computeEquivalentCost(10, 200, { input: 1.2, cachedInput: 0.3, output: 4.18 })!;
    expect(r.ratio).toBeCloseTo(0.05, 10);
    expect(r.input).toBeCloseTo(0.06, 10);
    expect(r.cachedInput).toBeCloseTo(0.015, 10);
    expect(r.output).toBeCloseTo(0.209, 10);
    const fallbackCache = computeEquivalentCost(10, 100, { input: 10, cachedInput: null, output: 20 })!;
    expect(fallbackCache.cachedInput).toBeCloseTo(1, 10);
    expect(computeEquivalentCost(0, 200, { input: 1, output: 1 })).toBeNull();
    expect(computeEquivalentCost(10, 0, { input: 1, output: 1 })).toBeNull();
    expect(computeEquivalentCost(10, 200, null)).toBeNull();
  });

  it('时间与变更值展示', () => {
    expect(formatDateTime('2026-12-31T10:00:00')).toBe('2026-12-31 10:00');
    const epoch = new Date(2026, 11, 31, 10, 5).getTime();
    expect(formatDateTime(epoch)).toBe('2026-12-31 10:05');
    expect(formatDateTime(new Date(epoch))).toBe('2026-12-31 10:05');
    expect(formatDateTime(null)).toBe('—');
    expect(formatChangeValue('CNY|2|0.04|8')).toBe('2 / 0.04 / 8');
    expect(formatChangeValue('1.666667')).toBe('1.666667');
    expect(formatChangeValue(null)).toBe('—');
    expect(scopeTargetText({ scope: 'MODEL', provider: 'ZHIPU', modelName: 'glm-5.3' })).toBe('ZHIPU / glm-5.3 · 模型倍率');
    expect(scopeTargetText({ scope: 'DEFAULT' })).toBe('默认倍率');
    expect(scopeTargetText({ scope: 'COST', provider: 'OPENCODE', modelName: 'glm-5.3' })).toBe('OPENCODE / glm-5.3 · 成本价');
  });

  it('毛利率提示：默认 K 1.666667 → 40%', () => {
    expect(grossMarginOf(1.666667)).toBeCloseTo(0.4, 4);
    expect(Math.round(grossMarginOf(1.666667) * 100)).toBe(40);
  });
});

describe('定价中心接线守卫（计划 §5.3 可见元素来源表）', () => {
  const vue = read('./center.vue');
  const api = read('../../api/pricing/center.ts');

  it('页面与 API 文件存在且使用脚本 setup + 统一请求封装', () => {
    expect(vue).toContain('<script setup lang="ts">');
    expect(api).toContain("import request from '@/utils/request'");
    expect(api).not.toContain('axios.create');
    expect(vue).toContain("from '@/api/pricing/center'");
  });

  it('页头含标题、三层倍率提示条、保存并发布按钮', () => {
    expect(vue).toContain('title="定价中心"');
    expect(vue).toContain('生效倍率 = 模型（有值）> 厂商（有值）> 默认 K，只取一层不相乘；留空继承、清空恢复继承');
    expect(vue).toContain('保存并发布');
    expect(vue).toContain('hasDirtyEdits');
  });

  it('含默认 K / 最低生效倍率 / 随包参考价 / 待生效预约 / 搜索框', () => {
    expect(vue).toContain('默认倍率 K');
    expect(vue).toContain('用满毛利');
    expect(vue).toContain('当前最低生效倍率');
    expect(vue).toContain('随包参考价');
    expect(vue).toContain('overview.snapshotDate');
    expect(vue).toContain('overview.referenceModelCount');
    expect(vue).toContain('个模型');
    expect(vue).toContain('待生效预约');
    expect(vue).toContain('搜索模型名');
  });

  it('模型表含参考价 / 成本价 / 模型倍率 / 生效倍率 / 积分价 / 改成本价', () => {
    expect(vue).toContain('参考价');
    expect(vue).toContain('成本价');
    expect(vue).toContain('模型倍率');
    expect(vue).toContain('生效倍率');
    expect(vue).toContain('积分价');
    expect(vue).toContain('已配置');
    expect(vue).toContain('改成本价');
    expect(vue).toContain('恢复继承');
  });

  it('改成本价弹窗含三项输入、参考价、采用参考价、订阅等效成本小计算器、立即/预约、原因、预览', () => {
    for (const text of ['采用参考价', '订阅等效成本', '月费', '月额度', '模型牌价', '立即生效', '预约生效', '调整原因', '预览']) {
      expect(vue, `缺少「${text}」`).toContain(text);
    }
  });

  it('影响预览弹窗含受影响模型、在售套餐参考/保底利润旧→新、红条、黄条确认、当前租户价差、生效时间/原因', () => {
    for (const text of [
      '改价影响预览',
      '受影响模型',
      '在售套餐影响',
      '参考利润',
      '保底利润',
      '不能保存',
      '需确认',
      '当前租户价差',
      '确认保存',
      '确认预约',
      '生效时间'
    ]) {
      expect(vue, `缺少「${text}」`).toContain(text);
    }
  });

  it('预览/上下架按后端 VO 字段接线（生效倍率旧新字段、newBlocking、enabled 布尔）', () => {
    expect(vue).toContain('am.oldEffectiveMultiplier');
    expect(vue).toContain('am.newEffectiveMultiplier');
    expect(vue).toContain('pi.newBlocking');
    expect(vue).toContain('enabled: enabling');
  });

  it('套餐区含模板 LITE4/PRO4/MAX4、应用模板、双利润标签、编辑/上架下架', () => {
    for (const text of ['LITE4', 'PRO4', 'MAX4', '应用模板', '参考利润', '保底利润', '按量折扣', '在订', '上架', '下架']) {
      expect(vue, `缺少「${text}」`).toContain(text);
    }
    expect(PLAN_TEMPLATES.map((t) => t.planCode)).toEqual(['LITE4', 'PRO4', 'MAX4']);
  });

  it('变更记录区含最近 20 条与七列信息', () => {
    expect(vue).toContain('变更记录');
    expect(vue).toContain('最近 20 条');
    expect(vue).toContain('getPricingChangeLogs(20)');
    expect(vue).toContain('log.operId');
    for (const text of ['谁', '何时', '范围', '旧 → 新', '原因', '生效时间', '状态']) {
      expect(vue, `缺少「${text}」`).toContain(text);
    }
  });

  it('权限串三段式：编辑动作走 v-hasPermi smartdock:pricing:manage', () => {
    expect(vue).toContain("v-hasPermi=\"['smartdock:pricing:manage']\"");
    expect(vue).toContain('checkPermi');
  });

  it('无计划 §5.3 未授权的页面模块（客户与订单 / 在线支付 / 体检卡 / 活动系统）', () => {
    for (const forbidden of ['客户与订单', '在线支付', '体检卡', '活动系统']) {
      expect(vue, `不应出现未授权模块「${forbidden}」`).not.toContain(forbidden);
    }
  });

  it('样式安静：无渐变辉光，宽表在容器内横向滚动（390 不撑破页面）', () => {
    expect(vue).not.toMatch(/gradient/i);
    expect(vue).toContain('overflow-x: auto');
    expect(vue).toMatch(/@media\s*\(max-width:\s*\d+px\)/);
  });

  it('API 文件导出计划 §3.2 全部 8 个接口路径', () => {
    expect(api).toContain("const BASE = '/pricing-center'");
    for (const [fn, path, method] of [
      ['getPricingOverview', '${BASE}/overview', 'get'],
      ['previewPricingChange', '${BASE}/preview', 'post'],
      ['savePricingChange', '${BASE}/save', 'post'],
      ['publishCurrentTenant', '${BASE}/publish', 'post'],
      ['getPricingChangeLogs', '${BASE}/change-logs', 'get'],
      ['cancelPendingChange', '${BASE}/pending/cancel', 'post'],
      ['savePricingPlan', '${BASE}/plan/save', 'post'],
      ['changePricingPlanStatus', '${BASE}/plan/change-status', 'post']
    ] as const) {
      expect(api, `缺少导出 ${fn}`).toContain(`export const ${fn}`);
      expect(api, `缺少路径 ${path}`).toContain(path);
      expect(api, `缺少方法 ${method}`).toContain(`method: '${method}'`);
    }
  });
});
