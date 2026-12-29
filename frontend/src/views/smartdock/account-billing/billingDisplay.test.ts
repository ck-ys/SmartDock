/**
 * 工单 2（2026-12-27）账户与账单 / 积分套餐版面守卫：
 * - BILL-01：副标题只说用途、钱包卡备注过滤过程话、每个页签统一 4 格指标、充值订单空提示只留一处且不写「点右上角」
 * - CR-01：「最受欢迎」徽标放进卡片内部
 * - Q8：筛选提交按钮叫「搜索」
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { walletRemarkText } from './walletDisplay';

const read = (rel: string) => readFileSync(resolve(__dirname, rel), 'utf8');
const page = read('index.vue');
const overview = read('components/OverviewTab.vue');
const orders = read('components/OrdersTab.vue');
const ledger = read('components/LedgerTab.vue');
const credit = read('../ai-credit/index.vue');

function metricArrays(source: string): string[] {
  return [...source.matchAll(/emit\('metrics',\s*\[([\s\S]*?)\]\s*\);/g)].map((m) => m[1]);
}
function labelCount(arr: string): number {
  return (arr.match(/label:/g) || []).length;
}

describe('BILL-01 账户与账单文案与指标卡', () => {
  it('副标题去掉改造史，只说用途', () => {
    const m = page.match(/subtitle="([^"]*)"/);
    expect(m).not.toBeNull();
    const subtitle = m![1];
    expect(subtitle).not.toContain('原「');
    expect(subtitle).not.toContain('三菜单合并');
    expect(subtitle).toMatch(/钱包|资金/);
    expect(subtitle).toMatch(/充值订单/);
  });

  it('钱包卡备注过滤「自动初始化主钱包 / 板 Q4 多单位对比演示租户 / 基线初始化」这类过程/演示话', () => {
    expect(walletRemarkText('自动初始化主钱包')).toBe('');
    expect(walletRemarkText('板 Q4 多单位对比演示租户')).toBe('');
    expect(walletRemarkText('基线初始化')).toBe('');
    expect(walletRemarkText('  ')).toBe('');
    expect(walletRemarkText(null)).toBe('');
    expect(walletRemarkText('财务专用')).toBe('财务专用');
    expect(overview).toContain('walletRemarkText(row.remark)');
    expect(overview).not.toMatch(/row\.tenantId[^<]*row\.remark \?/);
  });

  it('账户总览 / 钱包流水有数据时固定渲染 4 格指标；充值订单 0 条不出 4 张 0 卡', () => {
    const ov = metricArrays(overview);
    expect(ov.length).toBeGreaterThanOrEqual(2);
    for (const arr of ov) expect(labelCount(arr)).toBe(4);
    expect(overview).not.toContain("{ label: '异常钱包'");
    expect(overview).toContain("{ label: '低于阈值'");

    const lg = metricArrays(ledger);
    expect(lg.length).toBeGreaterThanOrEqual(2);
    for (const arr of lg) expect(labelCount(arr)).toBe(4);

    // 充值订单指标改由纯函数 buildOrderMetrics 产出：0 条返回空数组，有数据时 4 格
    expect(orders).toContain('buildOrderMetrics(');
    expect(orders).not.toContain("label: '订单总数'");
  });

  it('钱包流水余额头副文案改「全部钱包合计」，不再声称合计按筛选算', () => {
    expect(ledger).toContain('全部钱包合计');
    expect(ledger).not.toContain('合计按当前筛选条件算');
  });

  it('账户总览按真实数据渲染（不隐藏钱包、不写死合计）', () => {
    expect(overview).toContain('v-for="row in walletList"');
    expect(overview).not.toContain('987311');
    expect(overview).toContain('getWalletSummary()');
  });

  it('充值订单空提示只留一处，不再写「点右上角」，也不再额外弹摘要条', () => {
    expect(orders).not.toContain('点右上角');
    expect(orders).not.toContain('ab-empty-strip');
    expect((orders.match(/暂无充值申请/g) || []).length).toBe(1);
  });
});

describe('CR-01 积分套餐「最受欢迎」徽标在卡片内', () => {
  it('徽标不再骑在卡片上沿（无负 top），位于卡片内部右上', () => {
    expect(credit).toMatch(/\.plan-card\s*\{[^}]*position:\s*relative/);
    const hotCss = credit.match(/\.plan-hot-badge\s*\{([^}]*)\}/);
    expect(hotCss).not.toBeNull();
    expect(hotCss![1]).not.toMatch(/top:\s*-/);
    expect(hotCss![1]).toMatch(/top:\s*8px/);
    expect(hotCss![1]).toMatch(/right:\s*\d+px/);
  });
});

describe('Q8 筛选按钮词表', () => {
  it('积分套餐筛选提交叫「搜索」，不再叫「查询」', () => {
    expect(credit).toContain('>搜索</el-button>');
    expect(credit).not.toContain('>查询</el-button>');
  });
});
