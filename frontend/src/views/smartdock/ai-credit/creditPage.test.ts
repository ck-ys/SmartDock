// @vitest-environment jsdom
/**
 * 定价中心批 · 客户页「套餐与加油包」：
 * - 纯函数：一期积分 / 按量折扣 / 金额与倍率格式 / 扣后余额 / 订阅状态 / 规则过滤
 * - 接线守卫：新页面可见文案与接口、旧平台配置 UI 与 API 已迁走、不含成本利润文案
 */
import { describe, expect, it, vi } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

vi.mock('@/api/smartdock/ai-credit', () => ({
  getCreditPlans: vi.fn(),
  getPriceNote: vi.fn(),
  subscribeCreditPlan: vi.fn(),
  changeCreditPlan: vi.fn(),
  boostCreditPlan: vi.fn(),
  listCreditLedger: vi.fn(),
  listLedgerUsers: vi.fn()
}));
vi.mock('@/utils/permission', () => ({ checkPermi: () => true }));
vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>();
  return { ...actual, useRouter: () => ({ push: vi.fn() }) };
});
vi.mock('@/store/modules/user', () => ({
  useUserStore: () => ({ userId: '1', roles: [], permissions: [] })
}));

import { createApp, h, nextTick } from 'vue';
import { getCreditPlans } from '@/api/smartdock/ai-credit';
import OperationsPageHeader from '@/components/OperationsPageHeader/index.vue';
import Page, {
  customerSafeRules,
  customerTextBlocked,
  expiredAlertText,
  formatDateTime,
  formatMoney,
  formatMultiplier,
  planDiscountLabel,
  planTotalCredits,
  quotaExhaustedHint,
  resolveSubscriptionState,
  walletAfterBalance
} from './index.vue';

const page = readFileSync(resolve(__dirname, 'index.vue'), 'utf8');

describe('客户页纯函数', () => {
  it('一期积分优先 totalCredits，空/0 回落 每周×周数', () => {
    expect(planTotalCredits({ totalCredits: 22000, weeklyCredits: 5000, durationWeeks: 4 })).toBe(22000);
    expect(planTotalCredits({ totalCredits: null, weeklyCredits: 5000, durationWeeks: 4 })).toBe(20000);
    expect(planTotalCredits({ totalCredits: 0, weeklyCredits: 2500, durationWeeks: 4 })).toBe(10000);
    expect(planTotalCredits({ weeklyCredits: 4000, durationWeeks: 4 })).toBe(16000);
  });

  it('按量折扣：9.1 折（91%）/ 按量原价，非法输入不出假数', () => {
    expect(planDiscountLabel(200, 22000)).toBe('9.1 折（91%）');
    expect(planDiscountLabel(170, 20000)).toBe('8.5 折（85%）');
    expect(planDiscountLabel(40, 4000)).toBe('按量原价');
    expect(planDiscountLabel(200, 20000)).toBe('按量原价');
    expect(planDiscountLabel(680, 68000)).toBe('按量原价');
    expect(planDiscountLabel(0, 0)).toBe('--');
    expect(planDiscountLabel(200, 0)).toBe('--');
    expect(planDiscountLabel(120, 10000)).toBe('按量原价');
  });

  it('金额格式固定两位，空值不显示 ¥0；后端 BigDecimal 字符串同样可格式化', () => {
    expect(formatMoney(500)).toBe('500.00');
    expect(formatMoney(200)).toBe('200.00');
    expect(formatMoney(0)).toBe('0.00');
    expect(formatMoney('200.00')).toBe('200.00');
    expect(formatMoney('40.5')).toBe('40.50');
    expect(formatMoney(null)).toBe('--');
    expect(formatMoney(undefined)).toBe('--');
    expect(formatMoney(Number.NaN)).toBe('--');
  });

  it('倍率格式保留两位，空值显示 --；字符串输入同样可格式化', () => {
    expect(formatMultiplier(1.666667)).toBe('1.67');
    expect(formatMultiplier(1.3)).toBe('1.30');
    expect(formatMultiplier('1.666667')).toBe('1.67');
    expect(formatMultiplier('1.30')).toBe('1.30');
    expect(formatMultiplier(null)).toBe('--');
    expect(formatMultiplier(undefined)).toBe('--');
  });

  it('扣后余额：余额未知不编数，浮点结果按分收敛', () => {
    expect(walletAfterBalance(500, 200)).toBe(300);
    expect(walletAfterBalance(500.1, 200.2)).toBe(299.9);
    expect(walletAfterBalance(50, 200)).toBe(-150);
    expect(walletAfterBalance(null, 200)).toBeNull();
    expect(walletAfterBalance(undefined, 200)).toBeNull();
    expect(walletAfterBalance(500, Number.NaN)).toBeNull();
  });

  it('订阅状态：生效中 / 已到期 / 未订阅', () => {
    expect(resolveSubscriptionState(true, false, null)).toBe('active');
    expect(resolveSubscriptionState(false, true, null)).toBe('expired');
    expect(resolveSubscriptionState(false, false, '2026-12-01 00:00:00')).toBe('expired');
    expect(resolveSubscriptionState(false, false, null)).toBe('none');
    expect(resolveSubscriptionState(false, undefined, '')).toBe('none');
  });

  it('额度用尽与到期分开：周池/窗口用完各自提示，不承诺自动转钱包', () => {
    const both = quotaExhaustedHint(5000, 5000, 2500, 2500, false);
    expect(both).toContain('本周周池已用完（每 7 天恢复）');
    expect(both).toContain('5h 窗口额度已用完');
    expect(both).toContain('这是额度用完，不是套餐到期');
    expect(both).toContain('未开启「自动扣余额」');
    const weeklyOnly = quotaExhaustedHint(5000, 5000, 0, 2500, true);
    expect(weeklyOnly).toContain('本周周池已用完');
    expect(weeklyOnly).not.toContain('5h 窗口额度已用完');
    expect(weeklyOnly).toContain('已开启「自动扣余额」');
    expect(quotaExhaustedHint(0, 5000, 0, 2500, false)).toBe('');
    expect(quotaExhaustedHint(5000, 0, 0, 0, false)).toBe('');
  });

  it('价格说明规则过滤成本 / 利润文案，并兜底给客户规则', () => {
    const filtered = customerSafeRules(['1 积分 = 1 分钱', '积分价 = 成本价 × 倍率', '参考利润 40%', '到期即停']);
    expect(filtered).toEqual(['1 积分 = 1 分钱', '到期即停']);
    const fallback = customerSafeRules(['保底利润 20%', '']);
    expect(fallback.length).toBeGreaterThanOrEqual(3);
    expect(fallback.join('')).not.toMatch(/成本|利润/);
    expect(fallback.join('')).toContain('1 积分');
    expect(customerSafeRules(null)).toEqual(fallback);
    expect(customerTextBlocked('模型 glm 成本价更新')).toBe(true);
    expect(customerTextBlocked('ZHIPU 厂商倍率 1.67 → 1.30')).toBe(false);
    expect(customerTextBlocked(null)).toBe(false);
  });

  it('时间格式：yyyy-MM-dd HH:mm', () => {
    expect(formatDateTime('2026-12-30T10:00:00')).toBe('2026-12-30 10:00');
    expect(formatDateTime('2026-12-30 10:00:00')).toBe('2026-12-30 10:00');
    expect(formatDateTime(null)).toBe('--');
  });

  it('页面挂载可渲染（纯函数在模板可用，空数据不报错）', async () => {
    const el = document.createElement('div');
    document.body.appendChild(el);
    const app = createApp({ render: () => h(Page) });
    app.directive('hasPermi', {});
    app.mount(el);
    await nextTick();
    await new Promise((r) => setTimeout(r, 0));
    await nextTick();
    expect(el.textContent).toContain('套餐与加油包');
    expect(el.textContent).toContain('租户钱包余额');
    expect(el.textContent).toContain('价格说明');
    expect(el.textContent).toContain('去充值');
    expect(el.textContent).toContain('当前订阅');
    app.unmount();
    el.remove();
  });
});

describe('扣费方式与当前订阅一致', () => {
  it.each([
    [false, true, false, '已暂停', '未开启自动扣余额，续费或购买套餐后恢复'],
    [false, true, true, '钱包余额', '按实际用量扣钱包'],
    [false, false, false, '钱包余额', '按实际用量扣钱包'],
    [true, false, false, '套餐积分', '套餐用完暂停'],
    [true, false, true, '套餐 + 余额', '套餐用完自动扣余额']
  ] as const)('生效 %s，到期 %s，自动扣余额 %s', async (subscribed, subscriptionExpired, walletFallbackEnabled, value, hint) => {
    const response = { data: { summary: { subscribed, endTime: null }, subscriptionExpired, walletFallbackEnabled, walletBalance: 120 } };
    vi.mocked(getCreditPlans).mockResolvedValueOnce(response as Awaited<ReturnType<typeof getCreditPlans>>);
    const el = document.createElement('div');
    const app = createApp(Page);
    app.directive('hasPermi', {});
    app.component('OperationsPageHeader', OperationsPageHeader);
    app.mount(el);
    try {
      const initial = el.querySelector('.dcs-ops-metrics')?.textContent || '';
      await nextTick();
      await nextTick();
      const metric = el.querySelectorAll('.dcs-ops-metric')[1];
      expect(metric?.querySelector('strong')?.textContent).toBe(value);
      expect(metric?.textContent).toContain(hint);
      expect(el.querySelector('.wallet-bar__value')?.textContent).toBe('¥120.00');
      expect(initial).not.toContain('按实际用量扣钱包');
      if (subscriptionExpired && !walletFallbackEnabled) {
        expect(el.querySelector('.sub-hero__hint')?.textContent).toContain('续费或购买新套餐后恢复');
        expect(el.textContent).not.toContain('请自行开启');
      }
    } finally {
      app.unmount();
    }
  });
});

describe('客户页接线守卫', () => {
  it('页头与钱包条：标题「套餐与加油包」、1 积分=1 分钱、扣减顺序、价格说明、去充值', () => {
    expect(page).toContain('title="套餐与加油包"');
    expect(page).toMatch(/1 积分\s*=\s*1 分钱/);
    expect(page).toContain('套餐周池 → 加油包 → 钱包余额');
    expect(page).toContain('自动扣余额');
    expect(page).toContain('租户钱包余额');
    expect(page).toContain('价格说明');
    expect(page).toContain('去充值');
    expect(page).toContain("'/tenant/account-billing'");
  });

  it('当前订阅卡：三种状态、到期提示、冻结提示、5h 窗口与整周期总量', () => {
    expect(page).toContain('生效中');
    expect(page).toContain('未订阅');
    expect(page).toContain('已到期');
    expect(expiredAlertText(false, true)).toBe('套餐已到期，AI 调用已暂停。续费或购买新套餐后可恢复。');
    expect(expiredAlertText(false, false)).toBe('套餐已到期，AI 调用已暂停。请联系管理员。');
    expect(expiredAlertText(true, false)).toBe('套餐已到期，已开启「自动扣余额」，继续对话按钱包余额计费。');
    expect(page).toContain('加油包自购买起 12 个月有效，过期未用失效');
    expect(page).toContain('未过期部分暂时冻结，续费后恢复');
    expect(page).toContain('每周剩余');
    expect(page).toContain('5h 窗口');
    expect(page).toContain('整周期总量');
    expect(page).toContain('加油包余额');
  });

  it('套餐与加油包：购买 / 续费 / 升档与权限入口（无赠送入口）', () => {
    expect(page).toContain('购买 · 扣钱包');
    expect(page).toContain('续费 · 扣钱包');
    expect(page).toContain('升档补差价');
    expect(page).toContain('一次性');
    expect(page).toContain('不受窗口限制');
    expect(page).toContain('按量折扣');
    // 2026-12-30 回修：自托管形态下 showCommercial 恒为 false 会把 Q5 购买/续费/升档/加油包按钮全部藏掉，
    // 按板 Q5-1 改为仅按权限与在售状态控制，不再挂商业化开关
    expect(page).not.toContain('showCommercial');
    expect(page).not.toContain('canShowCommercialEntry');
    expect(page).toContain('v-hasPermi="[\'smartdock:aicredit:subscribe\']"');
    expect(page).not.toContain('smartdock:aicredit:plan-edit');
    expect(page).not.toContain('赠送');
    expect(page).not.toContain('onGrantPlan');
    expect(page).not.toContain('onGrantBoost');
    expect(page).toMatch(/v-hasPermi="\['smartdock:aicredit:subscribe'\]"[\s\S]{0,300}openBuyDialog\(p, 'buy'\)/);
    expect(page).toMatch(/v-if="canUpgrade\(p\)"/);
    // 2026-12-30 审查回修：升档按每周单价比较（跨周期旧档可升），订阅中当前档即使停售也可见，其他档不再显示「购买」
    expect(page).toContain('planWeeklyPrice(p) > planWeeklyPrice(cur)');
    expect(page).toContain('p.enabled !== \'0\' || (summary.value.subscribed && summary.value.planCode === p.planCode)');
    expect(page).toContain('!isCurrentPlan(p) && !canUpgrade(p) && !summary.subscribed');
    expect(page).not.toContain('Number(p.priceYuan) > Number(cur.priceYuan)');
  });

  it('购买确认弹窗：整期价 / 一期积分 / 扣款方式 / 余额→扣后余额 / 四条规则小字', () => {
    expect(page).toContain('buyDialog');
    expect(page).toContain('整期价');
    expect(page).toContain('一期积分');
    expect(page).toContain('扣款方式');
    expect(page).toContain('扣后余额');
    expect(page).toContain('到期即停');
    expect(page).toContain('续费顺延');
    expect(page).toContain('套餐周额度每 7 天清零');
    expect(page).toContain('过期未用失效');
    expect(page).toContain('按消费时生效倍率扣');
    expect(page).toContain('不锁购买时倍率');
    expect(page).toContain('subscribeCreditPlan');
    expect(page).toContain('changeCreditPlan');
    expect(page).toContain('boostCreditPlan');
  });

  it('价格说明弹窗：调用 getPriceNote，展示默认/最低/最高倍率、最近调整、倍率表、规则，仅「知道了」', () => {
    expect(page).toContain('getPriceNote');
    expect(page).toContain('当前默认倍率');
    expect(page).toContain('当前最低生效倍率');
    expect(page).toContain('当前最高生效倍率');
    expect(page).toContain('最近调整');
    expect(page).toContain('providerMultipliers');
    expect(page).toContain('modelOverrides');
    expect(page).toContain('recentChanges');
    expect(page).toContain('调价通知');
    expect(page).toContain('知道了');
    expect(page).toContain('customerSafeRules');
  });

  it('积分流水保留：筛选 / 搜索 / 导出 / 按人筛选 / 分页 / 权限', () => {
    expect(page).toContain('积分流水');
    expect(page).toContain('>搜索</el-button>');
    expect(page).toContain('导出 Excel');
    expect(page).toContain('listLedgerUsers');
    expect(page).toContain('ledgerUserId');
    expect(page).toContain('el-pagination');
    expect(page).toContain('smartdock:wallet-ledger:list');
    expect(page).toContain('自动扣余额');
  });

  it('不再暴露平台配置：无倍率表 / 标准轮成本 / 手工系数 / 套餐改价 / 上下架 / 赠送改价弹窗', () => {
    expect(page).not.toContain('modelRates');
    expect(page).not.toContain('getModelRates');
    expect(page).not.toContain('updateModelMultiplier');
    expect(page).not.toContain('updateStandardRoundCost');
    expect(page).not.toContain('saveCreditPlan');
    expect(page).not.toContain('changeCreditPlanStatus');
    expect(page).not.toContain('openPlanEdit');
    expect(page).not.toContain('planEdit');
    expect(page).not.toContain('标准轮成本');
    expect(page).not.toContain('手工系数');
    expect(page).not.toContain('模型倍率');
    expect(page).not.toContain('赠送');
  });

  it('页面不含成本 / 利润类平台配置文案或字段', () => {
    expect(page).not.toMatch(/成本/);
    expect(page).not.toMatch(/利润/);
    expect(page).not.toContain('unitPrice');
  });

  it('只 import 客户页需要的 API，旧平台配置 API 不再 import', () => {
    const block = page.match(/import\s*\{([\s\S]*?)\}\s*from\s*'@\/api\/smartdock\/ai-credit'/);
    expect(block).not.toBeNull();
    const names = block![1];
    expect(names).toContain('getCreditPlans');
    expect(names).toContain('getPriceNote');
    expect(names).toContain('subscribeCreditPlan');
    expect(names).toContain('boostCreditPlan');
    expect(names).toContain('changeCreditPlan');
    expect(names).toContain('listCreditLedger');
    expect(names).toContain('listLedgerUsers');
    for (const removed of ['saveCreditPlan', 'changeCreditPlanStatus', 'getModelRates', 'updateModelMultiplier', 'updateStandardRoundCost']) {
      expect(names).not.toContain(removed);
    }
  });
});
