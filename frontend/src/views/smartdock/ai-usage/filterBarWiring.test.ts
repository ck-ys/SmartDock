import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.join(HERE, '..', '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8');

const page = read('views/smartdock/ai-usage/index.vue');
const detailStart = page.indexOf('class="dcs-ops-table-card"');
const detailEnd = page.indexOf('v-if="listError && !loading"', detailStart);
const detailHeader = page.slice(detailStart, detailEnd);
const popoverStart = detailHeader.indexOf('<el-popover');
const beforePopover = detailHeader.slice(0, popoverStart);
const popover = detailHeader.slice(popoverStart);

describe('用量与成本 · 明细筛选收拢 + 更多筛选接线', () => {
  it('主筛选条只留调用方 + 状态，其余条件收进「更多筛选」弹层', () => {
    expect(beforePopover).toContain('v-model="queryParams.caller"');
    expect(beforePopover).toContain('class="usage-caller"');
    expect(beforePopover).toContain('v-model="queryParams.success"');
    expect(beforePopover).toContain('class="usage-status"');
    expect(beforePopover).not.toContain('v-model="queryParams.scene"');
    expect(beforePopover).not.toContain('v-model="queryParams.configId"');
    expect(beforePopover).not.toContain('v-model="timeRange"');
  });

  it('「更多筛选」按钮带已选数量徽标，弹层保留场景 / 配置 ID / 日期范围与原有输入约束', () => {
    expect(popover).toContain('<el-popover');
    expect(popover).toContain('trigger="click"');
    expect(popover).toContain('更多筛选');
    expect(popover).toContain('moreFilterCount');
    expect(popover).toContain('more-filter-badge');
    expect(popover).toContain('v-model="queryParams.scene"');
    expect(popover).toContain('class="usage-scene"');
    expect(popover).toContain('v-model="queryParams.configId"');
    expect(popover).toContain('class="usage-config"');
    expect(popover).toContain("queryParams.configId = String(queryParams.configId ?? '').replace(/\\D/g, '')");
    expect(popover).toContain('v-model="timeRange"');
    expect(popover).toContain('class="usage-range"');
    expect(popover).toMatch(/<el-form-item[^>]*prop="scene"[\s\S]{0,500}queryParams\.scene/);
    expect(popover).toMatch(/<el-form-item[^>]*prop="configId"[\s\S]{0,500}queryParams\.configId/);
    expect(popover).toMatch(/<el-form-item[^>]*class="more-filter-date"[\s\S]{0,500}v-model="timeRange"/);
    expect(popover).toContain('placeholder="场景"');
    expect(popover).toContain('placeholder="配置 ID"');
    expect(popover).toContain('aria-label="按调用时间范围筛选"');
  });

  it('搜索 / 重置走原 handleQuery / resetQuery；导出与列设置仍留在筛选条上', () => {
    expect(detailHeader).toContain('exportUsage');
    expect(detailHeader).toContain('TableColumnSettings');
    expect(popover).toMatch(/@click="applyMoreFilters"[^>]*>\s*搜索\s*<\/el-button>/);
    expect(popover).toMatch(/@click="resetMoreFilters"[^>]*>\s*重置\s*<\/el-button>/);
    const apply = page.slice(page.indexOf('const applyMoreFilters ='), page.indexOf('const resetMoreFilters ='));
    expect(apply).toContain('handleQuery()');
    expect(apply).toContain('moreFilterPopoverRef.value?.hide?.()');
    const resetMore = page.slice(page.indexOf('const resetMoreFilters ='), page.indexOf('const loadData ='));
    expect(resetMore).toContain('resetQuery()');
    expect(resetMore).toContain('moreFilterPopoverRef.value?.hide?.()');
  });

  it('全部筛选参数名、buildQuery 契约与接口调用保持不变；原有两处 filter-row 仍在', () => {
    expect(page).toContain("import { countUsageMoreFilters } from './filterBar';");
    expect(page).toMatch(/const moreFilterCount = computed\(\(\) =>[\s\S]{0,260}countUsageMoreFilters\(/);
    const build = page.slice(page.indexOf('const buildQuery ='), page.indexOf('const rowClassName'));
    for (const token of ['...queryParams', 'configId', 'beginTime', 'endTime', '...tenantParams.value']) {
      expect(build).toContain(token);
    }
    expect(page).toContain('listAiUsage(buildQuery() as any)');
    expect(page).toContain('class="filter-row operator-head"');
    expect(page).toContain('class="filter-row analysis-filter"');
    const reset = page.slice(page.indexOf('const resetQuery = () => {'), page.indexOf('const loadData ='));
    for (const token of [
      "queryParams.caller = ''",
      "queryParams.scene = ''",
      'queryParams.configId = undefined',
      "queryParams.success = ''",
      'timeRange.value = []',
      'queryParams.pageNum = 1'
    ]) {
      expect(reset).toContain(token);
    }
  });
});
