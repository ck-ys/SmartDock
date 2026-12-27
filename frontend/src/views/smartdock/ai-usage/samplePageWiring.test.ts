/**
 * 用量与成本页 Q6-1/Q7-1 样板接线守卫：
 * 普通成员 KPI 下补无权限说明、不伪造我的用量；管理员明细列宽预算 + 默认收列 + 状态文字圆点；清界面内部话术。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.join(HERE, '..', '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8');

describe('用量与成本 · Q6-1 / Q7-1 样板', () => {
  const page = read('views/smartdock/ai-usage/index.vue');
  const overviewCard = page.slice(page.indexOf('<el-card shadow="never" class="usage-overview-card">'), page.indexOf('</el-card>', page.indexOf('usage-overview-strip')));

  it('普通成员轻量态：保留 4 个 KPI，下方按 !viewPerms.canViewDetail 显示无权限说明，不伪造「我的用量」', () => {
    for (const label of ['今日 tokens', '今日估算成本', '本月累计成本', '计费状态']) {
      expect(page).toContain(label);
    }
    expect(overviewCard).toContain('v-if="!viewPerms.canViewDetail"');
    expect(overviewCard).toContain('按人汇总与调用明细仅管理员可见');
    expect(overviewCard.indexOf('按人汇总与调用明细仅管理员可见')).toBeGreaterThan(overviewCard.indexOf('usage-overview-strip'));
    expect(page).not.toContain('我的用量');
    expect(page).not.toContain('本人用量');
  });

  it('管理员明细：列设置默认隐藏低价值列 + 按列显隐渲染，移除 1838px 固定最小宽', () => {
    expect(page).toContain("from './usagePolicy'");
    expect(page).toContain('USAGE_DETAIL_DEFAULT_HIDDEN_COLUMNS');
    expect(page).toContain('isUsageDetailColumnVisible');
    expect(page).toContain("from '@/components/TableColumnSettings/index.vue'");
    expect(page).toContain('readHiddenColumns');
    expect(page).toContain('TableColumnSettings');
    expect(page).toContain('isDetailColVisible(');
    expect(page.match(/v-if="isDetailColVisible\(/g)?.length ?? 0).toBeGreaterThanOrEqual(10);
    expect(page).toContain('usage-detail-table');
    expect(page).toContain('.usage-table-wrap :deep(.usage-detail-table)');
    expect(page).not.toContain('min-width: 1838px');
  });

  it('筛选条收紧凑：调用方/状态/场景/配置宽度收敛并带列设置入口，不横向溢出', () => {
    expect(page).toContain('class="usage-caller"');
    expect(page).toContain('.usage-caller');
    expect(page).toContain('width: 130px;');
    expect(page).toContain('width: 100px;');
    expect(page).toContain('width: 120px;');
    expect(page).toContain('width: 110px;');
  });

  it('状态列文字 + 小圆点（桌面与移动卡片一致），不再用纯色块表达成功/失败', () => {
    expect(page.match(/usageStatusMeta\(row\.success\)/g)?.length ?? 0).toBeGreaterThanOrEqual(2);
    expect(page).toContain('status-dot');
    expect(page).not.toContain('ui-pill--pos');
    expect(page).not.toContain('ui-pill--neg');
    expect(page).not.toContain("row.success === '1' ? '成功' : '失败'");
  });

  it('四态统一：overview / operator / list / analysis 失败都有重试，移动明细加载中不先显示「没有明细」', () => {
    for (const flag of ['overviewError', 'operatorError', 'listError', 'analysisError']) {
      expect(page).toContain(flag);
    }
    expect(page.match(/重试/g)?.length ?? 0).toBeGreaterThanOrEqual(4);
    expect(page).toContain('v-if="loading && !usageList.length"');
    expect(page).toContain('try {');
    expect(page).toContain('finally {');
  });

  it('界面文案清理：去掉内部范围话术，390 KPI 长数字可折行不溢出', () => {
    expect(page).not.toContain('拦截不在本期');
    expect(page).not.toContain('两个导出');
    expect(page).toContain('.usage-overview-strip .ui-kpi__value');
    expect(page).toContain('overflow-wrap: anywhere');
  });
});
